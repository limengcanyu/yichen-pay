# ADR 0119：悬置单的人工结案标记

## 状态

已采纳（M77）

## 背景

M71–M76 把三条悬置跑道补齐成「看得见 → 点得动 → 可回看」：

| 跑道 | 自动机制 | 控制台动作 | 效果回看 |
|---|---|---|---|
| 普通支付悬置 | `PaymentRecoverJob` 每小时回查 | 「立即回查」（ADR 0113） | `manualActions.paymentRecover`（ADR 0118） |
| 扣款未知悬置 | `ChargeUnknownResolveJob` 每 10 分钟 | 「立即回查」（ADR 0116） | `manualActions.chargeRecover` |
| 退款卡单 | `RefundRecoveryScheduler` 每分钟重放 | 「立即重放」（ADR 0117） | `manualActions.refundReplay` |

M76 的回看数字恰好暴露了下一步的缺口：当 `stillStuck` 长期等于 `orders`，说明**按钮救不了这批单**——
渠道那边确实没有这笔交易、支付方式被发卡行永久拒绝、或者钱早在渠道后台人工退了。这时运营手上没有任何
出口：单子永远挂在悬置计数里，总览永远红，`YichenPaymentRecoverParked` / `YichenChargeUnknownParked` /
`YichenRefundProcessingStuck` 三条告警永远响，人只能靠脑子记住「这几张我已经核过了」。

缺的不是又一个动作，而是**一个让人从队列里退出的记号**。

## 决策

### 1. 新建 `manual_review` 表，只服务控制台，不进 core 端口

```sql
CREATE TABLE manual_review (
    id BIGSERIAL PRIMARY KEY,
    target_type VARCHAR(16) NOT NULL,   -- PAYMENT / REFUND
    target_id VARCHAR(64) NOT NULL,     -- 单据主键（payment_order.id / refund_order.id 都是 VARCHAR(64)）
    conclusion VARCHAR(32) NOT NULL,    -- 结论枚举，见第 6 条
    note VARCHAR(512) NOT NULL DEFAULT '',
    actor VARCHAR(128) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    revoked_at TIMESTAMP,
    revoked_by VARCHAR(128),
    revoke_reason VARCHAR(512)
);
CREATE UNIQUE INDEX uk_manual_review_active
    ON manual_review (target_type, target_id) WHERE revoked_at IS NULL;
```

`target_type` 只要两种：`PAYMENT`（`payment_order`）与 `REFUND`（`refund_order`）。三条跑道里
「普通支付悬置」与「扣款未知」都是 `payment_order` 上的单，但二者靠 `invoice_id IS NULL / IS NOT NULL`
天然互斥，同一张单不可能同时属于两条跑道，所以不必在标记层再区分——结案一张扣款单，它在普通支付跑道里
本来就不计数。

表不进 `core.port`：它不是资金单据、没有状态机迁移、不对外暴露开放 API，只是控制台运营标记。
读写在 `app.console` 的 `ManualReviewRepository` 手写 SQL（与 `ConsoleQueryRepository` 同层）。

### 2. 结案不动单据状态

结案只表达「人已经核对过渠道」，单据仍然是 `PAYING` / `PROCESSING`。

把退款单直接转 `FAILED`、把支付单直接置失败看起来更「彻底」，但那是**解决**不是结案：支付单置失败会释放
账单在途名额（ADR 0035 明确禁止盲判失败）、退款单转 `FAILED` 会释放支付单的退款额度。前者可能引出
二次扣款，后者会让财务以为钱没退出去。结案不碰钱、不碰状态机，撤销零成本。

由此得到一条推论：**结案记录与状态自愈是解耦的**。结案后渠道自己回调成功，单子走出悬置，结案记录留着
做历史，不需要自动撤销——它记的是「人在某时刻核过一次」，与单据结局无关。

### 3. 口径分层：客观量保留，动作量剔除

一按结案就把数字从 Prometheus 里抹掉，会让「事实」消失：库里确实还有 5 张 `PAYING`。所以两个口径并存：

