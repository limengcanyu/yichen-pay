# ADR 0213：告警 / 面板 / 告警测试 / 指标字典里写死的 label 取值必须能溯源到代码的取值域

## 背景

ADR 0154（`check_metric_labels.py`）守住了 label **名**：`{state="DEAD"}` 里代码注册的是 `status`，
立刻红。但 label **值**没人看——`{status="DEAD"}` 的 `status` 注册了，值是 `DEAD` 还是 `DEAD_LETTER`
没有一处比对。PromQL 对不存在的取值与不存在的标签名一样**不报错**，只是返回空集：

| 位置 | 写死的值 | 代码里改了之后会怎样 | 现有守卫 |
|---|---|---|---|
| `alerts.yml` | `yichen_outbox_events{status="DEAD"} > 50` | 状态改名后这条告警**永远不响** | ADR 0140 只查规则↔测试↔文档「有没有」，不比对值；ADR 0154 只查 `status` 在不在 tag 里 |
| 面板 expr | `yichen_payments_total{result="succeeded"}` | 结果名改了面板块**永远空白** | 同上 |
| `alerts_test.yml` input_series | `provider="stripe"` / `task="reconciliation"` / `zone="api",target="refund"` | **最大盲点**：promtool 喂的是手写的同一套值，规则与测试一起写错时语义测试反而把错误钉死，`promtool test rules` 仍绿 | ADR 0138/0139/0164 只断言「照这份输入该不该响」 |
| `docs/operations.md` 指标字典 | `yichen_payments_total{result="created"}` 等按值分行 | 代码新加一个 `result` 取值，文档没人同步 | ADR 0141/0154 不读指标字典的取值 |

第四行是**已经存在的漂移**：`PayMetrics` 用 `counter(registry, "closed")` 记关单（ADR 0083），
指标字典只列了 `created` / `succeeded` / `failed` 三行，`result="closed"` 一行都没有。照运维文档查
「关单次数看哪条」查不到，而这份字典是运维唯一的口径表。

## 决策

新增第 56 个校验脚本 `scripts/check_metric_label_values.py`。每个写死的**等值** matcher
（`label="value"`）按 (指标, label) 找到它在代码里的取值域，要求取值在域内：

| (指标, label) | 取值域来源 |
|---|---|
| (yichen_payments, result) / (yichen_refunds, result) | `PayMetrics` 里 `counter(registry, "…")` / `refundCounter(registry, "…")` 的实参 |
| (yichen_outbox_events, status) | `PayMetrics.OUTBOX_STATUSES` |
| (yichen_reconciliation_tickets, status) | `ReconTicketStatus` 枚举常量 |
| (yichen_lock_timeouts, zone / target) | `LockScope` 枚举的字段；同时写两个标签时还必须是一对合法组合 |
| (yichen_channel_errors, provider) | 各 `provider()` 的返回字面量（返回常量时在同文件解析一次） |
| (yichen_scheduled_failures, task) | `jobMetrics.failed("…")` 的实参 |
| 任意指标的 job | `deploy/observability/prometheus.yml` 的 `job_name` |

- **扫描范围**：`alerts.yml`、`alerts_test.yml`、`alerts_test_long_for.yml`、Grafana 面板 expr
  （JSON 里 `expr` 字符串取出来再解析）；再扫 `docs/operations.md` 指标字典里的 `metric{label="v"}`
  与 `label="v1|v2"` 穷举写法（`|` 拆成多个值，`…` / `...` 占位跳过）。
- **按 (指标, label) 而不是按 label 名找域**：`status` 同时挂在 Outbox（4 态）与差错工单（2 态）上，
  取值域不同；按 label 名合并会让 `tickets{status="DEAD"}` 这种越界值蒙混过关。
- **穷举域双向**：标为穷举的四组域（支付/退款 `result`、Outbox/Ticket `status`）还要求代码域里的每个值
  在指标字典里出现至少一次——这就是抓住 `closed` 漏列的那一半；其余域（`zone` / `target` / `provider` /
  `task` / `job`）只查文档说出来的值不越界，不逼文档把 14 个任务名再抄一遍（任务清单在运维文档另有专节）。
- **未登记取值域直接报错**：新增带写死取值的标签时必须在脚本的 `build_domains` 里显式补一行来源，
  与 ADR 0178 的「未登记即红」同一思路。
- **自证下限（ADR 0165）**：观测配置等值 matcher ≥ 12（实测 18）、指标字典取值 ≥ 8（实测 14）、
  zone+target 成对 selector ≥ 2（实测 2）；任一取值域在代码里解析到 0 个值也直接 exit 2。

不查的东西，附理由：

- `alerts_test.yml` 的 `exp_labels`：promtool 要求它与 `input_series` 推导出的标签逐字相等，而
  `input_series` 的取值已过本脚本，再查一遍没有增量；
- 正则 matcher（`=~` / `!~`）与负向 matcher（`!=`）：不是「写死的单值」，无法按值比对；
- 带点的 Java 写法（`yichen.outbox.events{...}`）：不是 PromQL，指标名归 ADR 0141 管，正则用
  `(?<![\w.$])` 显式排除。

复用：`normalize()`（`_total` 等后缀剥离）、`SELECTOR` / `EQ` 解析口径与 ADR 0141 / 0154 一致。

## 现状盘点（首跑实测）

