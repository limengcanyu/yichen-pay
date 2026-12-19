# 0050 试用到期收口：自动出账、交给扣款任务，无卡宽限后转逾期

- 状态：已采纳
- 日期：2026-12-19
- 关联：ADR 0031（计费任务）、ADR 0032（账单收款与逾期）、ADR 0033（自动扣款）、ADR 0039（逾期收口）、ADR 0049（自然月账期）

## 背景

M30 建订阅一律从 `TRIALING` 开始，M30-2 的计费任务只扫 `ACTIVE`，M31 的自动扣款只扫 `OPEN` 账单。
结果是一条断链：**试用期结束没有任何任务处理**。订阅会永久停在 `TRIALING`——不出账、不扣款、
不逾期、也不会被 `PastDueClosureJob` 收口，只有运营在控制台点「出账」再手工收款才会转 `ACTIVE`。
按套餐建订阅（`POST /api/subscriptions/from-plan`）默认 14 天试用，这条路径上的客户最容易踩到。

要补这条链，需要回答：

1. 试用到期由谁负责、做什么；
2. 有支付方式和没有支付方式分别怎么处理；
3. 试用到期能不能直接进 `PAST_DUE`（当前状态机不允许）；
4. 与既有计费、扣款、逾期、宽限收口任务如何不打架。

## 决策

### 1. 新增 `TrialExpiryJob`，只做「出账 + 决定是否逾期」

扫 `status = 'TRIALING' AND trial_end <= asOf`（`SubscriptionRepository.findTrialExpired`），逐条：

- **确保当前账期有账单**：调 `InvoiceWriter.issueCurrentPeriod`，幂等由 `(subscription_id, period_start)`
  唯一索引兜底，重复执行返回既有账单，不重复出账。
- **有卡**：`dueAt = asOf`，让 `SubscriptionChargeJob` 当轮就能命中（默认 `dueAt = 账期结束 + 7 天`
  会把第一次扣款推迟一周）；订阅保持 `TRIALING`，扣款成功由 `markInvoicePaid` 转 `ACTIVE`（M31-2 既有路径）。
- **无卡**：`dueAt` 用默认值，账单等客户手动支付或绑卡后自动扣；试用结束后的 `trial-grace-days`
  （默认 14）内保持 `TRIALING`，超期才转 `PAST_DUE`。

### 2. 状态机新增 `TRIALING → PAST_DUE`

`SubscriptionStatus` 白名单加这一条边。语义是「试用到期没有可用的扣款方式，或试用期扣款失败」，
与 `ACTIVE → PAST_DUE`（账期扣款失败）并列，之后都交给 `PastDueClosureJob` 按 `grace-days`
（默认 7 天）取消。不新增状态：`PAST_DUE` 已经表达「欠费待收」，再加 `TRIAL_EXPIRED` 会让
控制台、账单与收口逻辑多一套分支。

`Subscription.markPastDue` 不用改，白名单放行即可。

### 3. 试用期扣款失败也计入逾期

`SubscriptionChargeJob.markExhausted` 原来只把 `ACTIVE` 转 `PAST_DUE`。改为 `ACTIVE` 或
`TRIALING` 都转：试用期第一次扣款失败、重试阶梯（默认 1/3/5/7 天）耗尽后不转，订阅会永远停在
`TRIALING`，等于把问题留给人工。

### 4. 与既有任务的边界

- `SubscriptionBillingJob` 仍只推进 `ACTIVE`，不碰试用期；
- `InvoiceOverdueJob` 仍只把 `ACTIVE` 转 `PAST_DUE`，试用期账单逾期由 `TrialExpiryJob` 先接管，
  避免两个任务对同一订阅写库；
- `PastDueClosureJob` 不变；
- 三个任务共用 `yichen.billing.scheduler-enabled` 与 `yichen.billing.zone`，`TrialExpiryJob` 独立 cron
  `yichen.billing.trial-expiry-cron`，默认每小时第 15 分钟（与扣款 05、结果收口每 10 分钟错开）。

### 5. 可观测性

指标：`yichen.billing.trial.invoiced`（出账数）、`yichen.billing.trial.grace`（无卡宽限内）、
`yichen.billing.trial.past_due`（超期转逾期）、`yichen.billing.trial.skipped`（并发冲突）、
`yichen.billing.trial.failures`；Gauge `yichen.billing.trial.due` 每轮处理完用
`countTrialExpired(asOf)` 重算，暴露「试用已到期仍未处理」的存量。

## 不做

- **试用期按天折算金额**：试用期账单就是整期金额，折算属于 proration，另开 ADR。
- **试用期延长 / 暂停**：没有接口与字段，运营需要就走「取消 + 重建订阅」。
- **试用到期自动取消**：只转 `PAST_DUE`，由既有宽限收口决定取消时机，保持与账期逾期一致。
- **控制台试用到期手动触发**：任务每小时跑，不需要额外按钮。

## 后果

- 按套餐建订阅的客户在试用结束后会被自动出账并尝试扣款，不再依赖运营手工点「出账」；
- 状态机多一条 `TRIALING → PAST_DUE`，`docs/state-machine.md` 与 `SubscriptionTest` 同步更新；
- 无卡客户在 14 天宽限后进入 `PAST_DUE`，再 7 天未付被取消，账单保持 `OPEN` 可继续收款；
- 新增一个每小时任务与一组指标，不新增表、不改账单与扣款语义。
