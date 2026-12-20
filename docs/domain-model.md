# 领域模型

## 总览

| 聚合 | 职责 | 状态 |
|---|---|---|
| `PaymentOrder` 支付单 | 一笔收款的生命周期 | M0 已定义 |
| `RefundOrder` 退款单 | 针对支付单的单次退款 | M0 已定义 |
| `JournalEntry` 账本凭证 | 复式记账的原子单位 | M0 已定义 |
| `Subscription` 订阅 | 周期计费关系 | M2 已建模 |
| `Invoice` 账单 | 一次应收与发票 | M2 已建模 |
| `Plan` 套餐 | 商户可售的计费方案主数据 | M37 已建模 |
| `PlanPrice` 价目版本 | 套餐的价目历史，`ACTIVE` 的那一版是当前在售价 | M39 已建模 |

## PaymentOrder 支付单

| 字段 | 说明 |
|---|---|
| `id` | 支付单号，系统生成 |
| `merchantOrderNo` | 商户订单号，商户侧唯一 |
| `idempotencyKey` | 幂等键，与商户号组合唯一 |
| `amount` | 应收金额，最小货币单位为整数 |
| `status` | 见状态机；`TRIALING` 到期后由试用到期任务出账并分流（ADR 0050） |
| `provider` | 实际使用的渠道，如 `stripe` |
| `channelTradeNo` | 渠道侧交易号，成功后写入 |
| `refundedAmount` | 已退款金额，初始为 0 |
| `failureReason` | 失败原因，仅 `FAILED` 时有值 |

不变量：

1. `amount` 与 `refundedAmount` 必须同币种，且 `refundedAmount <= amount`
2. 状态只能按 [状态机](state-machine.md) 白名单迁移
3. `SUCCEEDED` 之后 `channelTradeNo` 不可为空
4. 终态（`FAILED` / `CLOSED` / `REFUNDED`）不可再迁移

## RefundOrder 退款单

| 字段 | 说明 |
|---|---|
| `id` | 退款单号 |
| `paymentOrderId` | 关联支付单，不可变 |
| `idempotencyKey` | 幂等键 |
| `amount` | 本次退款金额 |
| `status` | `CREATED` → `PROCESSING` → `SUCCEEDED` / `FAILED` |
| `channelRefundNo` | 渠道侧退款号，成功后写入 |

退款采用两阶段事务：先在事务内落 `PROCESSING` 并提交，事务外调用渠道，再在第二个事务写入
结果、账本与 Outbox。停滞超过阈值的 `PROCESSING` 退款单由补偿任务以同一退款单号重放，
因此渠道必须按退款单号幂等。

不变量：同一支付单下所有 `SUCCEEDED` 退款单金额之和不得超过支付金额。

## Subscription 订阅

| 字段 | 说明 |
|---|---|
| `id` | 订阅号 |
| `customerId` | 客户标识，对应商户侧客户 |
| `planCode` | 套餐编码 |
| `amount` | 每期金额，最小货币单位为整数 |
| `planPriceId` | 建订阅 / 换套餐时使用的价目版本，可空；金额仍是快照（ADR 0046） |
| `trialEnd` | 试用结束时间 |
| `currentPeriodStart` / `currentPeriodEnd` | 当前账期 |
| `periodUnit` / `periodLength` | 建订阅时从套餐抄下的账期快照；为空表示存量订阅按当前账期长度等长平移（ADR 0049） |
| `periodAnchorDay` | 自然月的锚定日（1–31），`1/31 → 2/28 → 3/31` 靠它不漂移 |
| `status` | 见状态机；`TRIALING` 到期后由试用到期任务出账并分流（ADR 0050） |
| `cancelAtPeriodEnd` | 是否已登记到期取消 |
| `pendingPlanCode` / `pendingAmount` / `pendingPlanPriceId` | 待生效套餐变更；`ACTIVE` 换套餐登记在这里，下一账期推进时应用并清空（ADR 0051） |

不变量：

1. `amount` 必须大于 0
2. 账期结束时间必须晚于开始时间，试用结束时间必须晚于创建时间
3. 状态只能按 [状态机](state-machine.md) 白名单迁移
4. `ACTIVE` 取消仅登记 `cancelAtPeriodEnd`，推进账期时才转为 `CANCELED`
5. 落库后按 `version` 乐观锁更新，冲突抛 `OptimisticLockConflictException`
6. `reprice` 迁移到新价目（ADR 0047）：只换金额快照，不动账期、状态与 `updatedAt`
   （`updatedAt` 被逾期宽限期当作进入逾期的时间点，ADR 0039）；只允许 `TRIALING` / `ACTIVE`
