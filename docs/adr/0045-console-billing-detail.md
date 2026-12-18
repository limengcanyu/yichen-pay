# ADR 0045 控制台订阅与账单详情（M38-1）

## 背景

M35 给了订阅与账单的只读列表，M36 补了取消、结束试用、出账与作废，M31-3 给了扣款尝试列表。
但控制台至今只能「看列表」，点不进单条：

- 「这个商户为什么转逾期」——要看它最近几期账单是不是都没付、扣款是不是都在失败，现在得在
  订阅列表、账单列表、扣款尝试列表三个页面之间反复用 id 过滤
- 「这张账单为什么三次都没扣成功」——要看这张账单的扣款尝试链（每次尝试的支付单号、状态、失败原因），
  扣款尝试页只能按 `invoiceId` 手填过滤
- 订阅绑了什么卡、是否已过期，`subscription_payment_method` 只有开放 API 的查询接口，控制台看不到

排障路径是控制台每天都要走的路。这一期只补**只读详情**：不改领域模型、不加 Flyway 迁移、
不碰状态机与金额口径，风险集中在查询与权限接线上。

## 决策

### 1. 两个聚合端点，一次返回「本体 + 关联片段」

- `GET /api/console/billing/subscriptions/{subscriptionId}`：订阅本体、当前支付方式（脱敏）、
  账单统计（总数 / 待支付 / 已支付 / 已作废）、最近 5 张账单、最近 5 次扣款尝试
- `GET /api/console/billing/invoices/{invoiceId}`：账单本体（含 `issuedAt` / `paidAt` / `voidReason` /
  `paymentOrderId`）、来源订阅摘要、该账单**全部**扣款尝试（按时间正序，带尝试序号）

不做「详情 + 分页子列表」的多接口组合：详情页要解决的是「一屏看清」，前端连打四五个接口既慢，
也让「这一屏的数据是不是同一时刻的」变得没法回答。片段用服务端固定上限（5 条）截断，需要全量时
再去对应的列表页带过滤条件查——列表页已经支持 `subscriptionId` / `invoiceId` 过滤。

### 2. 仍走 `ConsoleQueryRepository` 手写投影，不新增仓储端口

与 ADR 0040、ADR 0044 同一条取舍：控制台的「拼装视图」是展示需求，不进 `SubscriptionRepository` /
`InvoiceRepository` 端口。端口只服务用例；详情页要的是 join 后的读模型，塞进端口会让写侧也背上
读模型字段。

### 3. 越权与不存在统一 404，先查主表带租户条件

查询顺序固定：主表查询带上 `merchantId` 条件（平台管理员为 `null`，不过滤），查不到直接 404；
命中后再按主键查支付方式、账单、扣款尝试等子表——子表查询不再重复租户条件，因为主表已证明归属。
这样商户用户拿别人的 id 得到的与「id 不存在」完全一致，不泄露 id 是否存在。

### 4. 安全配置必须显式声明这两个 GET 为 `authenticated()`

`ConsoleSecurityConfig` 里 `GET /api/console/billing/subscriptions` 是**精确匹配**的
`authenticated()`，`/api/console/billing/subscriptions/{subscriptionId}` 这种带路径变量的请求会落到
后面的 `/api/console/billing/**` → `hasRole("PLATFORM_ADMIN")`。不补规则的话，商户用户点进自己的
订阅会拿到 403。因此两个详情 GET 必须与三个列表 GET 并列声明，且排在 `/api/console/billing/**`
之前。这是 M37-1 的 `/api/plans/**` 漏在 CSRF 忽略清单之外的同一类接线坑。

### 5. 支付方式只出脱敏字段，永不返回 token

`subscription_payment_method.token` 是渠道侧凭证，详情响应只给 `provider` / `brand` / `last4` /
`expMonth` / `expYear` / `status`。与 M31-1「查询永不返回 token」保持一致，不给控制台开口子。

### 6. 查询不写审计

只读查询不产生审计记录，与 M35 的订阅、账单、扣款尝试列表同一取舍。审计只覆盖会改变状态的动作。

## 影响

- `app.console.ConsoleQueryRepository`：新增 `findSubscriptionDetail(subscriptionId, merchantId)`、
  `findInvoiceDetail(invoiceId, merchantId)`
- `app.console.ConsoleViews`：新增 `SubscriptionDetailView`、`PaymentMethodSummary`、
  `BillingStats`、`InvoiceDetailView`、`SubscriptionBrief`
- `app.console.ConsoleBillingController`：新增两个 GET，未命中返回 404
- `app.console.ConsoleSecurityConfig`：两个详情 GET 加入 `authenticated()` 组
- `docs/openapi.yaml`：两个控制台路径与新增 schema
- 测试：订阅详情含支付方式与账单统计、账单详情返回完整尝试链与序号、商户越权 404、
  不存在 404、未登录 401

## 后续

- M38-2：前端两个详情页（列表行可点入、面包屑返回、扣款尝试倒序显示失败原因）
- 价目版本化（ADR 0043 的后续项，开工前先答「续费按快照还是按现价」）
- 订阅详情页上的「换卡」入口（需要渠道 token 采集，属于 M31-1 的范围外）
