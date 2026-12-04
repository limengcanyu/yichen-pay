# ADR 0002：M3 多渠道路由、失败降级与出站 Webhook

- 状态：已采纳
- 日期：2026-12-04

## 背景

M1/M2 的应用服务直接注入唯一的 `PaymentGateway`，由 `yichen.gateway` 在 `fake` 与 `stripe`
之间二选一。M3 需要同时注册多个渠道，按策略选择渠道下单，并在渠道不可用时降级；
同时把支付/退款结果可靠地推送给商户。

约束：

1. `core` 模块保持纯 Java，不引入 Spring。
2. 支付单必须记录实际使用的渠道，退款与回调必须回到原渠道，不能按当前默认渠道重新路由。
3. 任何重试都不能造成重复扣款。
4. 出站 Webhook 不能阻塞支付主链路，也不能因为推送失败而回滚账务。

## 决策

### 1. 渠道注册与路由

- 保持 `PaymentGateway` 端口不变，新增 `core.routing.GatewayRegistry`：
  - 构造时校验渠道列表非空、`provider()` 唯一、默认渠道已注册。
  - `routingOrder()` 返回「默认渠道优先，其余按注册顺序」的候选列表。
  - `require(provider)` 按支付单记录的渠道精确查找。
- `PaymentApplicationServiceImpl` 改为依赖 `GatewayRegistry`：
  - 创建支付：从 `routingOrder()` 取候选渠道。
  - 退款：`require(order.provider())`，必须退回原渠道。
  - 回调：`require(provider)`，按通知路径中的渠道验签。
- 配置保留 `yichen.gateway` 作为**默认路由渠道**，新增 `yichen.gateways` 作为**启用渠道集合**
  （逗号分隔）。`yichen.gateways` 缺省时回退到 `yichen.gateway`，兼容旧配置。
- 对账使用的 `ChannelStatementPort` 通过 `yichen.reconciliation.provider`
  （缺省取 `yichen.gateway`）在已注册的流水提供者中选择，避免多渠道下注入歧义。

当前路由策略是「首选渠道优先」，不引入可插拔策略接口；等出现按金额、成功率或成本路由的
真实需求时再抽象。

### 2. 下单失败重试与降级

- 新增 `core.port.ChannelException`，携带 `retryable` 标记。适配器把网络异常、超时、
  HTTP 5xx/429 归类为可重试，业务参数错误与 4xx 归类为不可重试。
- 只有 `create` 阶段参与重试/降级：`create` 只预下单，不捕获资金，失败后换渠道不会重复扣款。
- 可重试失败：按 `routingOrder()` 依次尝试下一个渠道；不可重试失败：立即抛出，不降级。
- 全部渠道失败：不落支付单，抛出异常；调用方可用同一幂等键重试。
- 回调与退款不跨渠道重试：回调必须命中原渠道；退款失败沿用现有「恢复原状态并返回失败」逻辑。

### 3. 出站 Webhook 与 Outbox

- 新增 `outbox_event` 表（Flyway `V4`）。支付/退款状态变更与事件写入在**同一数据库事务**内完成。
- 事件唯一键 `(aggregate_type, aggregate_id, event_type)`，保证重复回调不会重复入队。
- 事件由应用层生成，载荷包含业务单号、渠道、金额、币种、状态、发生时间，落库时序列化为 JSON。
- 后台调度器轮询 `PENDING` 事件：
  - 先通过条件 `UPDATE` 抢占事件（`status = 'SENDING'`），避免多实例重复发送。
  - 使用 `HttpClient` POST 到 `yichen.webhook.endpoint`。
  - 请求头携带 `X-Yichen-Event-Id`、`X-Yichen-Event-Type`、`X-Yichen-Timestamp` 和
    `X-Yichen-Signature: v1=<hex(HMAC-SHA256(secret, timestamp + "." + body))>`。
  - 2xx 视为成功；否则按指数退避重试，超过 `maxAttempts` 置 `DEAD`。
  - 接收方应以 `X-Yichen-Event-Id` 做幂等。
- Webhook 默认关闭（`yichen.webhook.enabled=false`），事件会保留在 Outbox，启用后可继续投递。

## 后果

正面：

- 业务层只依赖注册表，新增渠道只需增加一个 `PaymentGateway` Bean。
- 退款/回调精确回到原渠道，避免跨渠道错账。
- Outbox 保证「账务成功则事件不丢」，Webhook 异步化不拖慢支付主链路。

负面与限制：

- 单进程内重试，进程崩溃时正在 `SENDING` 的事件需要人工或后续补偿任务回收。
- 当前没有商户级 Webhook 配置，endpoint/secret 为全局配置，M5 前只适合单商户自建场景。
- 路由策略只有首选优先，没有成功率、成本、限额等动态因子。
- 渠道下单失败没有独立的 attempts 审计表，失败原因只体现在异常信息与日志中。
