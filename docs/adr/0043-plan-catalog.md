# ADR 0043 套餐主数据（M37-1）

## 背景

M30 起订阅与账单能跑完整生命周期，但**套餐不是一等公民**：`POST /api/subscriptions` 要求调用方
自己给 `planCode`、`amountMinor`、`currency`、`periodStart`、`periodEnd`、`trialEnd`。同样的
`planCode = PRO` 在不同订阅上可以是 199 元、299 元或 99 元，也没有任何地方记录「PRO 应该收多少、
账期多长、试用几天」。

后果是具体的：

- 商户接入时必须在自己系统里维护一份价格表，与本平台的订阅参数靠人工对齐
- 对账时无法回答「这张账单金额对不对」，因为本地没有价格基准
- 同一商户的两笔 PRO 订阅账期长度可能不同，`SubscriptionBillingJob` 的等长推进照样跑，
  但这是两个不同的计费契约

这一期把套餐做成主数据：价格、账期长度、试用天数落库，按套餐创建订阅时由平台推导账期与金额。

## 决策

### 1. 新表 `plan`，商户内按编码唯一

```sql
plan(id, merchant_id, code, name, amount_minor, currency,
     period_days, trial_days, status, created_at, updated_at, version)
UNIQUE (merchant_id, code)
```

- `merchant_id` 非空、外键指向 `merchant`，与订阅同口径（ADR 0037）：套餐是商户自己的商品目录
- 唯一键放在 `(merchant_id, code)` 而不是全局 `code`：不同商户可以有各自的 `PRO`
- 不做软删除，`status` 只有 `ACTIVE` / `ARCHIVED` 两态：套餐一旦被订阅引用就不能物理删除，
  归档即可，存量订阅继续按原参数计费

### 2. 账期用 `period_days`，不引入自然月

现有 `Subscription` 只认 `Instant` 账期，`SubscriptionBillingJob` 按「当前账期长度等长推进」。
引入自然月（1 月 31 日 + 1 个月 = 2 月 28 日这类日历语义）需要重写账期推进与出账逻辑，
属于独立议题。本期用天数表达账期：`30` 近似月付、`365` 近似年付，并在字段注释里写明这是
「等长账期」而非日历月。需要真日历账期时另开 ADR。

### 3. 金额是**价格快照**，改套餐不影响存量订阅

`amount_minor` / `currency` 落在套餐上，创建订阅时复制进 `Subscription.amount`。之后套餐改价，
已创建的订阅仍按创建时的金额计费——订阅记录的是「双方当时约定的价格」，不是「指向价格表的引用」。
这与主流 SaaS 计费系统一致，也避免改价把存量账单金额悄悄改掉。

### 4. `trial_days >= 1`，暂不支持零试用

`Subscription` 聚合的不变量要求 `trialEnd > createdAt`（M2-4 定下的），零试用会让两者相等。
要支持「直接付费、无试用」需要先改聚合不变量与状态机入口，属于另一件事。所以表上加
`CHECK (trial_days >= 1)`，默认 14 天；ADR 里记下这个限制，而不是在用例层偷偷加一天。

### 5. 按套餐建订阅走独立端点

新增 `POST /api/subscriptions/from-plan`（body：`customerId`、`planCode`、可省略的 `startAt`），
不动既有 `POST /api/subscriptions`：

- 既有端点语义是「调用方给定全部参数」，SDK 与存量接入方依赖它
- 新端点语义是「只给客户与套餐，账期与金额由平台推导」，两种模式混在一个请求体里会让字段
  校验分支爆炸

推导规则：`periodStart = startAt`（省略取当前时刻）、`periodEnd = periodStart + period_days`、
`trialEnd = now + trial_days`。`startAt` 允许给未来时间（预建订阅），但不允许早于现在太多，
本期不做该限制，交给调用方。

### 6. 只有 `ACTIVE` 套餐能建新订阅

`ARCHIVED` 套餐用于新建订阅返回 409（`PlanNotUsableException`），存量订阅不受影响。
查询与列表不过滤状态，`status` 作为字段返回，由调用方自己决定展示。

### 7. 商户归属与鉴权

套餐归商户，`ApiKeyFilter` 把 `/api/plans` 加进受保护与商户密钥可访问两组前缀：

- 商户密钥：只能创建、查询、列出本商户口径的套餐，越权 404
- 平台全局密钥 / 开放模式：不限制商户，创建时必须能从上下文取到商户（取不到落默认商户）

`/api/plans` 还必须加进 `ConsoleSecurityConfig` 的 CSRF 忽略清单：控制台安全链对非 GET 请求默认要求
CSRF token，漏掉这一条会表现为开放 API 的 `POST /api/plans` 返回 403 而鉴权本身是通过的。
这是集成测试先于契约跑通前就暴露的坑，记录在此避免后续新增开放 API 前缀时重复踩。

创建套餐不写审计：当前审计只覆盖控制台侧的运营动作（ADR 0027/0041），开放 API 的写入口
（建订阅、出账）也没有审计。保持一致，不为单个新接口单独开先例。

## 影响

- Flyway `V19__add_plan.sql`
- `core.billing.Plan` / `PlanStatus` / `core.port.PlanRepository`
- `JdbcPlanRepository`、`PlanApplicationService`、`PlanController`
- `SubscriptionController` 增加 `POST /from-plan`
- `ConsoleSecurityConfig` CSRF 忽略清单加 `/api/plans/**`；`ApiKeyFilter` / `RateLimitFilter` 前缀同步
- 测试：套餐创建与唯一约束、归档后不能建订阅、按套餐建订阅推导账期、商户密钥越权 404
- 控制台页面留到 M37-2（本期只做后端与开放 API）

## 后续

- M37-2：控制台套餐列表与创建入口
- 真日历账期（自然月/年）与按比例结算
- 零试用（需要改 `Subscription` 的 `trialEnd > createdAt` 不变量）
- 套餐改价的历史版本化（本期只做快照，不做价目版本）
