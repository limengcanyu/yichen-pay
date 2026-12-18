# 0038 订阅与账单的商户级隔离（M33-2）

## 状态

已采纳（M33-2）

## 背景

M33-1（ADR 0037）在数据层补齐了订阅的商户归属：`subscription.merchant_id`，账单与扣款单沿订阅继承。
但读路径仍是「谁都能看全部」：

- `/api/subscriptions/{id}`、`/activate`、`/cancel`、`/invoices` 只按 ID 取，不校验归属，
  商户 A 的密钥拿到商户 B 的订阅号即可读写
- `GET /api/subscriptions?customerId=` 不限商户，`customer_id` 恰好重名就串数据
- 控制台扣款尝试 `GET /api/console/billing/charge-attempts` 仍 `PLATFORM_ADMIN` 专属，
  `ConsoleQueryRepository.listChargeAttempts` 的 SQL 也没有商户条件，商户用户看不到自己的扣款情况

M33-1 只补了写入口的归属，读入口的越权面尚未收口，本期补齐。

## 决策

### 1. 是否受限由「是否使用商户密钥」判定，而不是 `merchantId` 是否为空

`ApiKeyFilter` 对平台全局密钥也会把默认商户写进 `MERCHANT_ATTRIBUTE`，用「属性为空」判断平台身份会误伤：
平台密钥会被限制成只能看 `MRC-DEFAULT`，跨商户运维能力消失。

因此新增判定以 `MERCHANT_KEY_ATTRIBUTE`（M15 引入，只有商户密钥才设置）为准：

- 携带商户密钥 → 受限，只能访问本商户的订阅与账单
- 平台全局密钥 / 未配置鉴权的开放模式 → 不受限，行为与现在一致

判定逻辑收敛在 `SubscriptionMerchantGuard`（app 层），控制器只负责取属性后调用，避免每个端点各写一遍。

### 2. 商户密钥的可用路径扩到订阅子树

`ApiKeyFilter` 原先只放行 `/api/payments`（ADR 0030 时期订阅只允许平台密钥）。本期把
`/api/subscriptions`、`/api/invoices`、`/api/payment-methods` 一并纳入商户密钥可用前缀；
`/api/reconciliation` 与 `/api/dev` 仍只允许平台密钥。鉴权层放行后，归属校验由
`BillingMerchantScope` 在用例层完成，两层缺一不可：只放行不校验等于全网可读，
只校验不放行则商户根本进不来。

### 3. 越权一律 404，不返回 403

订阅号是随机 UUID，403 等于告诉调用方「这个号存在但不是你的」。与 M16「越权 404」保持一致：
先按 ID 取，取不到 404；取到了但商户不匹配，同样 404。

### 4. 列表按商户在 SQL 里过滤，不在内存里过滤

`GET /api/subscriptions?customerId=` 的 `limit` 是 SQL 级限制，内存过滤会导致「取了 50 条、过滤后剩 3 条」的假分页。
端口新增 `findByCustomerId(customerId, merchantId, limit)`，`merchantId` 为空表示不过滤（平台视角）。

### 5. 控制台：扣款尝试对商户只读开放，重扣仍限管理员

- `GET /api/console/billing/charge-attempts` 放开到 `authenticated`，按 `ConsoleSupport.tenantScope(user)` 切片；
  SQL 增加 `AND s.merchant_id = :merchantId`（`LEFT JOIN subscription` 已有，改 `JOIN` 保证归属可判定）
- `POST /api/console/billing/charge-attempts/{id}/retry` 保持 `PLATFORM_ADMIN`：重扣会真实发起渠道扣款，
  与自动扣款、退款补偿同级，不做商户自助
- 安全配置按「先具体、后通配」顺序声明，`GET` 规则在 `/api/console/billing/**` 之前
- 前端「扣款尝试」从 `adminNav` 移到 `tradeNav`，重扣按钮按 `isAdmin` 隐藏；路由 `meta.admin` 去掉

### 6. 不做的事

- 不为 `invoice` 单加 `merchant_id`：归属仍由 `subscription_id` 继承（ADR 0037）
- 不做平台管理员代客创建订阅（`merchantId` 仍只从鉴权上下文来）
- 不做订阅/账单的分页、计划编码搜索等查询增强
- 不改已有路径与响应结构，只新增 404 分支

## 影响

- 契约：`GET /api/subscriptions/{id}` 等端点在商户密钥下新增 404；`docs/openapi.yaml`、`docs/api.md` 补说明
- 控制台：商户用户新增「扣款尝试」只读页；管理员视角不变
- 测试：新增 `SubscriptionMerchantScopeIntegrationTest`（开放 API 越权 404、列表切片）与
  `ConsoleBillingScopeIntegrationTest`（商户切片、重扣 403）；既有 `ChargeAttemptConsoleIntegrationTest` 回归
