# ADR 0041 控制台订阅写操作：取消、激活与手动出账（M36-1）

## 背景

M35-1 把订阅与账单搬上了控制台，但只有只读列表。运营和商户看到「试用中」「逾期」之后没有任何
可点的动作，必须回到开放 API 拼 `X-API-Key`：

- 客户打电话说「不续了」，商户只能让平台用密钥调 `POST /api/subscriptions/{id}/cancel`
- 试用到期后订阅不会自动转 `ACTIVE`（M30-1 的显式激活设计），商户无法自助结束试用
- 账期到了但计费任务没跑（`yichen.billing.scheduler-enabled` 默认关闭），运营需要能手动出账

这三件事的领域能力都已存在：`SubscriptionApplicationService.cancelSubscription/activateSubscription/
issueInvoice`，且都已支持 `scopeMerchantId`（M33-2）。所以这一期是**纯控制台接线**，不改领域模型、
不改状态机。

## 决策

### 1. 三个端点，全部复用既有用例方法

- `POST /api/console/billing/subscriptions/{id}/cancel` → `cancelSubscription(id, scope)`
- `POST /api/console/billing/subscriptions/{id}/activate` → `activateSubscription(id, scope)`
- `POST /api/console/billing/subscriptions/{id}/invoices` → `issueInvoice(id, new IssueInvoiceCommand(null), scope)`

`dueAt` 传 `null`，由工单层按「账期结束 + 7 天」兜底，与开放 API 行为一致。

取消语义完全交给聚合：`ACTIVE` 只登记 `cancelAtPeriodEnd`，`TRIALING` / `PAST_DUE` 立即转
`CANCELED`（ADR 0039 决策 1 的同一张白名单）。控制台不额外判断状态，避免两套规则打架。

### 2. 权限：登录即可，商户自助，越权 404

三个端点都声明为 `authenticated()`，不强制 `PLATFORM_ADMIN`：

- 订阅是商户自己的资产，取消与出账属于自助运营动作，卡成管理员专属会逼商户绕过控制台
- 商户用户的 `scopeMerchantId` 来自会话（`ConsoleSupport.tenantScope`），越权与不存在统一由
  `BillingMerchantScope.requireOwned` 抛 `NoSuchElementException` → 404

与「手动重扣限管理员」（ADR 0034）的区别：重扣会立即真实扣钱且不受阶梯约束，风险不对称；
取消订阅只是登记状态，出账不扣款（是否扣款由扣款任务或商户另行发起）。

### 3. 三个动作都写审计

- `SUBSCRIPTION_CANCEL` / `SUBSCRIPTION_ACTIVATE` / `INVOICE_ISSUE`
- `merchantId` 传 `ConsoleSupport.tenantScope(user)`：商户用户为本商户，管理员为 `null`
  （与既有约定一致，`audit_log.merchant_id` 为空表示平台级操作）
- `detail` 记动作结果：取消记「到期取消 / 立即取消 + 订阅状态」，出账记返回的账单号
- 审计写失败只记日志，不反向失败主流程（`ConsoleAuditRecorder` 既有行为）

### 4. 重复出账不报错

同一账期重复出账由 `uk_invoice_period` 兜底，`issueInvoice` 返回既有账单号。控制台页面上重复点
「出账」不会产生第二张账单，接口返回同一账单，审计多记一条——这是幂等接口的正常表现，不额外
做「是否新建」的判定（要判定就得查一次库，收益不足以抵成本）。

### 5. 前端：操作列 + 二次确认，按状态显示

订阅行操作列：

- `TRIALING` / `ACTIVE` / `PAST_DUE` 显示「取消订阅」
- `TRIALING` 显示「激活」
- `TRIALING` / `ACTIVE` 显示「出账」

三个动作都走 `ElMessageBox.confirm`，文案说明实际后果（`ACTIVE` 是到期取消、其余是立即取消）。
动作成功后重新拉列表并把返回的订阅状态刷到该行，不整表重排。

### 6. 不做账单作废

作废账单需要新增 `OPEN → VOID` / `DRAFT → VOID` 的状态迁移，属于领域变更，按项目硬性规则要同时改
状态机文档与测试，单独一期做（M36-2）。这一期不碰 `Invoice` 聚合。

## 不做的事

- 账单作废与作废原因（M36-2）
- 取消订阅时的退款/按比例结算（涉及钱，需要单独设计）
- 批量取消、批量出账
- 订阅创建（创建需要客户与账期参数，属接入动作，留在开放 API）

## 影响

- `ConsoleBillingController` 注入 `SubscriptionApplicationService`，新增 3 个 POST
- `ConsoleSecurityConfig` 三个 POST 声明为 `authenticated()`，必须放在 `/api/console/billing/**`
  的 `PLATFORM_ADMIN` 之前
- `docs/openapi.yaml` 新增 3 个路径与 `SubscriptionDetail` / `InvoiceDetail` 两个 schema
  （`OpenApiContractTest` 会校验路径与控制器映射一致）
- 前端 `SubscriptionListView` 加操作列与 3 个动作，spec 补「确认后调用接口」「商户用户同样可见」
- 无数据库迁移、无新索引
