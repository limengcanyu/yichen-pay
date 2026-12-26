# 状态机

所有状态迁移以代码中的白名单为准（`PaymentStatus` / `RefundStatus` / `SubscriptionStatus` / `InvoiceStatus` /
`SettlementStatus` / `PlanStatus` / `PlanPriceStatus`，`PaymentMethodStatus` 是单条迁移、由聚合方法判定），
文档与代码不一致时以代码为准，并立即修正文档。这句话现在有守卫：`scripts/check_state_machine_doc.py`
双向比对下面每张迁移表与后端 `ALLOWED` 白名单，并在 CI 里跑（ADR 0164）。

## 支付单

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `CREATED` | `PAYING` | 用户发起支付 |
| `CREATED` | `CLOSED` | 超时关单或商户主动关单 |
| `CREATED` | `FAILED` | 预下单失败 |
| `PAYING` | `SUCCEEDED` | 渠道回调成功、主动查询确认成功，或结果未知收口任务重放确认成功 |
| `PAYING` | `FAILED` | 渠道回调失败、查询确认失败，或收口任务重放确认被拒 |
| `PAYING` | `CLOSED` | 支付超时关单 |
| `SUCCEEDED` | `REFUNDING` | 商户发起退款 |
| `REFUNDING` | `SUCCEEDED` | 退款失败，回到原状态 |
| `REFUNDING` | `PARTIALLY_REFUNDED` | 本次退款成功且仍有余额 |
| `REFUNDING` | `REFUNDED` | 本次退款后已全额退完 |
| `PARTIALLY_REFUNDED` | `REFUNDING` | 再次发起退款 |

终态：`FAILED`、`CLOSED`、`REFUNDED`。

```
CREATED ─┬─→ PAYING ─┬─→ SUCCEEDED ──→ REFUNDING ─┬─→ PARTIALLY_REFUNDED ─┐
         │           ├─→ FAILED                    ├─→ REFUNDED            │
         ├─→ CLOSED  └─→ CLOSED                    └─→ SUCCEEDED           │
         └─→ FAILED                                                        │
                        PARTIALLY_REFUNDED ──→ REFUNDING ←─────────────────┘
```

## 退款单

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `CREATED` | `PROCESSING` | 提交渠道 |
| `CREATED` | `FAILED` | 本地校验失败 |
| `PROCESSING` | `SUCCEEDED` | 渠道退款成功 |
| `PROCESSING` | `FAILED` | 渠道退款失败 |

终态：`SUCCEEDED`、`FAILED`。

`PROCESSING` 是可恢复状态：退款两阶段事务提交后若在调用渠道或写回结果时中断，
后台补偿任务会以同一退款单号重放渠道并推进到终态。渠道必须支持按退款单号幂等。

## 订阅（M2 已建模）

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `TRIALING` | `ACTIVE` | 试用结束并扣款成功 |
| `TRIALING` | `PAST_DUE` | 试用到期无卡超过宽限期，或试用期扣款阶梯耗尽（ADR 0050） |
| `TRIALING` | `CANCELED` | 试用期内取消 |
| `ACTIVE` | `PAST_DUE` | 扣款失败 |
| `PAST_DUE` | `ACTIVE` | 重试扣款成功 |
| `PAST_DUE` | `CANCELED` | 宽限期收口（ADR 0039）或用户取消 |
| `ACTIVE` | `CANCELED` | 已登记到期取消，推进账期时生效 |
| `ACTIVE` | `PAUSED` | 控制台暂停（ADR 0057） |
| `PAUSED` | `ACTIVE` | 控制台恢复，账期按暂停时长顺延（ADR 0057） |
| `PAUSED` | `CANCELED` | 暂停中直接取消 |

终态：`CANCELED`。

M31-2 起两个迁移的触发者不再只有人工：`SubscriptionChargeJob` 免密扣款成功即
`PAST_DUE → ACTIVE`（试用结束首次扣款为 `TRIALING → ACTIVE`），重试阶梯耗尽则
`ACTIVE → PAST_DUE`。任何一笔账单付清（自动扣款或人工收款）都会让 `TRIALING` / `PAST_DUE`
的订阅回到 `ACTIVE`；`CANCELED` 与已是 `ACTIVE` 的订阅不受影响。

M34-1 起 `PAST_DUE → CANCELED` 也有了自动触发者：`PastDueClosureJob` 在订阅进入 `PAST_DUE` 超过
宽限期（`yichen.billing.past-due.grace-days`，默认 7 天）后取消订阅，账单保持 `OPEN`（ADR 0039）。
`ACTIVE` 的取消仍是登记到期取消，只有 `TRIALING` / `PAST_DUE` 立即转 `CANCELED`。

M42-1 起 `TRIALING → PAST_DUE` 有了自动触发者：`TrialExpiryJob` 每小时扫一遍试用已到期仍为
`TRIALING` 的订阅，确保当前账期出账；有支付方式的把账单到期时间设成当前时刻交给
`SubscriptionChargeJob`，无支付方式的在 `yichen.billing.trial-grace-days`（默认 14 天）内保持
`TRIALING`，超期转 `PAST_DUE`（ADR 0050）。试用期扣款阶梯耗尽时 `SubscriptionChargeJob` 同样
把 `TRIALING` 转 `PAST_DUE`。

