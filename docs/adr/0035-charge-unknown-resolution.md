# 0035 扣款结果未知的自动收口（M32-1）

## 状态

已采纳（M32-1）

## 背景

M31-2 把订阅自动扣款接进来时，对「渠道结果未知」只做了保守处置：可重试渠道异常时支付单留在
`PAYING`，不再换幂等键重扣，等对账或人工确认（见 [0033](0033-subscription-payment-method-and-auto-charge.md) 的 3.1 节）。

实际后果是账单被永久占住：`uk_payment_invoice_active` 只允许同一账单有一张在途单，
自动扣款任务每次扫描都跳过它，控制台只能看到一条停在「支付中」的记录，`charge.pending`
只增不减。ADR 0034 的「扣款尝试」页把这类单暴露出来了，但仍要人去渠道后台核对。

约束条件：

- 合规红线不变：仍不存卡号、CVV、完整 PAN；只能存渠道返回的 token
- 不经渠道确认就本地判失败是危险的：若渠道实际已扣款成功，释放名额后下一轮会真的二次扣款
- Stripe 的 `Idempotency-Key` 默认 24 小时内有效，同一键重放返回同一对象且不重复扣款，
  但支付单当前没有记录「这次扣款用的是哪个支付方式」，改绑后无法用原参数重放

## 决策

### 1. 支付单记住本次扣款用的支付方式

Flyway `V17__add_payment_order_payment_method.sql` 给 `payment_order` 增加可空列
`payment_method_id`（外键到 `subscription_payment_method`）。

- 只有扣款单会写它，普通支付单为空；`PaymentOrder` 聚合不加字段，沿用 ADR 0030 / 0033
  的做法，跨聚合引用只落在表与仓储层
- 记录的是**发起时**使用的支付方式，之后改绑不影响历史单；支付方式被 `REVOKED` 也能读到
  当时的 token，这是能安全重放的前提

### 2. 收口方式：用原幂等键重放，而不是本地猜结果

`PaymentApplicationService.settleUnknownCharge(paymentOrderId)`：

1. 单必须是 `PAYING`，否则直接返回当前状态（幂等）
2. 取该单的 `payment_method_id` 与支付方式 token；缺失说明是历史数据，跳过并告警
3. 用**原支付单号、原金额、原 token、原幂等键**再调一次 `PaymentGateway.charge`
   - Stripe：`Idempotency-Key` 重放返回同一 `PaymentIntent` 及其终态，不会二次扣款
   - fake：按 `orderNo` 幂等，重放返回同一个渠道订单
4. 拿到确定结果后走既有回写路径：成功复用 `applyNotification`（账本 + 账单 `PAID` + 订阅恢复），
   失败走 `failCharge`（支付单 `FAILED` + `payment.failed` 事件）

结果不确定（渠道又抛可重试异常）时保持 `PAYING`，下一轮再试，不做任何本地推断。

### 3. 重放窗口：10 分钟后开始，24 小时后不再猜

- `yichen.billing.charge.resolve-after-seconds`（默认 `600`）：单至少「安静」10 分钟才处理，
  给正常的渠道回调与通知留出时间，避免和回调抢同一张单
- 硬上限 24 小时（`resolve-window-seconds`，默认 `86400`）：对应 Stripe 幂等键有效期。
  超过窗口的单一律不重放，只记 WARN 并把悬置数量暴露为 Gauge
  `yichen.billing.charge.unknown.parked`，交人工在渠道后台核对后再关单
- 并发安全：与渠道回调同时发生时，`applyNotification` 本就有乐观锁重试与「非在途单直接返回」
  的幂等处理，任一先落库都会让另一方成为空操作

### 4. 任务与调度

`ChargeUnknownResolveJob`：

- 扫 `invoice_id IS NOT NULL`、`status = 'PAYING'`、`updated_at <= asOf - resolve-after-seconds`
  的单，单批 `resolve-batch-size`（默认 20）
- 与计费任务共用 `yichen.billing.scheduler-enabled`，独立 cron
  `yichen.billing.charge-resolve-cron`（默认每 10 分钟）
- 指标：`yichen.billing.charge.unknown.succeeded` / `failed` / `unresolvable` / `failures`，
  以及 Gauge `yichen.billing.charge.unknown.parked`（超出重放窗口、只能人工处理的悬置单数）
- 每一单单独事务，单笔异常只计数不中断整批

## 不做的事

- 不改支付单状态机：`PAYING → SUCCEEDED / FAILED` 早已在白名单内
- 不新增「结果未知」状态或独立尝试表：`payment_order` 仍是唯一事实
- 不把超窗口的历史单强行判失败；正确做法是渠道只读回查，已由
  [ADR 0036](0036-charge-lookup-recovery.md) 补齐（按 `metadata.orderNo` 反查，不做金额匹配）
- 不在控制台加重放入口：手动重扣（ADR 0034）只对 `FAILED` 生效，`PAYING` 的处置交给任务

## 后果

- `PAYING` 单在 10 分钟到 24 小时内自动收敛，`charge.pending` 不再长期堆积，账单名额自动释放
- 需要多存一个 `payment_method_id`：多一个可空外键，历史单为空时任务跳过，不影响既有查询
- 重放会再产生一次渠道调用，Stripe 不计费但会计入请求量；批次上限与 10 分钟间隔已限制频率
- 超过 24 小时仍未确定的单仍要人工处理，这类单在「扣款尝试」页可见（状态「支付中」+ 无失败原因）
