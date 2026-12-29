# ADR 0210：定时任务的启用矩阵——默认部署 14 个任务里只有 4 个真的在跑

## 背景

ADR 0208 给 14 个 `@Scheduled` 方法补了「每轮失败计数」（`yichen.scheduled.failures{task}`），
把「跑了但失败了」从日志里捞到了指标上。但它只覆盖**跑了之后失败**这一种形态，而「任务压根没跑」
还有两条独立的静默通道，一条指标都没有：

| 形态 | 机制 | 指标现状 |
|---|---|---|
| **不装配** | 类上有 `@ConditionalOnProperty(havingValue = "true")`，开关默认 false → **bean 不存在** | 连 `failures` 序列都不存在（没跑＝不失败） |
| **装配但早退** | bean 在，但 `@Scheduled` 方法体第一句 `if (!props.isEnabled()) return;` | `failures` 恒 0（不抛异常），与「跑得很顺」无法区分 |
| 真跑 | 无开关 | `failures` 才会涨 |

ADR 0208 的告警 `YichenScheduledJobFailures` 判的是 `increase(yichen_scheduled_failures_total[1h]) > 0`。
**PromQL 对不存在的序列只返回空集、不报错**：对「不装配」的 8 个任务，「1 小时失败了 0 次」与
「这个任务根本不存在」在告警评估里长得一模一样——两边都不触发。面板第 10 项
`sum by (task) (increase(...[1h]))` 同理，空着。

而这 14 个任务里，恰好是**最需要被盯的几个**默认不在跑：

- `ledger-integrity`：装了 bean，但 `yichen.ledger.integrity.enabled` 默认 `false` → 每轮直接 return。
  账本可能已经不平，而面板上 `alerting` 停在上一轮的值。
- `reconciliation`：`@ConditionalOnProperty(yichen.reconciliation.scheduler-enabled)` 默认 `false`
  → bean 不存在，日终对账一次都不跑。
- `billing-advance` / `billing-charge` / `charge-resolve` / `past-due-closure` / `trial-expiry` /
  `invoice-overdue`：同一个 `yichen.billing.scheduler-enabled` 默认 `false` → 6 个任务全不装配，
  订阅不推进账期、账单不扣款、未知扣款不收敛。
- `payment-recover`：`yichen.payment.recover.enabled` 默认 `false` → 悬置支付单不回查。

默认部署 14 个任务的实际分布是：**8 个不装配 + 2 个装配但早退 + 4 个真跑**
（`audit-retention` / `refund-recovery` / `outbox-cleanup` / `webhook-backlog`）。

M61 给账本巡检补了 `yichen.ledger.integrity.enabled` Gauge、M61/M73 给悬置补了
`yichen.payments.recover.enabled`、`yichen.billing.charge.unknown.enabled`，但：

1. 这些 Gauge **各写各的**，名字不统一（`ledger.integrity.enabled` / `payments.recover.enabled` /
   `billing.charge.unknown.enabled` / `webhook.enabled`），运维没法用一条 PromQL 数「几个任务在跑」；
2. `@ConditionalOnProperty` 的那 8 个任务**连 Gauge 都没有**（bean 不在，构造器不执行）；
3. `alerts.yml` 没有一条规则盯「关键任务关着」——`yichen.webhook.enabled` 只被当作
   `and on() ... == 1` 的抑制条件（ADR 0022），「关了」本身不告警；
4. 运维文档的 14 行 task 表写了「任务」与「失败后果」，**没有一列写「默认是否启用」**——
   读表的人会以为 14 个都在跑。

ADR 0208 的已知限制里写过「没有『上次成功时间』Gauge，任务卡住不返回不在判据内」。
本期补的是它前面那一层：**任务在不在、装没装、开没开**。

## 决策

把「定时任务的启用状态」建成一条统一指标，并用集成测试、运维文档与校验脚本三方锁死。

### 一、统一 Gauge `yichen.scheduled.enabled{task}`

`ScheduledJobMetrics` 增加：

```java
public void enabled(String task, boolean active)
```

按 task 名缓存并在首次调用时注册 `Gauge.builder("yichen.scheduled.enabled", …)`，值 `1` 表示
「这一轮真的会干活」、`0` 表示「bean 在但方法体会早退」。标签仍用 `task`（与 0208 一致，`job`
在 `check_metric_labels` 的抓取标签白名单里会让守卫跳过）。

