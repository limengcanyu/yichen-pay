# 0208 定时任务的每轮失败必须被计数，而不是只留一行日志

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M160

## 背景

仓库里有 14 个定时任务方法（9 个类，见 `check_schedule_zone.py` 的同一套解析）。每个方法都写成：

```java
try {
    runOnce();
} catch (RuntimeException ex) {
    log.warn("……调度异常", ex);
}
```

这个形态是对的——定时任务崩一次不应该带倒其它任务、也不应该让进程退出。ADR 0163 据此把
「异常只记日志」写进了运维文档。**但它只解决了「不扩散」，没有解决「被看见」**：

- 日志走 `ConsoleAppender`（`logback-spring.xml` 只有 console 与 `json-logs` 两种 appender），
  容器里等于 stdout，由宿主机日志轮转决定留存。一个任务若从两周前开始每轮都失败，日志早就
  滚掉了，`docker logs` 里什么都没有。
- `deploy/observability/alerts.yml` 的 15 条告警里，**没有一条盯「定时任务失败」**。`up` 只反映
  HTTP 抓取成功——进程活着、端口通、健康检查 UP，任务全挂也没人知道。
- 三个指标类（`PayMetrics` / `BacklogMetrics` / `LockMetrics`）里没有任何「任务整体失败」的计数。
  `PayMetrics.paymentsFailed` / `refundsFailed` 记的是**业务结果**（渠道拒付），不是「这轮任务没跑成」。

于是形成一个静默的失败模式：**进程健康、抓取正常、面板一片绿，而账本巡检、日终对账、扣款收口
已经连续失败两周。**

后果按任务分并不均匀，其中四个是「钱/账」：

| 任务 | 失败没人知道的后果 |
|---|---|
| `ledger-integrity` | 全账试算平衡没跑。账本可能已经不平，`yichen_ledger_integrity_alerting` 停在上一轮的值（0），面板看着是干净的 |
| `reconciliation` | 前一业务日根本没对账。`MATCHED`/`LOCAL_ONLY` 差异一个都不产生，差异工单数为 0——「没有差异」与「没跑」在面板上长得一模一样 |
| `billing-charge` / `charge-resolve` | 到期账单不扣、扣款结果未知的单不收口。账单停在 `OPEN`，订阅停在 `PAYING`，没有任何指标在涨 |
| `refund-recovery` | `PROCESSING` 退款卡单不再重放。`yichen_refund_processing` 这条 Gauge 会一直高，但没人知道「高是因为任务挂了」 |
| `past-due-closure` / `trial-expiry` | 逾期宽限期满了不取消、试用到期不处理，订阅状态不推进 |
| `webhook-backlog` | **这是「告警的检查器」自己失败**：既没日志也没告警，积压与死信都不会被叫醒，双层静默 |
| `webhook-delivery` | 商户收不到回调（事件在 `PENDING` 里堆积，`yichen_outbox_oldest_pending_seconds` 会涨，但要有人盯面板） |
| `payment-recover` | 悬置支付单不重放/不回查，`payment_order` 停在 `PAYING` |
| `outbox-cleanup` / `audit-retention` | 表持续增长，最终由磁盘报警兜底（这一层后果最轻，但同样没人知道任务死了） |

## 现状盘点

实测（2026-12-29）：

| 事实 | 数据 |
|---|---|
| `@Scheduled` 方法 | 14 个（10 个 `cron` + 4 个 `fixedDelayString`），分布在 9 个类 |
| 带 `catch` 的调度入口 | 14 个，**全部只有 `log.warn`，0 个计数** |
| 指标类 | 3 个，无任务级失败计数 |
| `alerts.yml` | 15 条 `alert` + 2 条 `record`，0 条引用「任务失败」类指标 |

`LedgerIntegrityMonitor` 的 catch 上还留着一行注释：「巡检失败（数据库不可用等）不能影响其他调度
任务，只记日志等下一轮」。这句话解释了**为什么吞异常**，恰好也暴露了**吞完之后没有任何出口**。

## 决策

新增 `ScheduledJobMetrics`（`yichen-pay-app/.../app/metrics/ScheduledJobMetrics.java`），提供一个
带 `task` 标签的 `Counter`：

```
yichen.scheduled.failures{task="<任务名>"}   定时任务每轮抛异常的次数
```