7. 存量订阅迁移只改 `amount` 与 `plan_price_id` 两列，`updated_at` 保持原值，`version` 照常自增
8. 换套餐（ADR 0051）：`TRIALING` 用 `changePlanNow` 立即替换并清空待生效；`ACTIVE` 用
   `schedulePlanChange` 只登记待生效，当前账期金额与已出账单不动；`PAST_DUE` / `CANCELED` 拒绝。
   币种不可变，目标与当前套餐（编码 + 金额）一致即拒；取消与到期取消都会清空待生效变更
9. 立即升降级（ADR 0052 / 0054）：`ACTIVE` 换到更高价用 `upgradePlanNow`（要求金额严格上升），
   换到更低价用 `downgradePlanNow`（要求金额严格下降），两者都立即替换 `planCode` / 金额 / 价目并清空
   待生效登记、刷新 `updatedAt`；资金流由用例层决定——升级另出补差账单，降级在当期账单已支付时退差价

## Invoice 账单

| 字段 | 说明 |
|---|---|
| `id` | 账单号 |
| `subscriptionId` | 关联订阅，不可变 |
| `amount` | 本期应收金额 |
| `kind` | `PERIOD` 正常账期账单 / `PRORATION` 升级补差账单（ADR 0052） |
| `periodStart` / `periodEnd` | 账单覆盖的账期 |
| `dueAt` | 应付款截止时间 |
| `status` | `DRAFT` → `OPEN` → `PAID` / `VOID` |
| `issuedAt` | 出账时间 |
| `paidAt` | 支付成功时间 |
| `paymentOrderId` | 支付成功后回写的支付单号 |
| `voidReason` | 作废原因，仅 `VOID` 时有值 |

不变量：

1. `amount` 必须大于 0，账期结束时间必须晚于开始时间
2. 只有 `OPEN` 账单可以支付成功，且必须记录支付单号
3. `PAID` / `VOID` 为终态
4. `(subscriptionId, periodStart)` 唯一，同一账期出账幂等（由唯一索引兜底）

支付单关联：账单不在自身聚合上存支付单字段，由 `payment_order.invoice_id` 反向关联；
部分唯一索引 `uk_payment_invoice_active`（`invoice_id IS NOT NULL AND status IN ('CREATED','PAYING')`）
保证同一账单最多一张在途支付单。支付成功后同一事务内回写账单 `PAID` 与 `paymentOrderId`，
仅 `OPEN` 账单可转 `PAID`；账单逾期不改账单状态，只把 `ACTIVE` 订阅置 `PAST_DUE`。

## Plan 套餐

| 字段 | 说明 |
|---|---|
| `id` | 套餐号 |
| `merchantId` | 归属商户，创建时从 API Key 上下文决定 |
| `code` | 商户内唯一编码，建订阅时按它定位套餐 |
| `name` | 展示名 |
| `amountMinor` / `currency` | 价格（最小货币单位），建订阅时复制进订阅 |
| `periodUnit` | 账期单位：`DAY` 等长天数，`MONTH` 自然月（ADR 0049） |
| `periodLength` | 周期数量：`DAY` 为天数，`MONTH` 为月数，1–120 |
| `trialDays` | 试用天数，必须 ≥ 1 |
| `status` | `ACTIVE` → `ARCHIVED` |

不变量：

1. `code` 与 `name` 非空；`amountMinor > 0`；`periodLength > 0`（≤ 120）；`trialDays >= 1`
2. `trialDays` 不允许为 0：`Subscription` 要求 `trialEnd > createdAt`，零试用需先改聚合（ADR 0043）
3. `(merchantId, code)` 唯一，由唯一索引 `uk_plan_merchant_code` 兜底，重复插入返回 false 后由用例转 409
4. 价格是快照来源而非引用：订阅只保存复制后的金额，改价不影响存量订阅（ADR 0046）
5. 只有 `ACTIVE` 套餐能建新订阅，`ARCHIVED` 抛 `PlanNotUsableException` → 409
6. 更新按 `version` 乐观锁
7. `amountMinor` / `currency` 是当前在售价的投影，唯一真相是 `PlanPrice` 里 `retired_at IS NULL` 的那行；
   改价在同一事务里退役旧版本、插入新版本并同步投影，币种不可变更

## PlanPrice 价目版本

| 字段 | 说明 |
|---|---|
| `id` | 价目号 |
| `planId` | 所属套餐 |
| `versionNo` | 套餐内版本号，从 1 递增，`(planId, versionNo)` 唯一 |
| `amountMinor` / `currency` | 本版本金额 |
| `effectiveFrom` | 对新建订阅生效的时间，仅作记录，不参与计费 |
| `status` | `ACTIVE` → `RETIRED` |
| `retiredAt` | 退役时间，`RETIRED` 时必有值 |

