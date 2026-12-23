# ADR 0118：人工介入的效果回看

## 状态

已采纳（M76）

## 背景

M71–M75 把三条悬置跑道补齐了「看得见」和「点得动」：

| 跑道 | 自动机制 | 告警 | 控制台动作 | 指标 |
|---|---|---|---|---|
| 普通支付悬置 | `PaymentRecoverJob` 每小时 | `YichenPaymentRecoverParked` | 立即回查（M71） | — |
| 扣款未知悬置 | `ChargeUnknownResolveJob` 每 10 分钟 | `YichenChargeUnknownParked` | 立即回查（M74） | — |
| 退款卡单 | `RefundRecoveryScheduler` 每分钟 | `YichenRefundProcessingStuck` | 立即重放（M75） | `yichen.refund.manual_replay` |

但**动作之后的结果没人看**：运营点完按钮，唯一反馈是那一次请求的 outcome 与刷新后的行。要回答
「昨天我们点了十几次回查，到底有没有用」「这类单是不是点了也没救、只能去渠道后台」，
只能去审计页按 action 一页页翻，或者去 Prometheus 里捞指标。

按钮的意义取决于它之后有没有收敛。缺这一步，三个手工入口更像是「心理安慰」，运营会逐渐不点。

## 决策

### 1. 数据来源是审计表，不新增表、不加计数器

三个动作都已经写审计（`PAYMENT_RECOVER` / `CHARGE_RECOVER` / `REFUND_REPLAY`），字段里就有
`action`、`target_id`、`created_at`。审计表天然是「人工动作的全部历史」，为统计另建一张表
等于把同一件事记两遍，还得处理两者的漂移。

`yichen.refund.manual_replay` 这类计数器不承担这个职责：Prometheus 里的数据没有单号，
回答不了「动了 5 次、还剩 2 张卡着」。

### 2. 三类各返回三个数：次数、单据数、仍未收敛数

- `attempts`：窗口内该动作的审计条数（同一张单点三次算三条）；
- `orders`：`COUNT(DISTINCT target_id)`，被真正动过的单据张数；
- `stillStuck`：这些单据里**当前仍在悬置状态**的张数。

三个数分开是因为它们回答不同问题：次数涨而单据数不涨 → 有人在反复点同一张（该停下来查渠道）；
单据数涨而 `stillStuck` 不涨 → 动作有效；`stillStuck` 长期等于单据数 → 这类单按钮救不了。

### 3. 「仍未收敛」按当前状态判定，不套时间阈值

判据就取各自悬置的定义：普通支付 `PAYING`、扣款单 `PAYING`、退款单 `PROCESSING`。
**不再叠加** `recover.after-hours` / `processing-timeout` 那层阈值——那是「自动机制该不该接手的界限」，
而这里问的是「动过之后有没有从原状态走出去」。

代价是会掺入「刚点完、渠道还没回话」的单。这是刻意接受的：总览是当下快照，不判因果；
想知道是「还没回」还是「永远不回」，看这张单的创建时间与已等待时长。

### 4. 并进第七区块，不加第八个区块

三类数字直接挂在运营总览「悬置未收口」卡片的三行下面，格式固定为
「近 24h 人工介入 N 次 / M 张，仍 K 张未收敛」。

不新开区块的理由：这个数字离开「还有多少张卡着」就没有意义——单独一块「人工介入统计」会变成
一张没人每天看的报表。贴在一起才形成「还剩 4 张，动过 6 次，3 张还是原样 →（去渠道后台）」的读法。

### 5. 窗口可配、默认 24 小时，商户维度沿单据归户

`yichen.console.overview.manual-action-window-hours` 默认 24；`<= 0` 时三项全返回 0
（等于关闭统计，但字段仍在，前端不会因缺字段变形）。

商户切片**不取 `audit_log.merchant_id`**，而是 join 目标单据取真实归属：管理员操作时审计里
`merchant_id` 是空串，按审计切片会让「平台替商户动过的手」在商户视角里消失；沿
`payment_order.merchant_id`（退款再 join 一层）取归属，商户能看到「谁动过我的单」，
管理员不传商户时看全平台。

### 6. 只读，不写审计，不做下钻

与 ADR 0077 的其余区块一致：这是概览数字，点进去分别是支付列表（`stalled=1`）、扣款尝试页、
退款列表（`status=PROCESSING`），已经存在，不新增端点。

## 后果

- `ConsoleViews` 加 `ManualActionStat(attempts, orders, stillStuck)` 与
  `OverviewManualActions(paymentRecover, chargeRecover, refundReplay)`，`ConsoleOverviewView` 追加一个字段。
- `ConsoleQueryRepository.overview(...)` 多收一个 `manualSince`，内部三条聚合 SQL（各 join 目标表）。
- `ConsoleOverviewController` 多注入一个配置并算好窗口起点——SQL 里仍不出现 `now()`。
- 前端 `OverviewView` 在第七区块三行下面各加一行小字；`types.ts` 加两个接口。
- openapi `ConsoleOverview` 加 `manualActions` 属性（只增不改，向后兼容）。
- 无迁移、无新表、无新指标、无新端点。

## 已知限制

- 只覆盖三个「点得动」的动作。关单、重扣、换卡等其它控制台写操作不进这个统计——它们不是
  「救悬置」的动作。
- 审计保留期（默认 180 天）决定了这份统计的历史上限；窗口超过保留期的部分自然为 0。
- 审计写入失败只记日志（`ConsoleAuditRecorder` 的既有取舍），因此极少量的动作可能不计入统计；
  这是「统计跟着审计走」的必然结果，不为它加补偿。
- `stillStuck` 与第七区块的 `parked` 数不会相等：后者只数「已超阈值」的部分，前者数「动过且仍悬置」，
  两个口径刻意不同，页面上也不做减法。

## 验证

- `ConsoleOverviewIntegrationTest`：造一张 `PAYING` 支付单并手动回查两次 → `paymentRecover`
  为 `attempts=2 / orders=1 / stillStuck=1`；回查成功后变 `stillStuck=0`；
  扣款单与退款单各一条动作各归各类；商户用户只看到本商户的动作；窗口外的动作不计入。
- `OverviewView.spec.ts`：三行小字按数据渲染，`attempts=0` 时显示「近 24h 无人工介入」而不是「0 次 / 0 张」。