- **客观量**（现状，不变）：`yichen.payments.recover.parked`、`yichen.billing.charge.unknown.parked`、
  `yichen.refund.processing` / `...oldest.seconds`——数的是「还有几张停在未完成状态」；
- **动作量**（新增）：`yichen.payments.recover.unreviewed`、
  `yichen.billing.charge.unknown.unreviewed`、`yichen.refund.processing.unreviewed` /
  `...oldest.seconds`——数的是「其中还有几张没人核过」。

告警切到动作量，总览的「悬置未收口」也切到动作量，同时多给一个「已人工结案」的数。这样运营按下结案后
数字确实小了（出口有效），但「库里还有多少张」始终查得到（不掩盖问题）。

**保留旧 Gauge 名不动**是刻意的：已有 dashboard 和 `docs/operations.md` 的排查路径都按旧名写，
改名会让历史面板断线。新名字只在告警表达式里出现。

### 4. 三条告警切到未结案口径

- `YichenPaymentRecoverParked`：`yichen_payments_recover_parked` → `yichen_payments_recover_unreviewed`
- `YichenChargeUnknownParked`：`..._charge_unknown_parked` → `..._charge_unknown_unreviewed`
- `YichenRefundProcessingStuck`：`yichen_refund_processing_oldest_seconds` →
  `yichen_refund_processing_unreviewed_oldest_seconds`

`unreviewed` 的 Gauge 与旧 Gauge 同轮、同一次扫描算出（一个 SQL 两个数），不允许出现两条路径各算一次而
口径漂移。任务关闭时 `enabled` 一起判的写法不变（ADR 0114）。

### 5. 结案与撤销的前置条件

- 结案：单据当前必须**仍停在对应跑道的未完成状态**（支付 `PAYING`、退款 `PROCESSING`），否则 409——
  结案一张已经成功的单只会制造噪音；
- 同一张单已有生效结案 → 409（`uk_manual_review_active` 兜底，服务层先查一次给出人话）；
- 撤销：`POST /api/console/manual-reviews/{id}/revoke`，写 `revoked_at` / `revoked_by` / `revoke_reason`，
  不物理删除；撤销后这张单自动重回未结案计数与告警——这是出口可退的关键；
- 结论枚举四值：`CHANNEL_CONFIRMED`（渠道确认已处理，等对账收敛）、`CHANNEL_ABSENT`（渠道无此笔，
  不用再动）、`MANUAL_SETTLED`（线下已处理）、`OTHER`；备注 0–512 字。

### 6. 商户自助，越权 404

与「立即回查」「立即重放」同一标准（ADR 0113 / 0117）：不动钱、不改状态，商户对自己的单可以结案和撤销。
归属沿 `payment_order.merchant_id` / `refund_order → payment_order.merchant_id` 校验，越权与不存在统一
404（ADR 0038 的同一写法）。审计 `MANUAL_REVIEW_MARK` / `MANUAL_REVIEW_REVOKE`，detail 带结论与单号。

### 7. 不下钻、不做批量

三处列表（支付悬置、扣款尝试、退款列表）行内给「标记已核对」，已结案的行显示结论徽标 + 「撤销」；
总览只给数，不提供「去看已结案」的跳转——现有三张列表都能按单号定位，再开一个「结案台账页」是把同一个
队列拆成两半。批量结案也不做：结案的意义是逐张核过，批量按钮只会把它变成「一键消警」。

## 后果

- 悬置跑道闭环补成「可见 → 可动 → 可回看 → 可收口」；告警与总览的「要不要处理」口径从此是未结案量。
- 代价一：多一张表与一次 join（三个计数 SQL 各加一个 `NOT EXISTS`），量级很小（悬置单本来就少）。
- 代价二：结案可以被滥用成「消警按钮」。缓解手段是审计留痕 + 结论枚举 + 撤销可回退，不做强制审批
  （独立部署的中小团队没有第二个人来批）。
- 代价三：旧 Gauge 与新 Gauge 并存，面板上多三个时间序列；`docs/operations.md` 要写清两者差在哪。
