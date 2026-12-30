# 快速开始

## 环境要求

- JDK 21
- Maven 3.9+（可选；仓库自带 `./mvnw`，固定 3.10.3）
- Docker（本地 PostgreSQL 或一键部署）

> 本机默认 JDK 若为其他版本，编译与测试前执行
> `export JAVA_HOME=$(/usr/libexec/java_home -v 21)`。

控制台由 Maven 自动构建（`frontend-maven-plugin` 会下载 Node，无需预装）；只跑后端测试时
可加 `-Dskip.console=true`。纯前端开发在 `yichen-pay-console/` 下执行 `npm ci && npm run dev`，
访问 `http://localhost:5173`，`/api` 会代理到 8080。

## 本地运行

```bash
docker compose up -d                 # 启动 PostgreSQL
./mvnw -DskipTests install
export YICHEN_DEV_ENDPOINTS_ENABLED=true   # 演示接口 /api/dev/... 默认关闭
./mvnw -pl yichen-pay-app spring-boot:run
```

服务默认监听 `8080`，健康检查：

```bash
curl -s localhost:8080/actuator/health
```

## Docker 一键部署

```bash
docker compose up --build -d
curl -s localhost:8080/actuator/health   # 等到 status 为 UP
```

Compose 会等待 PostgreSQL 健康后启动应用，容器以非 root 用户运行。
该配置面向本地演示（`fake` 渠道、开启调试端点）；生产部署请关闭调试端点并置于带鉴权的网关之后，
详见[安全审计](security-audit.md)。

## 演示请求（fake 渠道）

`<orderNo>` 是第 1 步响应里的支付单号（`orderNo` 字段），照抄时替换掉尖括号本身。

```bash
# 1. 创建支付
curl -s -X POST localhost:8080/api/payments \
  -H 'Content-Type: application/json' \
  -d '{"merchantOrderNo":"M-1001","amountMinor":9900,"currency":"CNY","subject":"Pro 订阅","idempotencyKey":"idem-1001"}'

# 2. 查询支付单
curl -s localhost:8080/api/payments/<orderNo>

# 3. 模拟渠道回调成功
curl -s -X POST localhost:8080/api/dev/payments/<orderNo>/pay

# 4. 全额退款
curl -s -X POST localhost:8080/api/payments/<orderNo>/refunds \
  -H 'Content-Type: application/json' \
  -d '{"amountMinor":9900,"currency":"CNY","idempotencyKey":"refund-1","reason":"取消"}'
```

若配置了 `YICHEN_API_KEY`，支付、退款、对账与调试请求需额外携带
`-H "X-API-Key: $YICHEN_API_KEY"`；渠道通知与健康检查不需要该请求头。

## 常用配置

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `YICHEN_GATEWAY` | `fake` | 默认路由渠道 |
| `YICHEN_GATEWAYS` | 同 `YICHEN_GATEWAY` | 启用的渠道集合，逗号分隔 |
| `YICHEN_DEV_ENDPOINTS_ENABLED` | `false` | 是否开放 `/api/dev` 演示端点 |
| `YICHEN_API_KEY` | 空 | 非空时业务接口要求请求头 `X-API-Key`，生产必须配置 |
| `YICHEN_ACTUATOR_API_KEY` | 空 | 非空时非健康检查端点要求 `X-Actuator-Key`，生产必须配置 |
| `YICHEN_MAX_REQUEST_BODY_BYTES` | `1048576` | 请求体上限，覆盖 chunked 请求；`<=0` 关闭 |
| `YICHEN_RATE_LIMIT_ENABLED` | `false` | 是否开启单实例、按来源 IP 的业务接口限流 |
| `YICHEN_RATE_LIMIT_REQUESTS_PER_MINUTE` | `120` | 每来源 IP 的分钟额度与令牌桶容量 |
| `YICHEN_RATE_LIMIT_MAX_CLIENTS` | `10000` | 限流客户端表最大容量 |
| `YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE` | `0` | 每商户分钟配额，仅约束商户密钥；`<=0` 关闭 |
| `YICHEN_WEBHOOK_ENABLED` | `false` | 是否投递出站 Webhook |
| `STRIPE_SECRET_KEY` | 空 | Stripe 测试密钥 |
| `STRIPE_WEBHOOK_SECRET` | 空 | Stripe 回调验签密钥 |

完整配置说明与更多示例见仓库根目录的 README。

## 测试

```bash
./mvnw test                  # 全量测试（含 Testcontainers 集成测试）
./mvnw -pl yichen-pay-core test
```
