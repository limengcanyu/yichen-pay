# ADR 0214：运维文档的指标字典必须覆盖全部注册指标、类型与注册点一致，且不残留旧行

## 背景

ADR 0141（指标名）、0154（label 名）、0213（label 取值）守的都是**引用侧**——`alerts.yml`、面板、
告警测试、指标字典里「写出来的东西」能不能溯源到注册点。反过来那一半没人看：**指标字典是不是一份
完整的镜像**。三种失败形态都是静默的：

| 失败形态 | 现象 | 现有守卫 |
|---|---|---|
| **漏列** | 代码里注册了，运维文档的指标表没有这一行。照字典查的人会认为「没这个指标」 | 无——ADR 0141/0154/0213 只查「字典写了的名字对不对」，不查「代码有的字典有没有」 |
| **类型列写错** | Counter 写成 Gauge（或反过来）：抄进 PromQL 时 `rate()`/`increase()` 用在 Gauge 上、或对 Counter 取瞬时值，得数看着像样的错 | 无 |
| **残留旧行** | 指标改名或删除后字典里的旧行没人删，照它查永远是空集 | 无——与 ADR 0141 的「改名静默」同族，只是字典这一侧 |

第一行有**已存在的实证**：首跑实测缺 **9 个**注册指标，全部是后来新加的：

| 缺的指标 | 类型 | 来源 | 为什么该在字典里 |
|---|---|---|---|
| `yichen_billing_past_due_scanned_total` | Counter | ADR 0039 逾期宽限收口 | 收口任务每轮扫了多少订阅 |
| `yichen_billing_past_due_canceled_total` | Counter | 同上 | 被宽限期取消的订阅数 |
| `yichen_billing_past_due_skipped_total` | Counter | 同上 | 只统计模式或并发冲突跳过 |
| `yichen_billing_past_due_failures_total` | Counter | 同上 | 处理失败 |
| `yichen_billing_past_due_due` | Gauge | 同上 | 当前已过宽限期仍 `PAST_DUE` 的量 |
| `yichen_payments_late_callbacks_total` | Counter | ADR 0083 关单后迟到通知 | 非零＝有资金到了已关闭的单，要靠对账处置 |
| `yichen_payments_recover_enabled` | Gauge | ADR 0114 悬置告警的启用门 | `YichenPaymentRecoverParked` 的判据读它；字典里查不到 |
| `yichen_billing_charge_unknown_enabled` | Gauge | ADR 0114 同上（扣款侧） | `YichenChargeUnknownParked` 的判据读它；字典里查不到 |
| `yichen_scheduled_enabled` | Gauge | ADR 0210 启用矩阵 | 正文 prose 提过，没有带类型的一行 |

后两个 `*_enabled` 最刺眼：告警的 expr 就写着 `and on() yichen_..._enabled == 1`，告警描述里让人对照它，
而指标字典里没有这一条——运维被叫醒后按字典查不到门控指标，只能去读源码。

## 决策

新增第 57 个校验脚本 `scripts/check_metrics_dictionary.py`。与 ADR 0201 对配置参考表做的事同形
（「配置参考表必须列出每个 `yichen.*` 键」），补的是观测侧的对偶：**指标表 ↔ 注册点双向**。

- **注册侧**：`yichen-pay-app` / `yichen-pay-core` 源码里 `Counter/Gauge/Timer/DistributionSummary
  .builder("yichen.x.y")`，按 Micrometer → Prometheus 命名归一化（`.` 转 `_`、剥 `_total` 等后缀，
  与 ADR 0141 同口径）；同一指标注册成两种类型直接报错。
- **文档侧**：`docs/operations.md` 里首列是反引号包住的 `yichen_...`、次列以类型词开头的表格行；
  指标名取 `{...}` 之前的部分（`{status="PENDING|SENDING|SENT|DEAD"}` 里含 `|`，不能按 `|` 切单元格），
  类型取次列首词（`Counter（label task）` 这类括号注记不算类型）。
- **R1 覆盖**：每个注册指标在指标表里至少有一行（同一指标多行属正常：`yichen_payments_total`
  按 `result` 逐值一行）；报错里带上注册处的 `description` 与注册位置，照着就能补行。
- **R2 类型**：每一行的类型词必须等于注册点的 builder 类型。
- **R3 反方向**：每一行归一化后必须命中注册点，否则是改名 / 删除后残留的旧行。
- **R4 命名**：Counter 行必须以 `_total` 结尾，Gauge 行不得以 `_total` 结尾（Prometheus 约定，
  抄进 PromQL 时全靠它决定能不能用 `rate()`；写错了 R2/R3 未必红，但用起来必错）。
