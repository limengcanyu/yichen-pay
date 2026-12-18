# 0046 套餐价目版本化：改价不影响存量订阅

- 状态：已采纳
- 日期：2026-12-18
- 关联：ADR 0031（计费任务）、ADR 0043（套餐主数据）、ADR 0044（控制台套餐管理）

## 背景

M37 的 `plan` 表把价格写在一行里（`amount_minor` / `currency`），ADR 0043 明确「金额是快照来源：
创建订阅时复制进订阅，改套餐不影响存量订阅」。但当时没有改价入口，也没有记住「这个订阅当初
绑的是哪一版价」，于是两个问题悬着：

1. **改价无处落地**。运营要给在售套餐涨价，只能「归档旧套餐 + 新建同 code 套餐」，但 `(merchant_id,
   code)` 唯一，新套餐必须换编码，订阅上的 `plan_code` 也会跟着分裂，报表按 code 聚合直接失真。
2. **订阅看不到价目来源**。订阅只有金额快照，出账后无法回答「这 299 元是哪一版价」。

续费出账的金额口径必须先定，否则任何改价能力都会污染计费内核。

## 决策

### 1. 续费出账按订阅金额快照，不读最新价目

`InvoiceWriter` 出账金额取 `subscription.amount()`，`SubscriptionBillingJob` 的账期推进与出账
**零改动**。价目版本只决定「新建订阅时抄哪个数」，不参与存量订阅的任何一期计费。

涨价对存量订阅生效只有一条路：显式迁移（本期不做，见「不做」）。这条口径的好处是不会出现
「客户不知道什么时候被涨价」「按天折算差价」这类争议，代价是涨价收益要靠新单与迁移动作。

### 2. 新增 `plan_price`，`retired_at IS NULL` 的那行是唯一在售价

```
plan_price(id, plan_id, version_no, amount_minor, currency, effective_from, status, retired_at, created_at)
```

- `uk_plan_price_version (plan_id, version_no)`：版本号商户内从 1 递增，由 `MAX(version_no) + 1` 推导，
  并发撞唯一索引即失败，不额外加锁。
- 部分唯一索引 `uk_plan_price_active ON plan_price (plan_id) WHERE retired_at IS NULL`：数据库层面
  保证一个套餐同时只有一个在售价，应用层逻辑写错也炸不出来第二个。
- 状态只有 `ACTIVE → RETIRED` 一条迁移（`PlanPriceStatus` 白名单），退款场景不存在，不做回滚。
- V20 迁移为每个存量 `plan` 回填一条 v1 在售价，`effective_from` 取套餐 `created_at`，
  保证上线当天「套餐一定有在售价」这个前提成立。

### 3. `plan.amount_minor` / `currency` 保留为「在售价投影」

`plan` 表两列不删，语义改成投影：改价时同一事务内同步写 `plan` 行与 `plan_price`。理由：

- 列表 SQL、`findByMerchantAndCode`、控制台套餐页、M37 的既有测试全部读 `plan` 行，删列要动
  `Plan` 聚合构造、`PlanRepository.list` 投影和五处读路径，风险与收益不匹配；
- 唯一真相仍是 `plan_price` 里 `retired_at IS NULL` 的那行，`plan` 行只是索引，ADR 里写清楚，
  并用集成测试断言「`plan.amount` 等于在售价目金额」防漂移。

### 4. 订阅记 `plan_price_id`，但不进聚合

`subscription.plan_price_id`（V20，可空，FK → `plan_price`）只在表上，`Subscription` 聚合不加字段，
沿用 ADR 0035 对 `payment_method_id` 的取舍：这是溯源元数据，不参与任何领域不变量。
可空是因为存量订阅（V20 之前创建）没有价目来源，且价目异常时建订阅仍要能落库。

### 5. 改价是一个事务里的三步

`POST /api/plans/{planId}/prices`：

1. 在售价目 `retire(now)`，`retired_at = now`、`status = RETIRED`；
2. 插入新价目，`version_no = MAX + 1`，`status = ACTIVE`，`effective_from` 可传，缺省 `now`；
3. `plan.reprice(amount, now)` 同步投影列，`plan.version + 1`。

拒绝规则（409 `PlanRepriceRejectedException`）：

- 套餐已 `ARCHIVED`：归档即停售，改价没有意义，要求先建新套餐；
- 币种与当前在售价不一致：同一套餐跨币种会让存量订阅的金额快照失去可比性；
- 新价与当前在售价完全相同：无意义的版本膨胀，直接拒绝而不是静默返回。

金额非正数、`effective_from` 与套餐创建时间无关的校验交给聚合构造器（400）。

`effective_from` 纯记录语义（「本价目从何时起对新建订阅生效」），不参与任何计算——因为续费按快照。
ADR 里明说这一点，避免后来人以为它会影响存量订阅。

### 6. 越权与不存在统一 404，沿用 ADR 0043

商户密钥只能改本商户套餐的价；`BillingMerchantScope.requireOwned` 在用例层校验，越权与不存在
都抛 `NoSuchElementException`。路径 `/api/plans/**` 已在 `ApiKeyFilter` 保护前缀、商户放行前缀、
限流前缀与 CSRF 忽略清单里，新增子路径无需再接线。

## 不做

- **批量迁移存量订阅到新价目**：需要单独 ADR 回答「迁移时点按旧价还是新价、当期账单要不要重开、
  是否按天折算」，本期只保证「改价不影响存量」这条底线。
- **控制台价目历史与改价 UI**：留给 M39-2，先让开放 API 与用例层稳定。
- **按比例/按天的价格调整与优惠券**：属于计费引擎能力，不在价目版本化范围内。
- **自然月账期**：`period_days` 仍是等长天数，与价目版本正交。

## 后果

- 涨价不再是「新编码套餐」，报表按 `plan_code` 聚合保持连续；
- 订阅可溯源到具体价目版本，为后续迁移与对账下钻留好字段；
- 引入一处双写（`plan` 投影 + `plan_price`），用部分唯一索引与集成测试兜底；
- 价目缺失时的建订阅兜底为 `plan.amount()` 且 `plan_price_id` 为空并记 WARN，避免因数据异常
  阻断开单。
