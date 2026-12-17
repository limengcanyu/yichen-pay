# 0034 扣款尝试控制台与手动重扣（M31-3）

## 状态

已采纳（M31-3）

## 背景

M31-2 让订阅能自动扣款，但运维看不见发生了什么：账单为什么没收到钱、哪一笔扣款停在
`PAYING` 等对账、重试阶梯还剩几次，只有日志与指标。相关决策见
[0033](0033-subscription-payment-method-and-auto-charge.md)。

约束条件：

- 订阅与账单暂不挂商户（ADR 0030），没有商户维度的归属可切
- 扣款尝试没有独立表，`payment_order.invoice_id` + `status` 已能完整表达一次尝试
- 控制台已有平台管理员 / 商户用户两级角色与 CSRF 保护

## 决策

### 1. 扣款尝试是「支付单的视图」，不新增表

一次扣款尝试就是一条关联账单的支付单（M31-2 已如此设计），控制台只做读模型：

`GET /api/console/billing/charge-attempts?page&size&status&invoiceId`

行字段：`paymentOrderId`、`invoiceId`、`subscriptionId`、`customerId`、`attemptNo`（同一账单内
按创建顺序编号，SQL 窗口函数）、`amountMinor`、`currency`、`provider`、`status`、
`channelTradeNo`、`failureReason`、`createdAt`、`updatedAt`。

- 数据源：`payment_order` 关联 `invoice` 与 `subscription`，只取 `invoice_id IS NOT NULL` 的行
- `attemptNo` 用于区分「第几次尝试」，与 M31-2 的幂等键 `PAY-<账单号>-A<n>` 语义一致；
  手动重扣产生的单也占一个序号
- 不返回剩余重试次数与下次尝试时间：那取决于运行期配置与当前时间，放接口里会让读模型
  与扣款任务耦合；运维看 `status` 与 `failureReason` 已够判断

### 2. 手动重扣：只对失败尝试、只补一次，不改阶梯

`POST /api/console/billing/charge-attempts/{paymentOrderId}/retry`

前置条件（任一不满足即 409，不产生扣款）：

1. 支付单存在且关联账单（普通支付单 404/409，不做重扣）
2. 支付单状态为 `FAILED`；`SUCCEEDED`、`PAYING`、`CREATED` 一律拒绝，避免重复收款
3. 账单仍为 `OPEN`
4. 订阅存在且未 `CANCELED`
5. 订阅有有效支付方式（没有则提示先绑定，不自动降级）

执行方式复用 `PaymentApplicationService.chargeInvoice`：

- 幂等键 `PAY-<账单号>-M<n>`，`n` 为账单已失败次数，前缀 `M` 与自动阶梯的 `A` 区分，不会撞键
- 账单已有在途单时直接返回该单号，不重复扣款
- 返回新建（或复用）的支付单号与状态，前端据此提示成功 / 仍失败
- 审计动作 `CHARGE_RETRY`，目标类型 `PAYMENT_ORDER`，明细带账单号
- 指标 `yichen.billing.charge.manual_retry`

手动重扣不重置重试阶梯：失败后仍有新的 `FAILED` 支付单，自动任务的尝试序号自然 +1；
成功则账单 `PAID`、订阅按 M31-2 的规则恢复 `ACTIVE`。

### 3. 仅平台管理员

扣款尝试没有商户归属，授予商户用户等于越权，因此 `/api/console/billing/**` 统一
`hasRole("PLATFORM_ADMIN")`，放在 `/api/console/**` 的通用 `authenticated()` 之前。
商户账号访问返回 403，不返回空列表。

### 4. 控制台页面

新增「扣款尝试」页（`/billing/charge-attempts`，仅管理员菜单可见）：

- 顶部状态筛选（全部 / `FAILED` / `PAYING` / `SUCCEEDED`），分页 20 条
- 每行展示账单号、订阅号、客户号、金额、渠道、状态、失败原因、创建时间
- `FAILED` 行提供「重扣」按钮，二次确认后调用重扣接口，按返回状态提示成功或仍失败

不做：控制台不创建 / 编辑订阅与账单，不展示账本凭证，不支持批量重扣。

## 后果

- 扣款失败与「结果未知」的单在控制台可见，运维不用翻日志定位
- 手动重扣与自动扣款共用同一扣款用例与幂等规则，不存在两套扣款逻辑
- 平台管理员成为唯一的扣款运营角色；多租户计费上线时要重新设计归属与权限
- 读模型依赖 `payment_order.invoice_id`，未来的分次扣款（部分支付）需要单独建模