- tag 名用 `task` 而不用 `job`：`job` 在 Prometheus 里是**抓取配置**的标签，`check_metric_labels.py`
  把 `job`/`instance` 放在 `SCRAPE_LABELS` 白名单里（不归本仓代码管）。用 `job` 做业务标签会让守卫
  直接跳过校验——正是 ADR 0154 要防的「标签名没人管」。`task` 走真校验：`{task="…"}` 的 `task`
  必须真实注册在该指标的 `tag` 集合里。
- `Counter` 内部按任务名缓存（`ConcurrentHashMap`）：Micrometer 的 `register` 幂等但每次都会过一遍
  registry，热路径（每 2 秒的 Outbox 投递）不该反复建。
- 只在 `catch` 里计数，**不改异常处理语义**：仍然吞掉、仍然只 `log.warn`、仍然不影响其它任务。
  本期补的是「可见性」，不是「重试」或「传播」。

14 处 `catch` 各加一行 `scheduledJobMetrics.failed("<任务名>")`，任务名逐条手写、两两不同：

| 类 | 方法 | `task` |
|---|---|---|
| `PaymentRecoverScheduler` | `scheduledRun` | `payment-recover` |
| `ReconciliationScheduler` | `scheduledRun` | `reconciliation` |
| `LedgerIntegrityMonitor` | `scheduledCheck` | `ledger-integrity` |
| `AuditLogRetentionJob` | `scheduledPurge` | `audit-retention` |
| `RefundRecoveryScheduler` | `recover` | `refund-recovery` |
| `OutboxCleanupScheduler` | `scheduledCleanup` | `outbox-cleanup` |
| `WebhookScheduler` | `poll` | `webhook-delivery` |
| `WebhookBacklogMonitor` | `scheduledCheck` | `webhook-backlog` |
| `SubscriptionBillingScheduler` | `scheduledRun` | `billing-advance` |
| `SubscriptionBillingScheduler` | `scheduledChargeRun` | `billing-charge` |
| `SubscriptionBillingScheduler` | `scheduledChargeResolveRun` | `charge-resolve` |
| `SubscriptionBillingScheduler` | `scheduledPastDueClosureRun` | `past-due-closure` |
| `SubscriptionBillingScheduler` | `scheduledTrialExpiryRun` | `trial-expiry` |
| `SubscriptionBillingScheduler` | `scheduledOverdueRun` | `invoice-overdue` |

配套三处可见性：

1. **告警** `YichenScheduledJobFailures`：`increase(yichen_scheduled_failures_total[1h]) > 0`，
   `for: 1m`（过滤抓取毛刺，与 `YichenAuditWriteFailures` 同口径）。
2. **面板** 第 10 项「定时任务失败（1 小时增量）」：`sum by (task) (increase(...[1h]))`，
   `task` 无 selector，避免与 `check_observability_wiring` 的 `job` 溯源规则纠缠。
3. **语义测试** `alerts_test.yml` 一条：未失败为空、失败后 1 分钟触发、文案逐字相等。

守卫是**第 51 个脚本** `scripts/check_scheduled_failures.py`，五段：

| 段 | 判据 | 红时说明什么 |
|---|---|---|
| R1 逐方法 | 每个 `@Scheduled` 方法的**方法体**里必须有一次 `scheduledJobMetrics.failed(` | 新增任务忘了计数；或把计数写到了方法外（`runOnce` 里），失败仍然看不到 |
| R2 名字唯一 | 全仓 `failed("X")` 的 `X` 两两不同，且总数等于 `@Scheduled` 方法数 | 两个任务共用一个名字：面板与告警上无法区分是谁挂了 |
| R3 注册点 | `yichen.scheduled.failures` 必须出现在 `Counter.builder("…")` 里 | 指标名被改名/删除，告警与面板的引用变成空集（ADR 0141 的同一类） |
| R4 告警接线 | `alerts.yml` 必须有一处 `expr` 引用 `yichen_scheduled_failures_total`，且 `alerts_test.yml` 有同名 `alertname` 断言 | 有指标没告警：面板看得到，但没人被叫醒 |
| R5 自证 | 解析到的 `@Scheduled` 方法数 ≥ 12、任务名数 ≥ 12、涉及文件数 ≥ 6 | 解析器失灵时的空真（ADR 0165） |

数据来源沿用既有单一来源：`@Scheduled` 的解析与 `check_schedule_zone.py` 同口径（去注释、括号配平），
`alerts.yml` 的规则解析与 `check_alert_coverage.py` 同口径。

