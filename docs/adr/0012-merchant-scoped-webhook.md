# ADR 0012：Webhook 商户化

- 状态：已采纳
- 日期：2026-12-08

## 背景

ADR 0009 引入多商户后，出站 Webhook 仍是全局单端点：所有商户的支付/退款事件都投递到
`yichen.webhook.endpoint`，并用同一个 `yichen.webhook.secret` 签名。多租户接入时，任一接收方
都会收到其他商户的事件，接收方也无法区分事件归属，存在跨租户数据泄露。

## 决策

1. **事件补充商户归属**
   - `outbox_event` 增加可空 `merchant_id` 与 `(merchant_id, status, next_attempt_at)` 索引；
   - `OutboxMessage` 增加 `merchantId`，支付/退款事件从 `payment_order.merchant_id` 获取，
     同时写入 payload 的 `merchantId`，方便接收方路由与校验；
   - 存量事件没有商户归属，按未归属处理。

2. **商户级投递配置**
   - 新增 `merchant_webhook_config(merchant_id, endpoint, secret, enabled, ...)`；
   - 控制台 `GET/PUT /api/console/merchants/{merchantId}/webhook` 由平台管理员维护；
   - secret 需参与 HMAC 计算，只能明文保存，读取接口仅返回 `secretConfigured`，不回显明文。

3. **投递路由**
   - 事件有商户且该商户配置为启用、endpoint 与 secret 完整时，使用商户端点与商户密钥；
   - 否则回退全局 `yichen.webhook.endpoint/secret`，兼容单商户部署与渐进迁移；
   - 两者都不可用时，事件保留 PENDING 并延后重试，不消耗投递次数。

4. **投递日志按商户隔离**
   - 直接以 Outbox 作为投递记录，控制台 `GET /api/console/webhook/deliveries` 按登录商户过滤；
   - 平台管理员查看全量，避免再维护一张与 Outbox 状态容易不一致的投递表。

## 取舍

- **Outbox 增加路由键 vs 解析 payload**：新增列可直接索引并与状态过滤组合，避免每次投递解析
  JSON；代价是迁移与端口签名变更。
- **明文 secret vs 摘要**：与 API Key 不同，Webhook 签名必须使用原始密钥，无法只存摘要；
  通过限制管理接口为平台管理员、日志不回显来降低暴露面。
- **回退全局配置 vs 强制商户配置**：回退保证存量单商户部署不中断，但需明确“未配置商户”会收到
  全局端点事件；多租户生产环境应为每个商户配置独立端点。
- **复用 Outbox vs 独立投递表**：复用避免双写不一致，投递次数、错误与状态天然与重试逻辑同源；
  代价是投递日志与“待发送事件”共用一张表。

## 后果

- 不同商户的事件可投递到各自接收方并用各自密钥验签；
- 未配置 Webhook 的商户事件不会丢失，会在配置完成后继续投递；
- 全局 Webhook 仍可用于单商户部署或作为兜底；
- 平台管理员可在控制台查看投递状态与失败原因，商户用户只能看到本商户记录。
