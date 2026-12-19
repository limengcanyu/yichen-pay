# 0047 存量订阅迁移到新价目：只改快照、不动账单

- 状态：已采纳
- 日期：2026-12-19
- 关联：ADR 0031（计费任务）、ADR 0039（逾期宽限期）、ADR 0046（价目版本化）

## 背景

ADR 0046 把「改价不影响存量订阅」定为底线，同时把「批量迁移存量订阅到新价目」列为不做的事，
需要单独一份 ADR 回答四个问题：

1. 迁移从哪个时点生效——当期还是下一账期；
2. 已经出好的账单（尤其 `OPEN` 待收款）要不要重开；
3. 要不要按天折算差价；
4. 迁错了能不能回滚。

不做这件事的代价是：涨价只有「新客户按新价、老客户永远原价」一条路，运营没有任何落地手段，
M39 的价目版本也就只能看不能用。

## 决策

### 1. 迁移只改订阅快照与来源价目，不碰账期、不碰账单

`subscription.amount_minor` 与 `subscription.plan_price_id` 是迁移唯一改动的两个字段；
`current_period_start` / `current_period_end` / `trial_end` / `status` 一律不动。

已出账单（`DRAFT` / `OPEN` / `PAID` / `VOID`）**不重开、不作废、不调金额**。账单是已发生的债权凭据，
重开会同时冲击账本与对账口径。要让当期按新价生效，走已有的人工路径：
`POST /api/console/billing/invoices/{id}/void` 作废后调 `POST .../invoices` 重新出账（M36-1/M36-2），
这条路径本来就写审计，可追溯。

### 2. 不做按天折算

迁移等价于「从这个订阅的下一次续费起按新价」。当期剩余天数的差价不退不补。
理由：按天折算要么产生一笔金额为零或几分的补差账单，要么要在账本里多记一类调整分录，
两者都把计费内核拖进按比例结算的复杂度，而中小 SaaS 的涨价动作通常宁可让老客户多用一个周期。

### 3. 只迁 `TRIALING` 与 `ACTIVE`

- `PAST_DUE`：催收优先，此时涨价既不合理也会稀释逾期信号；
- `CANCELED`：不再续费，迁移没有意义；
- 更硬的理由是 ADR 0039 用 `subscription.updated_at` 当「进入逾期时间」，迁移若写这一行会重置宽限期，
  让本该被收口的逾期订阅多活一轮。

### 4. `Subscription.reprice` 不更新 `updated_at`，但仍走版本乐观锁

理由同第 3 条：`updated_at` 在 `PAST_DUE` 语义里已经被占用，不能再兼职「最近改动时间」。
代价是「最近更新时间」不再反映改价——改价的留痕改由迁移台账（第 5 条）与控制台审计承担，
`version` 照常自增，并发改写仍会被乐观锁挡下。

金额不变量放在聚合里：非空、非负、币种不可变更（与 `Plan.reprice` 一致）。

### 5. 两张台账表，批次 + 逐订阅

```
plan_price_migration(id, plan_id, from_price_id, to_price_id, merchant_id,
                     migrated_count, skipped_count, created_at)
plan_price_migration_item(id, migration_id, subscription_id,
                          previous_amount_minor, new_amount_minor, created_at)
```

批次回答「谁在什么时候把哪个套餐从哪一版迁到哪一版、迁了几条跳了几条」，item 回答「哪些订阅被改过、
改前改后各是多少」。台账只增不改，不提供删除——查错时它是唯一的线下依据。
表放 app 层（运营数据，不进 `core`），读写用 `JdbcClient` 手写 SQL，与 `audit_log`、`channel_statement` 同口径。

### 6. 迁移对象用「商户 + 套餐编码 + 来源价目」定位，金额不一致的不动

订阅表只有 `merchant_id` 与 `plan_code`（没有 `plan_id`），因此扫描条件是：

```
merchant_id = :merchantId
AND plan_code = :planCode
AND status IN ('TRIALING', 'ACTIVE')
AND (plan_price_id = :fromPriceId
     OR (plan_price_id IS NULL AND amount_minor = :fromAmountMinor))
```

`plan_price_id` 为空是 ADR 0046 的兼容分支（M39 之前建的订阅、或价目缺失时回退套餐投影），
这类订阅用「金额等于来源价目」作保守判定；金额被人工改过（与来源价目不一致）的订阅一律跳过，
不覆盖人工定价。跳过数计入 `skipped_count`，不产生 item。

### 7. 分批 + 幂等，不自动调度

单次调用最多处理 `limit` 条（默认 200，上限 1000），返回 `migrated` / `skipped` / `remaining`，
运营重复调用直到 `remaining = 0`。幂等靠状态本身：迁过的订阅 `plan_price_id` 已是目标价目，
不再命中扫描条件；`uk_plan_price_active` 保证目标价目同时只有一个。

不做定时任务：迁移是商业决策，不是数据修复，自动跑一次就意味着一次不受控的涨价。

### 8. 前置校验与越权

- 套餐必须存在且在售（归档套餐不能再改价，也不能迁移）；
- `fromPriceId` 必须属于该套餐且已退役（`RETIRED`）；`toPriceId` 必须是该套餐当前在售价
  （`retired_at IS NULL`），两者相同 → 409；
- 越权与不存在统一 404，沿用 ADR 0043；
- 控制台入口写审计 `PLAN_PRICE_MIGRATE`，detail 含套餐编码、版本号变化与迁移条数。

## 不做

- **按天折算与补差账单**：见决策 2。
- **迁移回滚/撤销**：迁移可重复执行但不可撤销；要退回旧价只能再改一次价（生成新版本）再迁一次。
- **自动调度迁移**：见决策 7。
- **只迁部分客户/按客户筛选**：需要用户维度条件，留给有明确需求时再做。
- **迁移前置的预览/试算接口**：本期用返回的 `remaining` 判断影响面，不做「先看影响多少客户」的演练接口。

## 后果

- 涨价终于有落地手段，且不会改任何历史账单，账本与对账口径不变；
- `updated_at` 语义收窄为「状态与账期变更时间」，改价时间只能从台账查；
- 新增两张只增不改的运营表，持续增长靠 `created_at` 与 `plan_id` 索引，暂不做保留期清理
  （迁移是低频动作，量级远小于审计日志）；
- 迁移后 `subscription.amount` 与 `plan` 投影可能不再一致（老客户停留在旧价），这是有意的：
  `plan` 投影只代表在售价，不代表存量订阅。
