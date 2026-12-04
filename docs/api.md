# API 参考

HTTP 契约以 [openapi.yaml](openapi.yaml) 为唯一事实来源（OpenAPI 3.0.3），可直接导入
Swagger Editor、Postman 或 Apifox 调试。

!!! warning "生产鉴权"
    未配置 `YICHEN_API_KEY` 时业务接口默认无认证，生产部署必须配置该密钥，并置于带限流与 TLS 的网关之后。
    配置后，支付、退款、对账与调试接口要求请求头 `X-API-Key`；渠道通知仍由适配器验签。
    调试端点 `/api/dev/**` 默认关闭，仅本地演示时通过 `YICHEN_DEV_ENDPOINTS_ENABLED=true` 开启。

## 端点

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/api/payments` | 创建支付单（按幂等键去重） |
| `GET` | `/api/payments/{id}` | 查询支付单 |
| `POST` | `/api/payments/{id}/refunds` | 发起全额或部分退款 |
| `POST` | `/api/notifications/{provider}` | 接收渠道异步通知（适配器验签） |
| `POST` | `/api/reconciliation/batches?bizDate=YYYY-MM-DD` | 触发日终对账 |
| `GET` | `/api/reconciliation/batches/{batchId}` | 查询批次明细与差错工单 |
| `POST` | `/api/reconciliation/tickets/{ticketId}/resolve` | 处理差错工单 |
| `POST` | `/api/dev/payments/{orderNo}/pay` | 模拟渠道支付成功（仅调试） |

## 约定

- 金额一律为最小货币单位（分）的整数，字段名以 `Minor` 结尾
- 所有写操作必须携带幂等键，由数据库唯一索引兜底
- 状态只能按白名单迁移，非法迁移返回 `400`
- 错误响应统一为 `{"message": "..."}`

## 错误码

| HTTP | 含义 | 示例 |
|---|---|---|
| `401` | 已启用 API Key，但请求头缺失或密钥错误 | `{"message":"API Key 缺失或无效"}` |
| `400` | 参数非法、状态迁移不允许、超额退款 | `{"message":"退款金额超过可退余额: 0"}` |
| `404` | 支付单、批次或工单不存在 | `{"message":"支付单不存在: PO-xxx"}` |
| `409` | 并发退款冲突（乐观锁） | `{"message":"支付单已被并发修改"}` |
| `502` | 渠道返回错误 | `{"message":"所有渠道下单失败: ..."}` |

## 支付状态

`CREATED` → `PAYING` → `SUCCEEDED` / `FAILED` / `CLOSED`，退款期间经过 `REFUNDING`，
最终为 `PARTIALLY_REFUNDED` 或 `REFUNDED`。完整迁移规则见[状态机](state-machine.md)。

## 通知回调

回调报文由渠道适配器验签后解析：

- Stripe：校验 `Stripe-Signature` 的 HMAC 与时间戳窗口，超过容忍期拒绝
- fake：仅本地演示，报文格式 `orderNo=PO-xxx&status=SUCCEEDED`

重复通知幂等，只有 `PAYING` 状态的支付单会推进状态。
