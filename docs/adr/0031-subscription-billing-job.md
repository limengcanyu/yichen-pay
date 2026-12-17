# 0031 订阅计费任务：等长账期推进与可重跑出账

## 状态

已采纳（M30-2）

## 背景

M30-1 交付了订阅与账单的落库与生命周期 API，但账期推进 `advancePeriod`、自动出账与到期取消
仍只能手工调用。ADR [0030](0030-subscription-billing-scope.md) 把 M30-2 的范围定为
「到期账期推进、自动出账、到期取消生效，任务可重跑不重复出账，开关默认关闭」。

需要先解决两个问题：

- **下一账期边界由谁定**：`advancePeriod` 只接收边界，没有日历策略；引入自然月/年加法会把
  月末、时区、闰年规则带进来，这不是本阶段要解决的问题
- **任务如何做到可重跑**：调度可能重叠、进程可能中途失败，重复执行不能重复出账，
  也不能把已经推进的订阅再推进一次

## 决策

### 1. 等长账期推进，不引入日历策略

下一账期取 `nextStart = 当前账期结束`，`nextEnd = nextStart + 当前账期长度`。
账期长度来自订阅自身已存的边界，任务只做等长平移：

- 30 天账期永远是 30 天，不因月份长度变化
- 不读时区、不做月末对齐，规则可在测试里用固定 `Instant` 精确断言
- 需要「按自然月计费」的客户，由调用方在创建订阅时按日历算好边界，后续任务继续等长平移；
  真正的日历策略另立 ADR

### 2. 自动出账直接 `OPEN`，到期时间为账期结束 + 7 天

任务在推进账期后立即按新账期出账，与手动出账保持同一口径：

- 账单 `DRAFT → OPEN` 一步完成，`issuedAt` 取任务执行时间
- `dueAt = 账期结束 + 7 天`，与 `POST /api/subscriptions/{id}/invoices` 的默认值一致
- 出账不创建支付单，收款仍属 M30-3

### 3. 幂等靠「账期唯一 + 先推进后出账」

- 账期推进把 `current_period_end` 推到未来，任务按 `current_period_end <= asOf` 扫描，
  推进成功的订阅下一轮不会被再次选中
- 出账沿用 `(subscription_id, period_start)` 唯一索引：并发或重跑命中重复键时回查既有账单，
  不抛错、不重复出账
- 并发推进撞乐观锁时跳过并计入 `skipped`，交给下一轮，不做重试风暴

### 4. 到期取消在推进时生效

`cancelAtPeriodEnd=true` 的 `ACTIVE` 订阅，任务在账期结束时调用 `advancePeriod`，
聚合内部直接转 `CANCELED`，不再推进账期、不再出账。这与 M2 定下的语义一致：
取消是「登记」，生效点是账期边界。

### 5. 任务只处理 `ACTIVE`，试用与逾期不自动推进

- `TRIALING`：`trialEnd` 只是时间标记，转 `ACTIVE` 需要真实收款结果，任务不猜
- `PAST_DUE`：恢复依赖 M30-3 的重试扣款，任务不自动降级或取消

### 6. 开关默认关闭，单实例按 cron 触发

- `yichen.billing.scheduler-enabled=false` 缺省；开启后按 `yichen.billing.cron`（默认 02:30，
  时区 `yichen.billing.zone` 默认 Asia/Shanghai）触发
- 单次运行最多处理 `batch-size × max-batches` 条，避免一次扫全表
- 多实例部署未做分布式锁：靠上面的幂等约束收敛，不保证同一时刻只有一个实例在跑。
  需要严格单实例时由部署侧保证（K8s CronJob、单副本或外部锁）
- 指标：`yichen.billing.advanced`、`yichen.billing.invoices.issued`、
  `yichen.billing.canceled`、`yichen.billing.skipped`、`yichen.billing.failures`，
  便于在 Grafana 上确认任务是否真的在跑

## 后果

- 订阅可以自动续期与出账，但账单仍是「待支付」，真正扣款等 M30-3
- 账期长度固定，不支持按自然月自动对齐；需要时由调用方在创建时给定边界
- 任务没有分布式锁，可重跑但同一时刻多实例会互相跳过（乐观锁），不产生重复账单
- 扫描依赖 `(status, current_period_end)` 索引；订阅量很大时需要改为游标分页，
  当前实现按时间排序 + 批量上限已够中小规模
