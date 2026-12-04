# 易宸 Yichen Pay

> 开源支付编排与账务内核，让「钱对得上」成为默认行为。

## 这是什么

易宸（Yichen Pay）是面向 SaaS 收款场景的开源支付基础设施，包含三块能力：

- **支付编排**：多渠道统一接入、路由、重试与降级，业务代码不感知渠道差异
- **账务内核**：复式记账，每笔资金变动借贷必相等
- **对账能力**：业务单、渠道单、资金流水三方核对，差错有独立处理流程

## 合规声明

本项目是**技术中间件**，不提供支付业务，不涉及资金存管、清算与备付金。
接入方须自行取得所在地要求的支付业务资质，并独立承担合规责任。
项目作者不对任何接入方的业务行为负责。

## 架构

```
接入层    API 网关 / 收银台 / 商户 SDK / Webhook
应用层    支付单 / 退款单 / 分账 / 对账任务
领域层    状态机 / 幂等控制 / 路由策略 / 风控规则
渠道适配  Stripe / 支付宝 / 微信支付 / 银联
账务核心  复式账本 / 账户余额 / 清结算 / 差错处理
```

请求自上而下，渠道回调反向回流。

## 模块

| 模块 | 职责 | 依赖 |
|---|---|---|
| `yichen-pay-core` | 领域模型、状态机、端口定义，无框架依赖 | 无 |
| `yichen-pay-ledger` | 复式记账模型 | core |
| `yichen-pay-app` | 应用服务（用例编排） | core |
| `yichen-pay-adapter-stripe` | Stripe 渠道适配器 | core |

## 当前状态

**M1 完成**：支付单创建、查询、退款、渠道回调全链路可跑，支持 `fake` 与 `stripe` 两种渠道。
Stripe 真实联调需提供测试密钥；当前不对外暴露 `client_secret`，前端收银台属于后续阶段。

**M2 完成**：复式记账凭证、乐观锁与并发退款保护、日终对账与差错工单，以及订阅与账单领域建模。

**M3 完成**：多渠道注册与首选路由、下单失败重试降级、基于 Outbox 的出站 Webhook
（HMAC-SHA256 签名、指数退避与 DEAD 状态）。

**M4 进行中**：已完成可观测性（Actuator + Micrometer/Prometheus、健康检查、结构化日志）
与退款两阶段事务、Outbox `SENDING` 自动回收；压测、安全审计与一键部署待后续交付。

## Roadmap

- [x] M0 规划与骨架
- [x] M1 单渠道端到端（Stripe 测试模式）：创建 → 支付 → 回调 → 查询 → 退款
- [x] M2 复式账本与日终对账
- [x] M3 多渠道路由、重试降级与出站 Webhook
- [ ] M4 可观测性、压测、安全审计、一键部署
  - [x] 可观测性（Actuator / Micrometer / Prometheus / 结构化日志）
  - [x] 技术债：退款两阶段事务、Outbox 卡单回收
  - [ ] 压测、安全审计、一键部署
- [ ] M5 文档站、SDK、社区治理

## 开发

需要 JDK 21 + Maven 3.9+。

```bash
mvn test          # 运行单元测试与集成测试
mvn package       # 编译打包
```

### 本地运行

```bash
docker compose up -d
mvn -DskipTests install
mvn -pl yichen-pay-app spring-boot:run
```

演示流程（fake 渠道，不涉及真实资金）：

```bash
# 1. 创建支付
curl -s -X POST localhost:8080/api/payments \
  -H 'Content-Type: application/json' \
  -d '{"merchantOrderNo":"M-1001","amountMinor":9900,"currency":"CNY","subject":"Pro 订阅","idempotencyKey":"idem-1001"}'

# 2. 查询支付单
curl -s localhost:8080/api/payments/<id>

# 3. 模拟渠道回调成功
curl -s -X POST localhost:8080/api/dev/payments/<id>/pay

# 4. 全额退款
curl -s -X POST localhost:8080/api/payments/<id>/refunds \
  -H 'Content-Type: application/json' \
  -d '{"amountMinor":9900,"currency":"CNY","idempotencyKey":"refund-1","reason":"取消"}'
```

