# ADR 0040 控制台订阅与账单只读列表（M35-1）

## 背景

M33-2 放开了商户密钥对 `/api/subscriptions**`、`/api/invoices**`、`/api/payment-methods**` 的访问，
但控制台只有「扣款尝试」一个页面（M31-3）。运营与商户在界面上看不到订阅和账单本身：

- 商户想知道「我有几个订阅、账单还剩几张没付、哪张被取消了」，只能拼 API
- M34-1 的逾期收口把订阅转 `CANCELED`、账单留在 `OPEN`，运营需要能看到「谁被取消了、还欠几张单」，
  否则收口任务在界面上完全不可观测
- 扣款尝试页只能从支付单反查账单号，缺一张「账单 → 尝试」的入口

本期只补**只读列表**，不做任何写操作。

## 决策

### 1. 两个只读端点，放在 `/api/console/billing/**` 下

- `GET /api/console/billing/subscriptions`：过滤 `status`、`customerId`、`merchantId`（仅管理员有效）
- `GET /api/console/billing/invoices`：过滤 `status`、`subscriptionId`、`merchantId`（仅管理员有效）

参数与返回沿用既有控制台约定：`page`（从 0 起）/`size`（1–100），返回
`PageResponse{items,total,page,size}`，见 `ConsoleSupport.page/pageSize`。

不做嵌套资源（`/subscriptions/{id}/invoices`）：账单列表已支持 `subscriptionId` 过滤，前端在订阅行
点「账单」直接带参数跳转即可，少一个端点、少一套测试。

### 2. 租户切片复用 `ConsoleSupport.tenantScope`

商户用户强制取自身 `merchantId`，管理员默认全平台、可用 `merchantId` 参数收窄。切片方式与
`listChargeAttempts` 一致：`merchantId != null` 时拼 `AND s.merchant_id = :merchantId`，商户用户的
`merchantId` 来自会话、不接受请求参数覆盖——参数只在管理员分支生效（`tenantScope` 对商户用户
直接返回自身商户号，请求里的 `merchantId` 根本不会被读取）。

### 3. 直接写 `ConsoleQueryRepository`，不新增仓储端口

控制台读模型一直是「JOIN 出来的只读投影」，与领域仓储（按聚合读）分开。这一期两条 SQL 都是平表
投影，没有领域行为，放进 `ConsoleQueryRepository` 即可，避免为读模型再开端口。

账单行需要 `customer_id` 与 `merchant_id`，靠 `invoice JOIN subscription` 取（`invoice` 表按
ADR 0037 不冗余商户列）；订阅列表直接读 `subscription`。

### 4. 列表行只放运营判断所需的字段

订阅行：`id`、`merchantId`、`customerId`、`planCode`、`amountMinor`、`currency`、`status`、
当前账期起止、`trialEnd`、`cancelAtPeriodEnd`、`createdAt`、`updatedAt`。

账单行：`id`、`subscriptionId`、`customerId`、`merchantId`、`amountMinor`、`currency`、`status`、
账期起止、`dueAt`、`paidAt`、`paymentOrderId`、`createdAt`。

不做跨表聚合（如「每个订阅的未付账单数」「每张账单的扣款次数」）：会引入 GROUP BY 或
N+1，等页面真需要时再单独加，先用过滤+跳转满足。

### 5. 前端两页共用一套表格写法，菜单挂「交易」

`SubscriptionListView`（`/billing/subscriptions`）与 `InvoiceListView`（`/billing/invoices`），
路由不加 `meta.admin`：商户用户也能看，只是只能看到自己的数据。菜单放进 `tradeNav`，
排在「扣款尝试」之前——先看订阅、再看账单、最后看扣款尝试，符合「订阅 → 账单 → 收款」的排查顺序。

两页都只读：不提供取消订阅、作废账单、手动出账按钮。这些写操作走开放 API（需要平台密钥或商户密钥），
控制台入口留到后续期，避免把「点一下就真扣款/真取消」的能力放进只读页。

### 6. 查询不写审计

与既有的控制台查询端点一致：`audit_log` 只记写操作与密钥/Webhook 变更。读列表不记，避免把审计表
刷成访问日志。

## 不做的事

- 不做订阅/账单详情页（列表行已带全部字段，详情页等出现长字段或关联列表时再补）
- 不做导出（对账 CSV 已有，订阅账单导出等有真实需求）
- 不做控制台写操作（取消订阅、作废账单、手动出账）
- 不做跨商户汇总看板（并发、收入、逾期分布）

## 影响

- 新增 2 个控制台 GET 端点，需同步 `docs/openapi.yaml`（`OpenApiContractTest` 会校验路径与控制器一致）
- `ConsoleSecurityConfig` 要在 `/api/console/billing/**` 的 `PLATFORM_ADMIN` 之前显式放行两个
  `GET` 为 `authenticated()`，顺序错了商户用户会被 403
- 前端新增 2 个页面、2 个路由、2 个菜单项，各配 1 个 Vitest 用例（商户用户只读可见列表）
- 无数据库迁移，无新索引（`idx_subscription_customer`、`idx_invoice_subscription` 已覆盖过滤列；
  按 `status` 过滤在小数据量下走顺序扫描即可，等真慢再加）
