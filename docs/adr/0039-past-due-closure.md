# 0039 扣款耗尽后的订阅收口（M34-1）

## 状态

已采纳（M34-1）

## 背景

`SubscriptionChargeJob` 在重试阶梯（默认 1/3/5/7 天）耗尽后，只把 `ACTIVE` 订阅转成 `PAST_DUE`，
之后没有任何任务再碰它：

- 订阅永远停在 `PAST_DUE`，既不再扣款，也不会取消；客户换了卡也不会自动恢复
- 账单仍是 `OPEN`，且 `findOpenDueBefore` 只按 `due_at` 排序、不看订阅状态，这些「僵尸账单」
  会长期占据扫描批次的前排，`batch-size` 一旦被它们填满，后面新到期的账单就永远排不上号
- 运营只能靠人工发现，平台没有任何「欠费多久该停服」的口径

本期把这条尾巴收掉。

## 决策

### 1. `PAST_DUE` 超过宽限期自动转 `CANCELED`

新增 `PastDueClosureJob`，扫描 `PAST_DUE` 且 `updated_at <= asOf - grace-days` 的订阅，
调用聚合的 `cancel` 转 `CANCELED`。`PAST_DUE → CANCELED` 已在 `SubscriptionStatus` 白名单里，
不需要改状态机。

用 `updated_at` 作为「进入 PAST_DUE 的时间」而不是新增字段：`PAST_DUE` 之后扣款任务对它只会
返回 `SKIPPED`（不写库），余额、账期都不会再变，`updated_at` 在实践上就是进入逾期的时间。
这样不引入迁移，代价是「人工在 PAST_DUE 期间改过订阅」会把计时推后——这种操作本来就是人工介入，
推后计时反而是期望行为。

### 2. `grace-days <= 0` 表示只统计不取消

默认 `yichen.billing.past-due.grace-days=7`。配成 0 或负数时任务仍扫描并输出指标，但不执行取消，
给「先观察一段时间再开启自动停服」的团队留开关。指标 `yichen.billing.past_due.due`（Gauge）
始终暴露「已过宽限期仍逾期的订阅数」，告警与是否自动取消解耦。

### 3. 取消订阅不作废账单

账单保持 `OPEN`：钱可能还会到账（客户换卡后补付），作废会丢掉收款入口；已取消订阅的账单
由人工在控制台重扣或线下收款后走支付回调置 `PAID`。这条路已有能力（`markInvoicePaid` 不校验
订阅状态，`POST /api/console/billing/charge-attempts/{id}/retry` 只要求订阅非 `CANCELED`——
取消后不再允许自助重扣，符合预期）。

### 4. 扣款扫描排除已取消订阅的账单

`findOpenDueBefore` 改为 `JOIN subscription` 并限定 `s.status <> 'CANCELED'`，修掉僵尸账单占满
批次的饿死问题：订阅取消后账单按 ADR 0039 决策 3 仍为 `OPEN`，若不排除，每轮都会挤占 `batch-size`。

不按 `ACTIVE` 过滤，试过两次都不行：

- 只放 `ACTIVE` 会漏掉试用期预扣——扣款任务按 `lead-seconds` 提前扫，`TRIALING` 订阅的账单此时
  已到期，直接导致试用转正首笔扣款不发（首版被 `SubscriptionChargeJobIntegrationTest` 挡住）。
- 放 `IN ('TRIALING','ACTIVE')` 会破掉既有的「逾期订阅换卡后自动恢复」——`PAST_DUE` 订阅的账单
  扣款成功即可回到 `ACTIVE`（M31-2 的 `reactivatesPastDueSubscription` 契约）。

因此保留 `PAST_DUE` 参与自动扣款，逾期持续不再由扫描过滤控制，而由本期宽限期收口兜底：
超过 `grace-days` 直接转 `CANCELED`，账单从此不再进入扫描，也不再有撞卡重试。

### 5. 调度与配置

挂在既有 `SubscriptionBillingScheduler` 上，与计费、逾期、扣款收口共用
`yichen.billing.scheduler-enabled`（默认关闭）：

- `yichen.billing.past-due.cron` 默认 `0 30 4 * * *`（上海时区）
- `yichen.billing.past-due.batch-size` 默认 50
- 指标 `yichen.billing.past_due.scanned` / `canceled` / `skipped` / `failures`、Gauge `due`

### 6. 不做的事

- 不改 `PAST_DUE` 的进入条件（仍由扣款阶梯耗尽触发、账单逾期任务触发）
- 不做短信/邮件催收、不做停服时长阶梯（`PAST_DUE → SUSPENDED → CANCELED`），状态机保持四态
- 不做自动恢复：客户换卡后需要人工重扣或显式激活
- 不作废或自动结清账单

## 影响

- 迁移：无
- 契约：无新端点
- 配置：新增 `yichen.billing.past-due.*`
- 测试：新增 `PastDueClosureJobIntegrationTest`；`SubscriptionChargeJobIntegrationTest` 补
  「非 ACTIVE 订阅的到期账单不再进入扣款」；文档站与 README/CHANGELOG 同步
