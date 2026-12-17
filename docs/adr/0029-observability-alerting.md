# 0029 可观测性闭环：指标补齐、Prometheus 抓取与告警规则

## 状态

已采纳（M29）

## 背景

M4 已经把业务指标埋进 `/actuator/prometheus`，但仓库里只有「暴露」，没有「采集」与「值守」：

- 没有 Prometheus 抓取配置，也没有任何告警规则，指标只能人工打开端点查看
- 三类最接近「钱算错」的信号缺指标：退款卡在 `PROCESSING`、对账 `OPEN` 工单积压、
  Outbox 积压只有 Webhook 场景有阈值判断（`WebhookBacklogMonitor`），退款与对账完全没有
- `docker-compose.yml` 只有 `postgres` 与 `app`，拉起后看不到运行状态，演示与排障都要手动 `curl`
- `WebhookBacklogMonitor` 达到阈值只写 WARN 日志；人不在，日志不会被任何人看到

已有指标（M4 起）：`yichen_payments_total`、`yichen_refunds_total`、`yichen_channel_errors_total`、
`yichen_outbox_events{status}`、`yichen_outbox_oldest_pending_seconds`、
`yichen_webhook_backlog_alerting`、`yichen_webhook_backlog_alerts_total`、`yichen_webhook_enabled`、
`yichen_rate_limit_rejected_total`、`yichen_merchant_rate_limit_rejected_total`、`yichen_audit_purged_total`。

## 决策

### 1. 补齐四个积压指标

新增 `app/metrics/BacklogMetrics`，与 `PayMetrics` 并列，避免 `PayMetrics` 继续膨胀并依赖更多仓储：

| 指标 | 类型 | 含义 | 数据来源 |
|---|---|---|---|
| `yichen.refund.processing` | Gauge | `PROCESSING` 状态退款单数量 | `JdbcRefundOrderRepository` 新增 `countByStatus` |
| `yichen.refund.processing.oldest.seconds` | Gauge | 最老 `PROCESSING` 退款单已等待秒数 | 新增 `oldestProcessingCreatedAt` |
| `yichen.reconciliation.tickets{status}` | Gauge | 差错工单数量，`status=OPEN/RESOLVED` | `JdbcReconciliationRepository` 新增 `countTicketsByStatus` |
| `yichen.reconciliation.tickets.oldest.open.seconds` | Gauge | 最老 `OPEN` 工单已存在秒数 | 新增 `oldestOpenTicketCreatedAt` |

Gauge 沿用现有 `PayMetrics` 的做法：在 scrape 时回调查库，查询失败记录 debug 日志并返回 0，
不让指标采集影响主流程。抓取间隔 15 秒，四个查询都是单表带索引的聚合，代价可忽略。

### 2. 抓取与展示放进 compose 的 `observability` profile

- 新增 `deploy/observability/prometheus.yml`：15 秒抓取 `app:8080/actuator/prometheus`
- Prometheus 抓取配置不支持自定义请求头，`X-Actuator-Key` 无法直接发送；`ActuatorSecurityFilter`
  增加 HTTP Basic 兼容：密码即 `YICHEN_ACTUATOR_API_KEY`，用户名忽略，仍用常量时间比较。
  抓取侧通过 `basic_auth` 携带同一个密钥（为空时后端本就放开，不影响本地）
- 新增 `deploy/observability/alerts.yml`：告警规则，见下节
- 新增 `deploy/observability/grafana/`：provisioning 数据源 + 仪表盘 JSON，Grafana 启动即就绪，
  不依赖手工点选
- `docker-compose.yml` 增加 `prometheus`、`grafana` 两个服务并挂到 `observability` profile，
  默认 `docker compose up -d` 不启动，只有 `--profile observability` 才起
- 端口只绑 `127.0.0.1`：Prometheus `9090`、Grafana `3000`；Grafana 匿名只读 Viewer，
  管理员密码走 `GRAFANA_ADMIN_PASSWORD`，不写入镜像与仓库

### 3. 告警规则

全部为 Prometheus 规则文件，不引入 Alertmanager：本地没有通知渠道，规则的价值在于可被生产
Alertmanager 直接接管；本地通过 Prometheus `/alerts` 与 Grafana 面板观察状态。

| 告警 | 表达式 | 持续 | 级别 |
|---|---|---|---|
| `YichenAppDown` | `up{job="yichen-pay"} == 0` | 2m | critical |
| `YichenOutboxPendingStuck` | `max_over_time(yichen_outbox_oldest_pending_seconds[5m]) > 900` | 5m | warning |
| `YichenOutboxDeadBacklog` | `yichen_outbox_events{status="DEAD"} > 50` | 10m | warning |
| `YichenWebhookBacklogAlerting` | `yichen_webhook_backlog_alerting > 0` | 5m | warning |
| `YichenRefundProcessingStuck` | `yichen_refund_processing_oldest_seconds > 300` | 10m | critical |
| `YichenReconciliationTicketsOpen` | `yichen_reconciliation_tickets_oldest_open_seconds > 86400` | 10m | warning |
| `YichenChannelErrors` | `increase(yichen_channel_errors_total[10m]) > 10` | 0m | warning |
| `YichenRateLimitRejected` | `increase(yichen_rate_limit_rejected_total[5m]) > 50` | 0m | warning |
| `YichenMerchantQuotaRejected` | `increase(yichen_merchant_rate_limit_rejected_total[5m]) > 50` | 0m | warning |

阈值取默认配置的量级：退款超时默认 60 秒，告警线放到 5 倍；Outbox 900 秒对齐
`yichen.webhook.alert-pending-seconds` 默认值。阈值是起点，不是契约，按业务量在规则文件里调。

### 4. 仪表盘只做一张总览

`yichen-pay-overview.json` 分五行：支付与退款速率/失败率、渠道错误、Outbox 状态与最老等待、
退款卡单与对账工单、限流拒绝。不按商户、渠道拆细，也不做趋势预测，避免面板比系统本身复杂。

### 5. 明确不做

- 不引入 Alertmanager、Loki、Tempo：通知渠道与日志/链路后端属于部署环境，仓库只提供规则与面板
- 不做自动处置（自动重发 Webhook、自动重跑对账）：M29 只负责「让人知道」
- 不改抓取为 Pushgateway：应用是长驻服务，拉取模型足够

## 后果

- `docker compose --profile observability up -d` 后，`127.0.0.1:9090` 可查规则与告警状态，
  `127.0.0.1:3000` 可直接看总览面板
- 每次抓取会多四次单表聚合查询；单实例、15 秒间隔下可忽略，多实例各自抓取、按 `instance` 区分
- 告警阈值是静态默认值，业务量变化后需要人工调整；规则文件可被生产环境覆盖挂载
- 指标采集依赖数据库可用；数据库故障时 Gauge 返回 0，此时应以 `YichenAppDown` 与
  `/actuator/health` 为准，不能把 0 当成「没有积压」
- `docs/operations.md` 成为指标与告警的唯一说明，新增指标必须同步该文档