不变量：

1. `amountMinor > 0`；`versionNo >= 1`；`effectiveFrom` 非空
2. 同一套餐同时只允许一个 `ACTIVE`，由部分唯一索引 `uk_plan_price_active` 兜底
3. 退役只能从 `ACTIVE` 发起，重复退役抛 `IllegalStateTransitionException`
4. 订阅通过 `subscription.plan_price_id`（可空）溯源到具体价目版本，但订阅金额仍是快照（ADR 0046）
5. 存量订阅迁移（ADR 0047）只替换订阅金额与来源价目，不改价目版本本身；来源必须是该套餐已退役版本、
   目标必须是当前在售价，两者不同且币种一致

## PaymentMethod 支付方式

| 字段 | 说明 |
|---|---|
| `id` | 支付方式号 |
| `subscriptionId` | 关联订阅，不可变 |
| `provider` | 渠道标识，必须是已注册渠道 |
| `token` | 渠道返回的支付方式 token，只进不出 |
| `brand` / `last4` / `expMonth` / `expYear` | 展示用脱敏信息，可空 |
| `status` | `ACTIVE` → `REVOKED` |

不变量：

1. `provider` 与 `token` 非空；`last4` 为空或 4 位数字；`expMonth` 为 1-12
2. 不保存卡号、CVV、完整 PAN（合规红线），token 只在扣款时读取
3. 同一订阅最多一个 `ACTIVE` 支付方式，由部分唯一索引 `uk_payment_method_active` 兜底
4. 更新按 `version` 乐观锁，冲突抛 `OptimisticLockConflictException`

## OutboxEvent 出站事件

支付/退款状态变更时，在同一数据库事务内写入 `outbox_event`，由后台投递器异步推送给商户。

| 字段 | 说明 |
|---|---|
| `id` | 事件号，作为 `X-Yichen-Event-Id` 发送 |
| `aggregateType` / `aggregateId` | 聚合类型（`PAYMENT` / `REFUND`）与聚合标识 |
| `eventType` | `payment.succeeded` / `payment.failed` / `refund.succeeded` / `refund.failed` |
| `payloadJson` | 事件载荷，包含业务单号、渠道、金额、币种、状态、发生时间 |
| `status` | `PENDING` → `SENDING` → `SENT` / `DEAD` |
| `attempts` | 已投递次数 |
| `nextAttemptAt` | 下次可投递时间，用于指数退避 |
| `claimedAt` | 抢占为 `SENDING` 的时间，用于回收崩溃遗留事件 |

不变量：

1. `(aggregateType, aggregateId, eventType)` 唯一，重复回调不会重复入队
2. 只有 `PENDING` 事件可以被抢占为 `SENDING`，避免多实例重复发送
3. 超过 `maxAttempts` 后置为 `DEAD`，保留最后一次错误信息
4. `claimedAt` 超过 `yichen.webhook.sending-timeout-seconds` 的 `SENDING` 事件会被回收为 `PENDING` 重试

## JournalEntry 账本凭证

一张凭证由至少两条分录组成，借贷合计必须相等。

| 字段 | 说明 |
|---|---|
| `entryNo` | 凭证号，全局唯一 |
| `lines` | 分录列表，`accountCode` + `DEBIT`/`CREDIT` + `amount` |
| `occurredAt` | 业务发生时间 |

构造时即校验平衡，不平衡的凭证无法进入账本。

## 幂等规则

| 入口 | 幂等键 | 冲突行为 |
|---|---|---|
| 创建支付 | `merchantOrderNo` + `idempotencyKey` | 返回已存在支付单，不重复下单 |
| 渠道回调 | 渠道交易号 + 状态 | 重复回调直接返回成功 |
| 发起退款 | `idempotencyKey` | 返回已存在退款单 |

幂等键最终由数据库唯一索引兜底，应用层判断只是优化。

创建支付先在本地插入 `CREATED` 预占幂等键，再调用渠道；渠道未受理时删除预占单，
因此失败不会占用幂等键，可以用同一键重试。渠道已受理但本地尚未回写时，回调可以凭
`CREATED` 状态直接推进支付单（详见 ADR 0024）。

## 金额规则

- 全部使用 `long` 最小货币单位，禁止 `double` / `float`
- 运算使用 `Math.addExact` / `Math.subtractExact`，溢出直接失败
- 币种随金额一起传递，跨币种运算抛异常