14 个 task 各注册一次，分三种实参：

- **传可靠开关**（2 个）：`ledger-integrity` → `properties.isEnabled()`；
  `webhook-delivery` → `webhookProperties.isEnabled()`；
- **传 `true`**（12 个）：bean 存在即等于启用——`@ConditionalOnProperty` 的 8 个任务在被关闭时
  连构造器都不执行，指标自然缺失，这本身就是「没装」的事实，不需要再注册一个 0。

不新增 `installed` 指标：`count()` 与 `sum()` 已经把两个事实分开——
`count(yichen_scheduled_enabled)` 是**装配了几个**，`sum(...)` 是**几个会跑**。

### 二、面板第 11 项：装配数 / 启用数 / 应装 14

新增面板项「定时任务：装配 / 启用（应装 14）」，`stat` 类型、两条 query：

- `A`：`count(yichen_scheduled_enabled)`——装配数；
- `B`：`sum(yichen_scheduled_enabled)`——启用数；

标题里写死「应装 14」。**不设阈值配色**（`colorMode: none`）：阈值只能写字面量（ADR 0139），
而这两个数天生不等于 14——装配 6、启用 4 是默认部署的**正常**状态，给它们配一条 14 的红线会让面板
从第一天起就常红。数字本身已经把差距说清楚了，判断交给读的人；description 里写清三态含义与
「默认只有哪 4 个在跑」。脚本 R5 只强制「引用该指标的 target ≥ 2」，不管阈值。

### 三、`ScheduledJobRegistryIntegrationTest` 锁死默认矩阵

默认配置（`application.yml` 不覆盖任何开关）下启动应用，读 `MeterRegistry`：

- `yichen.scheduled.enabled` 的 Gauge **恰好 6 个**（装配数）；
- 值为 `1` 的**恰好 4 个**（`audit-retention` / `refund-recovery` / `outbox-cleanup` / `webhook-backlog`）；
- 值为 `0` 的**恰好 2 个**（`ledger-integrity` / `webhook-delivery`）；
- 六个 task 标签集合逐字相等。

这条测试是「默认矩阵」的唯一硬断言：给某个任务加了开关、把默认值从 false 改成 true、
把某个 `@ConditionalOnProperty` 换成方法体早退——三种改动都会让它红，而构建全绿时不会有人注意到
「默认部署的账本巡检从『不跑』变成『跑』」这件事本身也需要一次显式的评审。

### 四、运维文档的 task 表加「默认」列

`docs/operations.md` 的 14 行表加一列，三态取值：

- `跑`——无开关，每轮都执行；
- `不装配`——类上有 `@ConditionalOnProperty`，默认 bean 不存在，表内同时写开关键；
- `早退`——bean 在但方法体首句返回，表内同时写开关键。

并在这节开头加一段「默认部署 14 个任务里 4 个在跑」，附一段 `curl /actuator/prometheus | grep yichen_scheduled_enabled`
的自查命令，以及 5 个开关键对应的 ENV 变量（`YICHEN_LEDGER_INTEGRITY_ENABLED` /
`YICHEN_RECON_SCHEDULER_ENABLED` / `YICHEN_BILLING_SCHEDULER_ENABLED` / `YICHEN_PAYMENT_RECOVER_ENABLED` /
`YICHEN_WEBHOOK_ENABLED`）。

### 五、第 53 个脚本 `check_scheduled_registry.py` 七段

| 段 | 判据 |
|---|---|
| R1 | 每个 `jobMetrics.failed("<task>")` 的 task 必须有一处 `jobMetrics.enabled("<task>"`，且两侧集合双向相等（任一侧多一个都红） |
| R2 | `docs/operations.md` 的 task 表首列集合 == 代码 task 名集合，双向 |
| R3 | 文档「默认」列的三态 == 从代码形态 + yml 默认值推导的结果（见下） |
| R4 | 每个非「跑」的 task 必须在表内写出开关**键名**，且该键在 `application.yml` 有定义 |
| R5 | 面板里引用 `yichen_scheduled_enabled` 的 **target 必须 ≥ 2**（装配数与启用数各一个），并且按**标识符边界**匹配 |
| R6 | `yichen.scheduled.enabled` 必须是 `Gauge.builder(...)` 的**字面量**（写成常量会让 ADR 0141 的溯源直接失效，0208 踩过一次） |
| R7 | 自证下限：task ≥ 12、文档行 ≥ 12、「跑」的数量在 2–6 之间、开关键 ≥ 3 |