## 九段反向验证

| # | 变异 | 期望 |
|---|---|---|
| 1 | 删掉 `ReconciliationScheduler` catch 里的计数 | R1 报「reconciliation 的方法体里没有 failed(」 |
| 2 | 把计数挪进 `private` 辅助方法，调度方法体里只剩 `helper()` 调用 | R1 报「方法体里没有 failed(」——计数不在调度入口就看不见入口失败 |
| 3 | 两个任务都写 `failed("reconciliation")` | R2 报「任务名重复」 |
| 4 | 把指标名改成 `yichen.scheduled.failure` | R3 报「注册点找不到」 |
| 5 | 从 `alerts.yml` 删掉该规则 | R4 报「没有规则引用」 |
| 6 | 从 `alerts_test.yml` 删掉断言 | R4 报「没有语义测试」 |
| 7 | 新增一个 `@Scheduled` 方法不写计数 | R1 报「方法数 15、计数 14」 |
| 8 | 把 `MIN_METHODS` 抬到 99 | R5 下限守卫红（退出码 2） |
| 9 | 注释掉全部 `@Scheduled` | R5 报「解析到 0 个方法」（不许静默通过） |

## 关键取舍

- **不改调度基础设施**：另一条路是用 `SchedulingConfigurer` 给 `ThreadPoolTaskScheduler` 装自定义
  `ErrorHandler`，一处覆盖全部任务、还能顺势删掉 14 个 `catch`。否决的理由是：`ErrorHandler.handleError
  (Throwable)` 只拿到异常、拿不到任务名，任务名只能从栈里找 `ScheduledMethodRunnable` 的上一帧——
  这是对框架内部实现的隐式依赖，比 14 行显式代码更脆；而且删 `catch` 会改变「异常不扩散」的既有语义。
  显式写 14 行，换来的是「哪个任务挂了」直接可读、且能被静态脚本逐方法核对。
- **只计失败，不计成功**：成功次数可由「任务本身的产出」（`yichen.billing.advanced`、
  `yichen.ledger.integrity.runs`、`yichen.audit.purged`）间接看出，再加一个
  `yichen.scheduled.runs` 会与它们重复；而「任务没跑」与「任务跑了但什么都没做」本来就该分开看。
- **1 小时窗口**：最频繁的任务是每 2 秒一次（Outbox 投递），最稀的是每天一次（对账、审计清理）。
  1 小时窗口对两者都够用：日任务失败后一小时内必然被叫醒；高频任务的偶发失败也会在窗口内累积。
- **`task` 用 kebab 名而不是类名**：类名会被重构（`RefundRecoveryScheduler` → `RefundRetryScheduler`），
  kebab 名是面向运维的口径，与 `docs/operations.md` 的清单逐条对应；改名必须同时改脚本登记表，
  这正是想要的效果。
- **不把「连续失败 N 次」做成告警**：`increase(...) > 0` 已经能叫醒人；「连续」需要额外的
  「上次成功时间」状态，本期不做（见已知限制）。

## 已知限制

- 只计「方法体抛出的 `RuntimeException`」。若某任务内部把异常转成了返回值（`Summary` 里带
  `failures` 计数），那部分不进本指标——它们由各自 job 的既有指标（`yichen.billing.failures` 等）覆盖。
- 计数是进程内存的 `Counter`，多实例部署时各实例各自累计，告警按实例求和（`increase` 天然聚合）。
  进程重启后归零，历史失败只留在日志里——这与所有 Micrometer `Counter` 的语义一致。
- 没有「上次成功时间」Gauge，因此**任务挂住不返回**（不抛异常、卡在 IO）不在本期判据内；那种形态要靠
  `yichen_ledger_integrity_runs` 这类业务计数停滞 + 未来的一条 `absent`/`stale` 规则发现。
- 脚本只核对「方法体里有一次计数」，不核对「计数在 `catch` 块里而不是 `try` 末尾」。把它写成
  `try { runOnce(); metrics.failed("x"); }` 仍能通过 R1——这类位置错误由「成功路径上也会涨」
  在告警层暴露（每天成功一次的任务会每天都响），但确实不是构建期能拦的。
- `task` 名与 `docs/operations.md` 的清单是两份手写，由 R2（总数与唯一性）与文档评审对齐，
  没有做双向脚本核对（那需要 yml/表格解析，留给后续）。
