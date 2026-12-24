# ADR 0141：告警与面板引用的指标名必须能溯源到注册点

## 状态

已采纳（M93）

## 背景

ADR 0139 记过一个最难发现的问题：`A > B` 按标签全等匹配，PromQL 语法合法、`promtool check rules`
通过，但结果恒为空集，**告警永远不响**。指标名写错是同一类故障——PromQL 对不存在的指标不报错，
只返回空集：

- 告警表达式里的指标被改名或删除 → 条件恒不满足，永远不触发；
- 面板查询里的指标被改名或删除 → 面板画一条空线，或直接「No data」。

两者都不会让 `promtool check rules`、`promtool test rules`、`mkdocs build` 或任何 Java 测试失败。
`promtool test rules` 甚至会用测试文件里**伪造的序列**（`series: 'yichen_lock_timeouts_total{...}'`）
通过——它根本不知道生产代码注册了什么名字。

仓库里代价最大的一次是 M88：新增 `LockMetrics` 用 `Counter.builder("yichen.lock.timeouts")` 注册，
告警里写 `increase(yichen_lock_timeouts_total[10m])`。这层映射（Micrometer 的点号名 → Prometheus 的
下划线名 + `_total`）全靠人脑完成，写错了没有任何反馈。M92 的自检脚本补上了「规则 / 测试 / 文档 /
面板四者的**名字**对齐」，但仍然假定这些名字本身是对的。

## 决策

### 1. 新增 `scripts/check_metric_names.py`，用源码做「指标字典」

扫 `yichen-pay-app/src/main` 与 `yichen-pay-core/src/main` 下全部 `*.java`，用

```
\b(?:Counter|Gauge|Timer|DistributionSummary)\.builder\(\s*"([A-Za-z0-9._]+)"
```

拿到所有注册点（`re.DOTALL` 允许换行——`BacklogMetrics` 里就有把指标名挪到下一行的写法），按
Micrometer → Prometheus 的规则展开，再要求 `alerts.yml` 与面板 JSON 的 `expr` 里出现的每个
`yichen_*` 标识符都能归一化到一个真实注册点。

### 2. 归一化靠「剥类型后缀」，不做正向展开

正向展开（点转下划线、Counter 加 `_total`）要求脚本知道每个注册点是 Counter 还是 Gauge；实际上
PromQL 允许用裸名查询带 `_total` 的 Counter（`yichen_payments` 会匹配 `yichen_payments_total` 与
`yichen_payments_created`），所以**反着做**更稳：

| PromQL 里的写法 | 归一化 | 注册点 |
|---|---|---|
| `yichen_payments_total` | `yichen_payments` | `yichen.payments` |
| `yichen_payments`（裸名） | `yichen_payments` | `yichen.payments` |
| `yichen_outbox_oldest_pending_seconds` | 不变 | `yichen.outbox.oldest.pending.seconds` |

剥的后缀集合：`_total` `_created` `_sum` `_count` `_bucket` `_info` `_max` `_min`，循环剥到不再变化
为止。这样脚本不需要理解类型，也不会因为某天加了 `Timer` 就失效。

### 3. 只扫 `expr`，不扫标题与描述

面板 JSON 里指标名会出现在面板标题、`description`、图例里（如「最老 PENDING 秒数」旁的
`yichen_outbox_oldest_pending_seconds`）。这些是给人读的说明文字，改了不影响查询，扫进来只会
产生无意义的约束，所以只遍历 `expr` 字段。`alerts.yml` 同理：跳过以 `#` 开头的注释行。

### 4. 只查一个方向：引用必须存在；注册了没人用不算问题

`alerts.yml` 与面板只用到 67 个注册指标里的 17 + 9 个，剩下的（`yichen.billing.charge.*`、
`yichen.ledger.integrity.*` 等）只给排障时手查。反向校验会逼着每个指标都上告警，那是把工具
变成教条。

### 不做什么

- 不校验标签名（`status` / `zone` / `provider`）是否真实存在：Micrometer 的 `.tags(...)` 与 PromQL
  里的 `by (zone)` 之间没有可靠的文本对应，误报率高于价值。
- 不校验 `docs/operations.md` 里提到的指标名：文档会提到历史指标与已下线口径，纳入校验会让文档
  不敢写背景。
- 不做运行时校验（起服务拉 `/actuator/prometheus` 对比）：那需要数据库与完整启动，进不了 docs job。
- 不合并进 M92 的 `check_alert_coverage.py`：一个查「四处名字是否对齐」，一个查「名字是否真实存在」，
  数据来源与失败含义都不同，合在一起报错会互相淹没。

## 已知限制

1. 只认 `Counter/Gauge/Timer/DistributionSummary.builder("字面量")`。用变量拼出来的指标名扫不到
   （当前仓库没有，`grep` 已确认全部是字面量）。
2. 剥后缀是启发式的：如果哪天注册一个本身以 `_total` 结尾的指标，归一化会把它和去掉后缀的名字
   混为一谈。
3. 只覆盖 `yichen_` 前缀。JVM、HTTP、HikariCP 等第三方指标（`http_server_requests_seconds`）不在
   校验范围——它们由依赖提供，名字对不上通常意味着依赖大版本升级。
4. 指标「存在但语义变了」（例如从 Gauge 改成 Counter）脚本看不出来：类型错了 PromQL 仍能算，只是
   数值含义不同。
5. 面板只看 `expr`，所以把指标名写进 `description` 当文档用不会被校验。

## 验证

- `python3 scripts/check_metric_names.py` →
  `[OK] 67 个注册指标：alerts.yml 的 17 个、面板的 9 个引用全部可溯源`（首跑零误报）。
- 反向验证五处，四处如期变红、一处**无效**（如实记录）：
  1. `alerts.yml` 把 `yichen_outbox_oldest_pending_seconds` 改成 `..._second`（少个 `s`）→ 报
     `alerts.yml:26 引用的 ... 找不到注册点`；
  2. 面板把 `yichen_channel_errors_total` 改成 `yichen_channel_error_total` → 报面板引用找不到注册点；
  3. **最有价值的一条**：Java 侧把 `Counter.builder("yichen.lock.timeouts")` 改成
     `yichen.locks.timeouts`（模拟指标改名）→ 报 `alerts.yml:7 引用的 yichen_lock_timeouts_total
     找不到注册点`——这正是 M88 那种人工映射会写错的方向；
  4. Java 侧把 `Gauge.builder("yichen.webhook.enabled")` 改成 `yichen.webhook.enable` →
     报 `alerts.yml:26 引用的 yichen_webhook_enabled 找不到注册点`；
  5. 无效的一条：把 `alerts.yml` 里的 `yichen_refunds_total` 改成 `yichen_refundz_total` → 仍 OK。
     原因是 `yichen_refunds_total` 只出现在**面板**、不在 `alerts.yml`（脚本跳过注释行后 alerts 里
     没有它），替换没落到任何被校验的位置。同类的面板侧改名已由第 2 条覆盖，所以没有补做。
- 首轮还试过把 `yichen_refunds_total` 改成 `yichen_refund_total`（少一个 `s`）→ 仍 OK，但这不是漏检：
  `yichen.refund` 与 `yichen.refunds` 两个注册点都存在，`yichen_refund_total` 是前者真实的
  Prometheus 名。反过来印证了归一化设计——裸名与带 `_total` 的写法必须都被接受。