| 文件 | 等值 matcher | 判定 |
|---|---|---|
| `alerts.yml` | 2 个：`up{job="yichen-pay"}`、`yichen_outbox_events{status="DEAD"}` | 全部可溯源 |
| `alerts_test.yml` | 10 个：`job` ×1、`status` ×1、`provider` ×2、`zone`+`target` ×2 组、`task` ×2 | 全部可溯源（含 2 组合法 LockScope 组合） |
| `alerts_test_long_for.yml` | 0 个（无 label matcher） | — |
| 面板 expr | 6 个：`up{job}` ×1、`yichen_payments_total{result}` ×3、`yichen_refunds_total{result}` ×2 | 全部可溯源 |
| `docs/operations.md` 指标字典 | 14 个取值（支付 4 / 退款 2 / Outbox 4 / 工单 2 / `job` 2） | 首跑 **1 处漂移**：漏列 `result="closed"` |

修法：指标字典补一行 `yichen_payments_total{result="closed"}`（Counter，支付单关闭次数，ADR 0083）。
其余四段是「首跑即绿」的预防型守卫（与 M159 / M163 同类）。

## 反向验证

十三段变异，逐段断言「退出码与命中串」：

| # | 变异 | 期望 |
|---|---|---|
| V1 | `alerts.yml` `status="DEAD"` 改成 `DEAD_LETTER` | exit 1 / 不在 `PayMetrics.OUTBOX_STATUSES` |
| V2 | `alerts.yml` `job="yichen-pay"` 改成 `yichen` | exit 1 / 不在 `prometheus.yml` 的 `job_name` |
| V3 | 面板 `yichen_payments_total{result="failed"}` 改成 `fail` | exit 1 / 不在 `PayMetrics.counter(registry, …)` |
| V4 | 面板 `yichen_refunds_total{result="succeeded"}` 改成 `succeded` | exit 1 / 不在 `PayMetrics.refundCounter(registry, …)` |
| V5 | `alerts_test.yml` `provider="stripe"` 改成 `stripe2` | exit 1 / 不在 `provider()` 字面量 |
| V6 | `alerts_test.yml` 锁超时组合改成 `zone="api",target="payment"` | exit 1 / 不是 `LockScope` 合法组合 |
| V7 | `alerts_test.yml` `task="reconciliation"` 改成 `recon` | exit 1 / 不在 `jobMetrics.failed(…)` |
| V8 | `PayMetrics` 把 `counter(registry, "closed")` 改成 `"void"` | exit 1 / 文档那行 `closed` 不在新域里 |
| V9 | 指标字典删掉 `result="closed"` 行 | exit 1 / 漏列 `closed` |
| V10 | 指标字典 `yichen_refunds_total{result="failed"}` 改成 `fail` | exit 1 / `operations.md` 取值越界 |
| V11 | `alerts_test.yml` 测试序列加 `retryable="true"`（未登记取值域） | exit 1 / 没有登记 (指标, label) 的取值域 |
| V12 | `OUTBOX_STATUSES` 改成 `List.of()`（域解析不到值） | exit 2 / 一个值都没解析到 |
| V13 | 面板 `expr` 键改名 + 测试去掉 2 个 matcher（引用数低于下限） | exit 2 / 解析下限失守 |

十三段全红（含基线绿与复位后绿）。

## 关键取舍

- **按 (指标, label) 限定取值域，不按 label 名一张表**：`status` 在 Outbox 与工单上是两套域，
  合并会把越界值放进来；代价是每个新指标带写死取值都要在脚本里登一行（这是想要的账单）。
- **`exp_labels` 不重复查**：promtool 已经把 `exp_labels` 钉在 `input_series` 上，`input_series` 的值
  由本脚本守——真正的源头只有一处，不另造第二道同义校验。
- **穷举域只圈四个**：支付/退款 `result`、Outbox/Ticket `status` 是代码侧小闭集且与运维口径直接对应；
  `task` / `provider` / `zone` 的值会随代码增删，逼文档逐字同步会变成高频双改，只做「文档不越界」。
- **只扫 `docs/operations.md`，不扫 `README.md` / `AGENTS.md`**：AGENTS 的里程碑条目里写着历史缺陷
  （如「面板写 `{state="DEAD"}`」是反例），把它纳入扫描必然误红；运维文档才是给运维看的口径表。

## 已知限制

- 只查等值 matcher，不查 `=~` / `!~` 里的正则（正则里的取值无法按单值回溯）；
- `alerts_test.yml` 的 `exp_labels`、`exp_annotations` 不查（前者 promtool 强一致，后者归属 ADR 0139）；
- `zone`/`target` 的组合校验只对 `yichen_lock_timeouts` 生效，只写其中一个标签时只校验单值属于域；
- 指标字典的「穷举」判定只看 `ENUMERATED` 四个键：代码新增第三个带 `status` 标签的指标时，要在脚本
  里补登 (指标, label) 与是否穷举，否则该指标在观测配置里写死取值会直接报「未登记」；
- 指标字典里「注册了但整个指标在字典里都没出现」的漏列（如 `yichen_payments_late_callbacks`）不在本期
  判据内——本期只管写到字典里的取值与穷举域的完备性。

## 影响

- 新增第 56 个校验脚本 `scripts/check_metric_label_values.py`，接进 CI 的 `docs` job；
- `docs/operations.md` 指标字典补 `yichen_payments_total{result="closed"}` 一行；
- `docs/adr/index.md`、`docs/operations.md`（脚本总数 55 → 56 与登记簿一段）、`AGENTS.md`、`CHANGELOG.md` 同步。