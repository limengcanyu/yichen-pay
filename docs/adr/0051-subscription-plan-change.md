# 0051 订阅换套餐：试用期立即生效、正常计费期末生效，不折算不退款

- 状态：已采纳
- 日期：2026-12-19
- 关联：ADR 0030（订阅计费范围）、ADR 0031（计费任务与账期推进）、ADR 0033（自动扣款）、ADR 0037（订阅商户归属）、ADR 0046（价目版本化）、ADR 0049（自然月账期）、ADR 0050（试用到期收口）

## 背景

M37 之后订阅只能由套餐创建，创建时就固定了 `planCode` 与金额快照，**没有换套餐入口**。
客户从试用转正式想升级、或者用错了套餐，只能「取消 + 重建订阅」：旧订阅被迫作废，账期与账单
历史被切断，已出账单也没有归宿。

要补这个能力，必须先回答钱怎么算：

1. 试用期内换套餐要不要折算？——试用期还没有任何一期收款，不存在已收资金，**折算没有意义**；
2. 正常计费中换套餐要不要立刻按天折算并出差额账单？——立即折算意味着升级要补差价、
   降级要退款，等于把资金流打通到「部分期退款」，属于 proration，复杂度远大于本里程碑；
3. 已出账单怎么办？——重开账单要处理在途支付单与已收资金，风险最高的一环。

本 ADR 只做「无资金流」的换套餐：**立即切换或期末切换，不折算、不退款、不重开账单**。

## 决策

### 1. 按状态分两种生效方式

- `TRIALING`：**立即生效**（`Subscription.changePlanNow`）。试用期还没收过钱，直接替换
  `planCode` / `amount` / `planPriceId`，并清空可能存在的待生效登记。试用到期由 `TrialExpiryJob`
  按**新金额**出账（ADR 0050 的链路不变）。
- `ACTIVE`：**登记到下一账期生效**（`Subscription.schedulePlanChange`）。当前账期金额与已出账单
  一律不动，只写 `pending_plan_code` / `pending_amount_minor` / `pending_plan_price_id` 三个字段；
  在 `advancePeriod` 里先应用 pending 再推进账期，随后 `SubscriptionBillingJob` 按新金额出账。
- `PAST_DUE` / `CANCELED`：**拒绝**（`PlanChangeRejectedException` → 409）。前者先收款或换卡收口，
  后者已是终态；给欠费订阅换套餐只会让逾期金额语义混乱。

### 2. 金额取套餐在售价目并快照

换套餐时的 `amount` 取 `PlanRepository.findActivePrice`（ADR 0046 的在售价目），与建订阅同一口径，
不是读 `plan.amount_minor` 投影。快照写入订阅后，套餐后续改价不影响已登记的这次变更。
价目缺失、套餐已归档、币种与订阅不一致、目标与当前套餐（编码与金额）完全一致，都返回 409。

### 3. 计费任务零改动

`SubscriptionBillingJob` 不需要知道换套餐：`advancePeriod` 内部完成 pending 应用，
出账用的仍是 `subscription.amount()`。`SubscriptionChargeJob`、`InvoiceOverdueJob`、
`PastDueClosureJob` 同样零改动。

### 4. 终态与取消要清 pending

`cancel()` 的 `ACTIVE` 分支（登记到期取消）和 `advancePeriod` 的 `cancelAtPeriodEnd` 分支都会
`clearPendingPlanChange()`：订阅要结束了，再留一个「下一账期换套餐」是矛盾的账。
`cancelPendingPlanChange(now)` 作为领域能力保留（供后续撤单入口使用），本里程碑不暴露 REST。

### 5. 商户作用域与审计

目标套餐必须与订阅同商户（不是「请求方有权限就行」）：跨商户换套餐会让账务归属错位。
商户密钥只能换本商户订阅与套餐，越权与不存在统一 404（复用 `BillingMerchantScope`）。
控制台写审计 `SUBSCRIPTION_PLAN_CHANGE`，detail 记目标套餐、金额与是否待生效；开放 API 不审计。

### 6. 表结构只加三列

`V23__add_pending_plan_change.sql` 给 `subscription` 加 `pending_plan_code`、`pending_amount_minor`、
`pending_plan_price_id`，配 `ck_subscription_pending_plan_pair`（编码与金额同空同非空）、
`ck_subscription_pending_amount`（> 0）与指向 `plan_price(id)` 的外键。不新建「套餐变更单」表：
一次登记就是当前待生效状态，没有多版本历史需求，多一张表反而要处理并发与撤销。

## 不做

- **按天折算（proration）**：升级补差价、降级退差额，以及随之而来的差额账单、部分期退款，留到 M42-3。
- **已出账单重开或按天拆分**：要让新价当期生效，仍走「作废账单 + 重新出账」的人工路径（ADR 0042）。
- **换套餐的待生效撤回入口**：领域方法已有，REST 与按钮留到有真实诉求时再加。
- **试用期重算**：换套餐不重置 `trialEnd`，续期不在这次变更里。

## 后果

- 客户可以在不退款、不重建订阅的前提下换套餐；试用期立刻按新价出账，正常计费从下一账期开始按新价收；
- 订阅多了「待生效变更」这一状态，控制台详情与订阅行展示 `pendingPlanCode` / 金额 / 生效时间；
- 契约新增 `POST /api/subscriptions/{id}/plan` 与 `POST /api/console/billing/subscriptions/{subscriptionId}/plan`，
  响应复用 `SubscriptionDetail`（新增 `pendingPlanCode` / `pendingAmountMinor` / `pendingEffectiveAt`）；
- 降级要到期末才降，客户侧沟通需要说明「不按天退差价」这一约束；
- 真正的「立即生效 + 差额」需要 M42-3，届时本 ADR 的待生效字段仍可复用为 proration 的登记载体。