`PAUSED` 只与 `ACTIVE` 互通（ADR 0057）：暂停冻结账期推进与出账，暂停期间已出账单**不扣款、
不消耗阶梯、不转逾期**（ADR 0058），恢复时账期按暂停时长顺延，重试阶梯从剩余次数继续。
`TRIALING` 不允许暂停（试用期暂停无商业意义，也会让试用到期任务无从判断），已登记到期取消的
`ACTIVE` 也不允许（「到期取消」与「暂停顺延」两个时间点会互相打架，先撤销取消再暂停）。
`PAUSED → CANCELED` 是暂停中直接取消，与 `TRIALING` / `PAST_DUE` 的取消一样立即生效。

## 账单（M2 已建模）

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `DRAFT` | `OPEN` | 出账 |
| `DRAFT` | `VOID` | 草稿作废 |
| `OPEN` | `PAID` | 关联支付单支付成功 |
| `OPEN` | `VOID` | 账单作废 |

终态：`PAID`、`VOID`。

作废必须填原因（1–200 字），且账单不得有在途支付单（`CREATED` / `PAYING`）——回调回写对非 `OPEN`
账单是静默跳过，先作废再扣款会让资金与应收脱钩，存在在途单时接口返回 409（ADR 0042）。
作废只作用于账单：不动订阅、不写账本、不触发退款，作废后该账单退出逾期与扣款扫描。

扣款失败不改变账单状态：自动扣款被拒后账单仍是 `OPEN`，只把支付单置 `FAILED`，
便于继续按阶梯重试或人工收款。

## 结算单（M62 批次 / M62-2 出账）

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `DRAFT` | `CONFIRMED` | 运营确认这批数（`POST …/settlements/{batchId}/confirm`，ADR 0092） |
| `DRAFT` | `VOID` | 批次作废（未确认，可重新生成） |
| `CONFIRMED` | `SETTLED` | 出账并记入账本（`POST …/settlements/{batchId}/settle`，ADR 0093） |
| `CONFIRMED` | `VOID` | 出账前作废 |
| `SETTLED` | `REVERSED` | 冲红（`POST …/settlements/{batchId}/reverse`，ADR 0095） |

终态：`REVERSED`、`VOID`。

`DRAFT` 不直接出账，必须先 `CONFIRMED`：钱出去之前得有人认过这批数（ADR 0093）。
`DRAFT` / `CONFIRMED` 还没动钱，因此没有账本凭证，账本巡检与出账前闸门都按设计跳过它们
（ADR 0094、ADR 0098）。

`SETTLED` 不能作废——钱已经划出去并记了账，改数只能走冲红 `SETTLED → REVERSED`；
`REVERSED` 同样是终态，一张凭证只能被冲一次（ADR 0095）。作废与冲红都留痕，写审计。

## 支付方式（M31-1）

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `ACTIVE` | `REVOKED` | 解绑，或绑定新方法时被替换 |

终态：`REVOKED`。状态只进不退，重新绑定生成新记录。

## 套餐（M37-1）

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `ACTIVE` | `ARCHIVED` | 归档，归档后不能再建新订阅 |

终态：`ARCHIVED`。状态只进不退，不提供恢复；套餐不做软删除，归档只影响新订阅，
已按该套餐建好的订阅保留自己的价格快照（ADR 0043）。归档通过控制台
`POST /api/console/plans/{planId}/archive` 触发，已归档再归档按非法迁移返回 400（ADR 0044）。

## 价目版本（M39-1）

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `ACTIVE` | `RETIRED` | 改价：被新版本替换 |

终态：`RETIRED`。同一套餐同时只允许一个 `ACTIVE`（部分唯一索引 `uk_plan_price_active` 兜底）；
退役不退钱也不改存量订阅，订阅金额仍是创建时的快照，续费出账不读最新价目（ADR 0046）。

## 差异工单（M53 生成 / M54 处置 / M122 建模）

| 当前状态 | 目标状态 | 触发 |
|---|---|---|
| `OPEN` | `RESOLVED` | 运营核销并留下处理说明（`POST …/reconciliation/tickets/{id}/resolve`，ADR 0073；批量处理时已解决的算 `skipped`） |

终态：`RESOLVED`。

`RESOLVED` 不回 `OPEN`：工单是「这次差异的处置记录」，要重开只能新建工单——否则处理说明会被覆盖，
事后追责看不到原始判断。状态列表与 `BacklogMetrics` 的指标标签同源 `ReconTicketStatus`，
新增状态自动进指标（ADR 0170）。

## 迁移规则

1. 未列入白名单的迁移一律抛 `IllegalStateTransitionException`
2. 回调处理必须先查询当前状态，再判断是否可迁移，重复回调按幂等返回成功
3. 状态变更与账本凭证写入必须在同一数据库事务内，或通过 Outbox 保证最终一致
4. 回调可能早于创建方回写渠道交易号到达：`CREATED` 允许先按回调推进到 `PAYING`
   （见 ADR 0024），并发回调冲突按有界重试收敛，不向渠道返回 409