R3 的推导只用两种可判定形态，不猜中文：

- 类级 `@ConditionalOnProperty(prefix = "A", name = "enabled", havingValue = "true"
  [, matchIfMissing = true])`：键 = `A.enabled`（无 prefix 时用 `name` 本身）。从 yml 取该键的
  `${ENV:def}` 默认值：`def != "true"` → 不装配；`matchIfMissing = true` → 装配。
- 方法体首句 `if (!X.isEnabled()) { return; }`：X 的类型必须是 `@ConfigurationProperties(prefix = "P")`
  的类，键 = `P.enabled`，从 yml 取默认值：`def != "true"` → 早退。
- 其余 → 跑。

「默认值不为 `true`」不单独成一条判据，因为它在 R3 里已经**隐含**：默认 `true` 会让推导结果变成
「跑」，三态自然对不上「不装配 / 早退」。写成独立一条只会是不可达的死代码——反向验证时实测确认
（见下 §反向验证 的「三处自我修正」）。

解析器复用 `check_timing_config.yml_leaves()` / `yml_default()`（ADR 0163 的 yml 叶子解析）与
`strip_comments()`（ADR 0200 的注释剥离），不重写。

## 现状盘点（本期实测）

| 事实 | 值 |
|---|---|
| `@Scheduled` 方法 | 14 个（9 个类） |
| `jobMetrics.failed(` 调用 | 14 处，task 名两两不同 |
| 类级 `@ConditionalOnProperty` | 4 个类，覆盖 8 个 task（billing 6 + payment-recover + reconciliation）；`audit-retention` 是 `matchIfMissing = true` |
| 方法体早退 | 2 个 task（ledger-integrity → `yichen.ledger.integrity.enabled` 默认 false；webhook-delivery → `yichen.webhook.enabled` 默认 false） |
| 默认真跑 | 4 个 task（audit-retention / refund-recovery / outbox-cleanup / webhook-backlog） |
| 默认装配数 | 6（含 2 个值为 0） |
| 文档 task 表 | 14 行，原 3 列（task / 任务与 cron / 失败后果），无「默认」列 |

## 反向验证（九段，各自独立变红）

九段由 `/tmp/m162_rev.py` 逐条变异、跑脚本、断言退出码与命中段号、再复原，全部实测通过：

| # | 变异 | 预期 | 实得 |
|---|---|---|---|
| 1 | 删掉 `LedgerIntegrityMonitor` 的 `enabled("ledger-integrity", …)` | R1 红（failed 有、enabled 无） | exit 1 · R1 |
| 2 | 把 `webhook-delivery` 的 `enabled(...)` 改成 `webhook-deliveryX` | R1 红（两侧集合不等） | exit 1 · R1 |
| 3 | 从文档矩阵表删掉 `ledger-integrity` 行 | R2 红（代码有、文档无） | exit 1 · R2 |
| 4 | 文档矩阵表加一行 `ghost-task` | R2 红（文档有、代码无） | exit 1 · R2 |
| 5 | 把 `ledger-integrity` 的「早退」改成「跑」 | R3 红（三态不符） | exit 1 · R3 |
| 6 | 把 `ledger-integrity` 的键改成 `yichen.ledger.wrong` | R3 红（键名不符） | exit 1 · R3 |
| 7 | 从 `application.yml` 删掉 `yichen.payment.recover.enabled` | R4 红（键没定义） | exit 1 · R4 |
| 8 | 把面板 target 的 `count(yichen_scheduled_enabled)` 改名 | R5 红（只剩 1 个 target） | exit 1 · R5 |
| 9 | 把脚本的 `FAILED` 正则改成 `jobMetrics.neverCall(` | R7 退出码 2（解析下限） | exit 2 · 下限 |

集成测试的两段反验：把 `ledger-integrity` 的 `enabled(..., properties.isEnabled())` 改成 `enabled(..., true)`
→ 断言「值为 0 的恰好 2 个」红；把 `AuditLogRetentionJob` 的 `matchIfMissing` 去掉 → 断言「装配数 6」红。

