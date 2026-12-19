# 0049 自然月账期：单位化账期 + 锚定日，存量订阅保持等长平移

- 状态：已采纳
- 日期：2026-12-19
- 关联：ADR 0031（订阅计费任务）、ADR 0043（套餐主数据）、ADR 0046（价目版本）、ADR 0039（逾期收口）

## 背景

M37 建套餐时账期只有 `period_days` 一个字段，M39-1 又明确「续费出账仍按订阅金额快照，
`SubscriptionBillingJob` 零改动」。ADR 0043 把「自然月需重写账期算法，另开 ADR」写成了待办。
现在的问题是客户按「每月 199 元」卖，而系统按 30 天推账期：一年会多出 5 天，账单日和自然月对不上；
反过来按 31 天推，2 月又会被压成 3 月初。要支持自然月，必须回答四件事：

1. 账期规则存在哪、以什么形式表达；
2. 1/31 加一个月落在 2/28 之后，下个月回到 31 号还是继续 28 号；
3. 存量订阅（只有等长天数快照）怎么不被这次变更影响；
4. 时区基准取哪个。

## 决策

### 1. 账期升为值对象 `BillingPeriod(unit, length)`，单位 `DAY` / `MONTH`

`core.billing.BillingPeriod` 负责「从起点推一个周期」这一件事，`Plan` 用它描述套餐账期，
`Subscription` 用它做账期快照。`DAY` 语义与今天的 `period_days` 完全一致（`length` 是天数），
`MONTH` 的 `length` 是月数。长度上限 120，避免误填出十年账期的订阅。

`plan` 表的 `period_days` 用 V22 直接重命名为 `period_length`，并新增 `period_unit`（默认 `DAY`）。
**不做「新列 + 旧列双写」**：两个语义重叠的列迟早漂移，重命名只影响仓储与投影，不改数据。

### 2. 自然月按「锚定日」推进，月末钳制不累计

`BillingPeriod.nextEnd(start, anchorDay, zone)`：把 `start` 换到目标时区，`YearMonth` 加
`length` 个月，日号取 `min(anchorDay, 目标月天数)`，时分秒保持不变。

锚定日存在 `subscription.period_anchor_day`，建订阅时取账期开始日的日号（`MONTH` 必填，
`DAY` 为空）。于是 1/31 起的月付订阅是 1/31 → 2/28 → **3/31** → 4/30 → 5/31，
而不是一路漂到 28 号。没有锚定日时退化为「用本次账期开始日的日号」，与 `plusMonths` 行为一致。

选择锚定日而不是「每次从上期结束加一个月」，是因为后者会让 31 号客户每月少付 1–3 天，
一年少收近一周；Stripe 的 billing cycle anchor 也是这个口径。

### 3. 存量订阅不迁移：账期快照为空就沿用等长平移

`subscription.period_unit` / `period_length` / `period_anchor_day` 都可空，V22 不回填。
为空时 `SubscriptionBillingJob` 走原来的 `Duration.between(期初, 期末)` 等长平移，行为与 M30 完全一致；
只有在建订阅（含 `POST /api/subscriptions/from-plan`）时才从套餐抄快照。

理由：存量订阅已经被客户按「30 天」付过钱，静默改成自然月会让某一期凭空变长或变短；
要切自然月，走「结束旧订阅 + 按套餐重新建订阅」的人工路径，和 M40 价目迁移「不重开账单」是同一取舍。

### 4. 时区沿用 `yichen.billing.zone`（默认 `Asia/Shanghai`）

自然月的「哪一天结束」依赖时区。计费任务、按套餐建订阅、锚定日计算统一读
`yichen.billing.zone`，默认与对账的 `yichen.reconciliation.zone` 一致（`Asia/Shanghai`）。
不做「按商户时区」——当前没有商户时区主数据，引入它属于多时区计费，另开 ADR。

### 5. 契约兼容：`periodUnit` + `periodLength` 优先，`periodDays` 保留为按天别名

`POST /api/plans` 与控制台建套餐的请求体新增 `periodUnit` / `periodLength`；旧的 `periodDays`
仍接受，等价于 `DAY` + 该天数。解析顺序：有 `periodLength` 用新字段（`periodUnit` 缺省 `DAY`），
否则用 `periodDays`，都缺则 400。这样已有的调用方和测试不用改，新前端只发新字段。

`PlanDetail` / 控制台 `PlanRow` 暴露 `periodUnit` + `periodLength`，不再有 `periodDays`；
`SubscriptionDetail` 增加 `periodUnit` / `periodLength` / `periodAnchorDay`（存量为空）。

## 不做

- **存量订阅自动迁移到自然月**：见决策 3。
- **按商户/客户时区计费**：单一 `yichen.billing.zone`。
- **月末最后一天的语义选项**（「每月最后一天」而不是「每月 31 日」）：当前只支持固定日号 + 钳制；
  「末日锚定」需要额外的锚定类型，等有客户提出再做。
- **按自然月折算（按天 prorate）**：中途升降级、按天折算不在本期范围。
- **年付 / 周付单位**：`PeriodUnit` 先只开 `DAY` / `MONTH`，`YEAR` 可以用 `MONTH 12` 表达。

## 后果

- 月付订阅的账单日与自然月对齐，31 号客户不会因 2 月被永久挤到 28 号；
- 套餐与订阅各多两三个字段，`Plan` 聚合从 `int periodDays` 改为值对象，仓储、投影、契约、前端表单同步调整；
- 存量订阅行为不变，`SubscriptionBillingJob` 只多一条「有快照按快照、没有快照按原逻辑」的分支；
- 自然月推进依赖时区配置，部署时必须显式设置 `yichen.billing.zone`（默认值已可用）。
