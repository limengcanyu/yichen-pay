# 0048 控制台换卡入口：只绑定不解绑，token 手工录入

- 状态：已采纳
- 日期：2026-12-19
- 关联：ADR 0033（支付方式与自动扣款）、ADR 0038（订阅商户级隔离）、ADR 0045（控制台订阅详情）

## 背景

M31-1 就把「绑定新方法在同一事务内吊销旧方法」做成了用例层行为，开放 API
`POST /api/subscriptions/{id}/payment-methods` 一直可用；但控制台只能看，订阅详情页的支付方式卡
（ADR 0045）在卡过期或客户换卡时是个死胡同：运营要么去调开放 API，要么让客户重开订阅。
控制台补一个换卡入口，需要回答三个问题：

1. 只做「换卡」还是同时做「解绑」；
2. token 从哪来——平台要不要自己收卡号；
3. 控制台入口与开放 API 是两套逻辑还是一套。

## 决策

### 1. 只提供「绑定即替换」，不提供解绑按钮

`POST /api/console/billing/subscriptions/{subscriptionId}/payment-method` 直接复用
`PaymentMethodApplicationService.bind`：同一事务里先吊销旧的 `ACTIVE`，再插入新的，部分唯一索引
`uk_payment_method_active` 兜底。控制台不做「先解绑再绑定」的两步操作——中间失败会让订阅在一段时间内
处于「没有扣款方式」的状态，下一轮 `SubscriptionChargeJob` 只会 SKIPPED，问题要等到对账才暴露。
真要解绑（客户主动撤销授权）仍走开放 API 的 `DELETE /api/payment-methods/{id}`。

### 2. token 由渠道侧签发，控制台只收 token 与展示字段

平台不接触卡号、CVV、完整 PAN（合规红线）。控制台表单收 `provider` / `token` / `brand` / `last4` /
`expMonth` / `expYear` 六个字段，与开放 API 的 `BindPaymentMethodRequest` 完全一致；`token` 必须是
渠道侧（Stripe.js、POS 终端、渠道后台）已经签发好的支付方式号。控制台入口面向运营与联调，
**不是**给终端客户填卡号的收银台。

`provider` 必须已在 `GatewayRegistry` 注册，否则 400；这也是唯一一处「控制台比开放 API 多一层校验」
的地方（开放 API 同样校验，两条路径共用 `gateways.require`）。

### 3. 一条用例、两条入口，语义完全一致

控制台端点只做三件事：取登录用户的商户切片、调 `bind(subscriptionId, command, scope)`、写审计。
商户用户只能给本商户订阅换卡，越权与不存在统一 404（沿用 ADR 0038 的 `BillingMerchantScope`）。
开放 API 与 `sdk` 不受影响，不新增第二套绑定逻辑。

响应返回 `PaymentMethodDetail`（`id` / `provider` / `brand` / `last4` / `expMonth` / `expYear` /
`status`），**永不包含 token**。审计 action `PAYMENT_METHOD_BIND`，target `SUBSCRIPTION`，detail 形如
「控制台换卡，渠道=stripe，visa **** 4242，12/2030」——只写脱敏信息。

### 4. 前端：详情页支付方式卡上的「换卡」对话框

`SubscriptionDetailView` 的支付方式卡加「换卡」按钮（未绑定时也叫「绑定支付方式」），
对话框字段与后端一致：渠道（下拉给 `fake` / `stripe` 并允许自填，未注册渠道由服务端 400 拒绝）、
token（password 输入、提交后清空）、卡组织、后四位、有效期月/年。提交成功后重新拉订阅详情，`ACTIVE` 支付方式立即变成新卡。

## 不做

- **控制台解绑**：见决策 1，避免「没有扣款方式」的窗口。
- **卡号输入与校验位（Luhn）校验**：平台不收卡号，校验发生在渠道侧。
- **3DS / SCA 流程**：首次 `off_session` 扣款若被渠道要求强验证会失败，这属于商户前端用渠道 SDK
  完成的流程，控制台不接管、不模拟。
- **支付方式历史列表**：详情页只展示当前 `ACTIVE` 一条（ADR 0045 的取舍），已吊销的不展示。

## 后果

- 卡过期/换卡从「打电话找开发调 API」变成控制台两次点击，且与自动扣款走同一条回写路径；
- 控制台多一个能改扣款方式的写入口，风险靠「只绑定不解绑 + 审计留痕 + 商户切片」控制；
- token 仍只在库里与扣款时使用，任何查询与审计都不出现，合规红线不变。