- **自证下限（ADR 0165）**：注册指标 ≥ 60（实测 71）、指标表行 ≥ 55（实测 75）、被覆盖的注册指标
  ≥ 60；注册侧解析不到下限直接退出码 2；行数 / 覆盖数不足在无业务缺口时退出码 2。

## 现状盘点（首跑实测）

| 项 | 实测 | 判定 |
|---|---|---|
| 注册指标 | 71 个（`yichen-pay-app` + `yichen-pay-core`，与 ADR 0141 一致） | — |
| 指标表行 | 修复前 66 行、覆盖 62 个注册指标 | **R1 判红：缺 9 个** |
| 类型列 | 66 行全部与注册类型相等 | R2 全过 |
| 残留行 | 0 个 | R3 全过 |
| `_total` 后缀 | 66 行全部合约定 | R4 全过 |

修法：`docs/operations.md` 补 9 行——支付与退款表加 `late_callbacks`；订阅计费表加 5 个 `past_due_*`
与 `charge_unknown_enabled`；悬置回查表加 `recover_enabled`；定时任务表加 `scheduled_enabled`。
修后 71 个注册指标全部有行、75 行类型逐一相等。

## 反向验证

九段变异，逐段断言「退出码与命中串」：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 删掉 `late_callbacks` 行 | exit 1 / 缺一行 `yichen_payments_late_callbacks_total` |
| V2 | 文档把 `late_callbacks` 的 Counter 写成 Gauge | exit 1 / 类型写的是 Gauge |
| V3 | 文档行 `past_due_due` 改成 `past_due_done`（残留旧名） | exit 1 / 找不到注册点 |
| V4 | Counter 行 `past_due_scanned_total` 去掉 `_total` | exit 1 / 应以 `_total` 结尾 |
| V5 | Gauge 行 `past_due_due` 加上 `_total` | exit 1 / 不应以 `_total` 结尾 |
| V6 | `PayMetrics` 新增一个 `Counter.builder("yichen.payments.probe")`、文档不补 | exit 1 / 缺一行 `yichen_payments_probe_total` |
| V7 | `PastDueClosureJob` 把 `yichen.billing.past_due.scanned` 从 Counter 改 Gauge | exit 1 / 注册处是 Gauge |
| V8 | `PayMetrics` 把 `late_callbacks` 改名成 `late_callback`（文档残旧名） | exit 1 / 找不到注册点 |
| V9 | 全部 `.builder(` 断开（注册侧解析退化） | exit 2 / 只解析到 |

九段全红（含基线绿与复位后绿）。

## 关键取舍

- **只认「首列反引号 `yichen_...`、次列类型词」的表格行**：指标字典的每一张分节表都是这个形态；
  正文 prose 里提过的名字（如 `yichen_scheduled_enabled` 修复前只在散文里出现）不算「有指标行」——
  没有类型、没有含义，运维无法判断它是 Counter 还是 Gauge，是否该用 `rate()`。
- **覆盖按「至少一行」而不是「恰好一行」**：`yichen_payments_total` 按 `result` 逐值四行是字典的
  自然写法；R1 只要求集合包含，R2 对每一行单独校验类型。
- **归一化后再比对**：文档写 Counter 的 `_total` Prometheus 名、代码写 Micrometer 的 `yichen.x.y`，
  中间差一次命名转换；沿用 ADR 0141 的 `normalize()` 而不是要求两侧字面相等。
- **同形验证落在注册侧的 description**：缺行报错直接给出代码里的 `description` 作为含义列草稿，
  减少「补一行但含义瞎写」的空间。
- **不做文档 ↔ 告警阈值表的双向**：阈值归 ADR 0139 / 0140 管，本脚本只管指标名与类型。

## 已知限制

- 类型只区分 builder 的四种（Counter / Gauge / Timer / DistributionSummary），不区分「同一类型下的
  单位」（如 `_seconds` 的 Gauge 实际存毫秒——文档含义列靠人写，脚本不读）；
- 只扫 `docs/operations.md`，不扫 README / ADR 里的指标名叙述（ADR 引历史名字属正常）；
- 不含 label 的取值域校验（由 ADR 0213 负责）、不含「注册了但既没告警也没面板引用」（那是正常情况，
  ADR 0141 明写反向不查）；
- 表格行首列若不用反引号（写成纯文本指标名）会被 R1 当成缺行——有意为之：反引号是提取锚；
- 自证下限按当前规模取量（71 / 75），指标若大幅精简要同步下调 `MIN_*`。

## 影响

- 新增第 57 个校验脚本 `scripts/check_metrics_dictionary.py`，接进 CI 的 `docs` job
  （紧挨 `check_metric_label_values.py`）；
- `docs/operations.md` 指标字典补 9 行（见「现状盘点」），并同步脚本总数 56 → 57；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。