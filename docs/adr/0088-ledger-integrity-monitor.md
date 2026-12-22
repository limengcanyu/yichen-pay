# ADR 0088：账本一致性巡检定时化与告警（M61-1）

- 状态：已采纳
- 日期：2026-12-22
- 相关：ADR 0063（逐笔一致性巡检）、ADR 0064（巡检控制台页面）、ADR 0022（Webhook 积压告警）、ADR 0029（可观测性与告警）

## 背景

M49 交付了逐笔账本巡检（`GET /api/console/billing/ledger-integrity`）与控制台页面，但它是**被动**的：
只有人打开页面、或者有人手动调接口，巡检才跑。ADR 0063 把自己的定位写成「本项目最该第一时间发现的
故障类型」，而当前的实现恰恰做不到「第一时间」——差异可以在库里静默存在到下一次有人想看为止。

账本差异不会自愈：凭证被误删、金额被改错，`payment_order` 仍然是 `SUCCEEDED`，对账也发现不了
（对账比的是渠道流水与业务单，不碰账本）。这类问题越晚发现，追溯与修复成本越高。

所以需要把它变成后台定时任务，并把结果变成 Prometheus 能抓的指标——告警规则交给部署侧
（ADR 0029 的 `deploy/observability/`），应用只负责产出事实。

## 决策

### 1. 复用 M49 的扫描实现，不复制 SQL

`LedgerIntegrityMonitor` 直接调用 `ConsoleQueryRepository.ledgerIntegrity(null, limit)`。

这条依赖方向是刻意接受的取舍：后台任务依赖了 `app.console` 包的查询仓储，分层上不算干净。但 M49 的
巡检 SQL（凭证号前缀 `LEFT JOIN`、三个支付状态、三类差异判定顺序）踩过坑才写对（ADR 0063 记录了
「只查 `SUCCEEDED` 导致 `checkedPayments=0`」的原始 bug），复制一份必然漂移。**巡检只有一个实现点**，
比分层洁癖重要。

ArchitectureTest 的 `application_services_should_not_depend_on_controllers` 只约束
`app.reconciliation` / `app.infrastructure` / `app.gateway` 三个包，`app.ledger` 不在其中，
规则无需改动；但这条豁免不是通行证，后续不要再往 `app.ledger` 里塞 console 依赖。

### 2. 指标：快照用 Gauge，累计用 Counter

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen.ledger.integrity.findings` | Gauge | 最近一次巡检的差异总数 |
| `yichen.ledger.integrity.scanned` | Gauge | 最近一次巡检扫描的单据数（支付 + 退款） |
| `yichen.ledger.integrity.alerting` | Gauge | 是否处于告警（1/0） |
| `yichen.ledger.integrity.runs` | Counter | 巡检执行次数（含无差异） |
| `yichen.ledger.integrity.findings.detected` | Counter | 累计发现的差异数，按 `issue` 打 tag |
| `yichen.ledger.integrity.alerts` | Counter | 进入告警的次数 |

`scanned` 必须单独暴露：`findings=0` 有两种含义——「账本干净」和「巡检压根没扫到东西」，只看差异数
分不清（ADR 0063 的 `checkedPayments` 就是这个道理）。`scanned=0` 而 `findings=0` 是可疑状态，
告警规则应当把它当异常而不是健康。

`detected` 按 `issue` 打 tag 而不是只给总数：`MISSING_ENTRY` 的处置是「补账」，`AMOUNT_MISMATCH`
的处置是「查谁改了数」，两者运维动作完全不同，混在一个数字里没有指导意义。

### 3. 状态切换才记日志与计数

与 `WebhookBacklogMonitor`（ADR 0022）同一模式：从「正常」进入「告警」时写 WARN 并 `alerts++`，
从「告警」恢复「正常」时写 INFO；持续告警期间不重复刷屏。

告警条件是 `totalFindings >= alert-threshold`（默认 1，即「有任何差异就告警」）。阈值可配不是为了让
人放宽标准，而是给「已确认的历史遗留差异」一个降噪口子；放宽阈值必须同时记录在哪里、为什么。

### 4. 默认关闭，cron 04:40

`yichen.ledger.integrity.enabled` 默认 `false`，与 `yichen.billing.scheduler-enabled`、
`yichen.reconciliation.scheduler-enabled` 一致：本地开发与测试不该有后台任务在跑。

cron 默认 `0 40 4 * * ?`（每天 04:40，Asia/Shanghai）。已占用的时段：对账 01:30、审计清理 03:30、
逾期扫描 03:00、逾期收口 04:30——04:40 是这些批处理之后、白天流量之前唯一的空档，且账本巡检是纯读，
放在最后不会与写任务抢锁。

### 5. 只发现，不处置

巡检**不自动补账、不建工单、不写审计、不改任何单据状态**。理由与 ADR 0063 一致：自动补账意味着在
「凭证缺失」的判定上做资金动作，一旦判定规则本身有误（比如凭证号规则刚改过），自动补账会把错误放大
成全量重复记账。处置路径仍是人看页面（M49-2）后手工决定，本 ADR 只把「有没有问题」变成可监控信号。

### 6. 只扫最近 N 条，不是全库

`scan-limit` 默认 200、上限 1000，与接口一致。后台任务不做全表扫描：`journal_line` 会随业务线性增长，
全库巡检会变成小时级任务并与 OLTP 抢 IO。账龄更老的差异属于「历史数据核查」，应当离线跑一次性脚本，
而不是塞进每日定时任务。

## 不做

- 不做全库巡检与增量游标（需要单独的巡检水位表，M61 阶段不值得）
- 不自动补账、不自动开差异工单（见决策 5）
- 不按商户切片巡检（监控面是全平台；商户视角由控制台页面提供）
- 不内置外部通知（邮件/IM）——项目没有通知渠道，告警靠 Prometheus 抓指标 + 部署侧规则（ADR 0029）

## 后果

- 账本差异从「要人主动看」变成「每天自动扫 + 指标可抓 + 状态切换有日志」
- `yichen.ledger.integrity.scanned` 与 `findings` 必须一起看；单独看差异数会误判健康
- `deploy/observability/` 的告警规则需要补一条（`findings > 0` 持续 2 个采集周期，或 `scanned == 0`）
- 已知限制：Gauge 存于单实例内存，多实例部署时每个实例各算一次（纯读、幂等，重复无害，但指标值会因
  抓取目标不同而不同）；`scan-limit` 之外的历史差异不在告警范围内