### 切换到 Stripe 渠道

```bash
export YICHEN_GATEWAY=stripe
export STRIPE_SECRET_KEY=sk_test_xxx
export STRIPE_WEBHOOK_SECRET=whsec_xxx
mvn -pl yichen-pay-app spring-boot:run
```

Webhook 地址填 `https://你的域名/api/notifications/stripe`。
适配器会用 `Stripe-Signature` 验签，超过 5 分钟的通知会被拒绝。

### 多渠道路由与降级

```bash
# 同时启用 fake 与 stripe，默认走 fake
export YICHEN_GATEWAYS=fake,stripe
export YICHEN_GATEWAY=fake
```

- `YICHEN_GATEWAYS`：启用的渠道集合，逗号分隔。
- `YICHEN_GATEWAY`：默认路由渠道，必须包含在启用集合中。
- 创建支付时按「默认渠道优先」的顺序尝试；渠道返回可重试错误时自动降级到下一个渠道。
- 退款与回调按支付单记录的 `provider` 精确回到原渠道，不会重新路由。

### 出站 Webhook

```bash
export YICHEN_WEBHOOK_ENABLED=true
export YICHEN_WEBHOOK_ENDPOINT=https://your-app.example.com/yichen/webhook
export YICHEN_WEBHOOK_SECRET=whsec_your_signing_secret
```

支付/退款事件先写入 `outbox_event`，再由后台投递器异步发送。请求头：

| Header | 含义 |
|---|---|
| `X-Yichen-Event-Id` | 事件号，接收方用于幂等 |
| `X-Yichen-Event-Type` | 事件类型，如 `payment.succeeded` |
| `X-Yichen-Timestamp` | Unix 秒级时间戳 |
| `X-Yichen-Signature` | `v1=<hex(HMAC-SHA256(secret, timestamp + "." + body))>` |

接收方应校验签名与时间戳窗口，并对非 2xx 响应返回失败以触发指数退避重试。

### 可观测性

```bash
curl -s localhost:8080/actuator/health      # 健康检查（含数据库组件）
curl -s localhost:8080/actuator/prometheus  # Prometheus 指标
```

- 支付：`yichen_payments_total{result="created|succeeded|failed"}`
- 退款：`yichen_refunds_total{result="succeeded|failed"}`
- 渠道异常：`yichen_channel_errors_total{provider,retryable}`
- Outbox 积压：`yichen_outbox_events{status}`、`yichen_outbox_oldest_pending_seconds`

以 `--spring.profiles.active=json-logs` 启动时输出 JSON 结构化日志。

### 退款卡单补偿

退款先落库为 `PROCESSING`，再在事务外调用渠道，最后写结果、账本与 Outbox。
进程在两步之间崩溃时，后台任务会扫描超时的 `PROCESSING` 退款单并以同一退款单号重放：

```bash
export YICHEN_REFUND_PROCESSING_TIMEOUT_SECONDS=60   # 超过该秒数视为卡单
export YICHEN_REFUND_RECOVERY_INTERVAL_MS=60000      # 补偿扫描间隔
```

渠道必须按退款单号幂等：Stripe 适配器发送 `Idempotency-Key`，假渠道按退款单号缓存结果，
因此重复补偿不会重复退款。

## 设计约定

1. 金额一律以最小货币单位（分）的整数表示，禁止浮点
2. 状态只能按状态机白名单迁移，非法迁移直接抛异常
3. 所有写操作必须带幂等键，数据库唯一索引兜底
4. 所有金额变动必须落复式记账凭证

详见 [领域模型](docs/domain-model.md) 与 [状态机](docs/state-machine.md)。

## License

Apache-2.0