### 反向验证揪出的三处自我修正

九段第一轮跑下来有 3 段没红，都是脚本自身的判据错，不是被测对象的问题——这一步的价值就在这里：

1. **「解析下限」吞掉了业务缺口**。原来 R7 里有一条「`enabled(` 调用数 == `failed` 调用数」，
   于是 V1/V2 的 R1 缺口先被这条拦成退出码 2，R1 的消息根本没打印出来。数量不等本来就是 R1 的
   范围（`only_failed` 会点名是哪个 task 少了登记），从 R7 删掉后 V1/V2 正常落到 R1。
2. **R4 的「默认值不为 `true`」不可达**。`expected_state()` 已经用默认值决定三态，默认 `true`
   时它直接判成「跑」，永远进不到「非跑任务检查键」的分支。留着就是一条永远不触发的判据，
   删掉，并在 ADR 里说明这一点由 R3 隐含覆盖。
3. **R5 的子串匹配被自己的说明文字骗了两次**。面板 `description` 里写了 `count(yichen_scheduled_enabled)`
   当解释，按整份文本计数时改坏 target 也照样命中；改成只数 `targets[].expr` 之后，`…_enabled_typo`
   因为**包含**原名又照样命中。最终加标识符边界（`(?![0-9A-Za-z_])`）并改成「target ≥ 2」才真的红。

## 关键取舍

- **不新增 `installed` 指标**：`count()` / `sum()` 已经能分开「装了几个」与「几个会跑」，
  再加一条会与它们重复；「装了没装」本身不是运行时状态，是装配结果。
- **不把 `@ConditionalOnProperty` 改成方法体早退**：改法能让 8 个任务也有 Gauge（值 0），
  但那会改变 bean 的生命周期语义（这些 job 被别处注入时从「不存在」变成「存在但空转」），
  是运行行为的变化——本期只要「看得见」，不要「改行为」。
- **不为「默认关闭」加告警**：默认关闭在测试与演示环境是必需的（ADR 0016 / 0031 明确写过），
  告警会在每个本地环境常驻。可见性交给面板与文档，判断交给评审。
- **面板不带阈值配色**：Grafana 阈值不能引用查询结果（ADR 0139），只能硬编码；而「装配 6 / 启用 4」
  是默认部署的正常值，配一条 14 的红线会让面板从第一天起常红，等于教人忽略它。R5 只守「两个 target
  都在」，总数与读法交给 description 与运维文档。
- **R3 只认两种形态**：`@ConditionalOnProperty` 与 `isEnabled()` 首句早退是这 9 个类的全部形态；
  其他形态（`@Profile`、`ApplicationRunner` 里判断）不猜，出现时脚本会把它归到「跑」并在评审时暴露。

## 已知限制

- 只判「这一轮会不会进 try 块」，不判「进去了但空转」（扫描 0 条、没有到期单）——那需要
  「上次成功时间」Gauge，ADR 0208 已记为限制。
- 值为 0 的两个 task 只暴露「早退」，不暴露「为什么早退」（是配置写的还是默认值）——运维要读
  `application.yml` 与 ENV。
- 面板的 14 是硬编码，与文档表行数、代码 task 数是三处手写；R2 与 R7 只守代码 ↔ 文档，
  面板总数靠人读。
- 集成测试断言的是**默认配置**下的矩阵；CI 或本地若用 profile 覆盖开关，断言会红——这正是
  「默认值被改」的报警，但也会在有人故意用 profile 跑测试时误伤（当前无此用法）。

## 影响

- 新增 `app/metrics/ScheduledJobMetrics#enabled`（+ 一段 Gauge 注册）
- 修改 9 个任务类各加一行 `enabled(...)` 调用
- 新增 `app/metrics/ScheduledJobRegistryIntegrationTest`
- `deploy/observability/grafana/dashboards/yichen-pay-overview.json` 加第 11 项
- `docs/operations.md` 的 task 表加「默认」列 + 一段默认部署说明
- 新增第 53 个脚本 `scripts/check_scheduled_registry.py`，接进 CI 的 `console` job
  （要读前端无关的 Java + 文档 + 面板，`console` job 已有 Python 与完整 checkout）
- `.github/workflows/ci.yml`、`docs/adr/index.md`、`README.md`、`AGENTS.md`、`CHANGELOG.md` 同步
