# ADR 0003：退款两阶段事务与 Outbox 卡单回收

- 状态：已采纳
- 日期：2026-12-04

## 背景

M3 的退款在单个数据库事务内完成「校验 → 支付单置 `REFUNDING` → 调用渠道 → 记账 → 写 Outbox」。
渠道调用是外部 HTTP，耗时不可控，导致：

1. `payment_order` 行锁在渠道返回前一直持有，高并发退款会互相阻塞。
2. 事务长时间占用连接与锁，渠道超时会放大数据库压力。
3. 进程在「渠道已受理」与「本地提交」之间崩溃时，退款单没有可恢复的中间状态。

同时，M3 的 Outbox 投递器先 `PENDING → SENDING` 抢占再发送。进程在发送途中崩溃时，
事件会永久停留在 `SENDING`，没有自动回收机制（M3 已知限制）。

## 决策

### 1. 退款拆成两个短事务 + 事务外渠道调用

退款单状态机不变（`CREATED → PROCESSING → SUCCEEDED / FAILED`），通过两次提交完成：

**阶段一（事务）**

1. 校验支付单状态与可退余额。
2. `PaymentOrder.startRefund` 置 `REFUNDING`，带 `version` 乐观锁更新。
3. 创建退款单并置 `PROCESSING`，与阶段一同一事务提交。

提交后行锁立即释放，事务不再包裹渠道调用。并发退款由乐观锁决出唯一赢家，
失败方在阶段一即抛 `OptimisticLockConflictException`，不会调用渠道。

**阶段外：调用渠道**

按支付单记录的 `provider` 精确回到原渠道发起退款。

**阶段二（事务）**

1. 重新读取退款单；若已不是 `PROCESSING`（被并发或补偿任务处理），直接返回，保证幂等。
2. 渠道成功：退款单置 `SUCCEEDED`、支付单 `applyRefund`、写记账凭证、写 Outbox。
3. 渠道失败：退款单置 `FAILED`、支付单 `cancelRefund`、写 `refund.failed` 事件。

账本凭证号由退款单号推导，`ON CONFLICT DO NOTHING`；Outbox 唯一键兜底。阶段二整体在一个
事务内，失败则全部回滚，退款单保持 `PROCESSING`，等待补偿。

### 2. 退款补偿任务

- 新增 `yichen.refund.processing-timeout-seconds`（默认 60）与 `recovery-batch-size`（默认 20）。
- 后台任务定期扫描 `status = 'PROCESSING' AND updated_at < now - timeout` 的退款单。
- 对每条卡单，用**同一退款单号**再次调用渠道退款，然后走阶段二完成收敛。
- 渠道必须支持按退款单号幂等：
  - Stripe 适配器在 `POST /v1/refunds` 上增加 `Idempotency-Key: <refundNo>`。
  - 假渠道按 `refundNo` 缓存结果，重复调用不再产生新流水。
- 只有「渠道明确拒绝」（不可重试异常或非成功状态）才在补偿中置 `FAILED`；
  可重试异常保留 `PROCESSING`，留待下次补偿。

因此「渠道成功但本地提交失败」会在下一次补偿中重新拿到幂等结果并完成记账；
「渠道从未受理」会被补偿真正发起。两条路径都不会重复退款。

### 3. Outbox 的 SENDING 回收

- Flyway `V5` 为 `outbox_event` 增加 `claimed_at`，`claim` 时写入抢占时间。
- 投递器每轮开始前，把 `claimed_at` 早于 `sending-timeout-seconds`（默认 300）的 `SENDING`
  事件回收为 `PENDING`，`next_attempt_at = now`，并清空 `claimed_at`。
- 回收失败原因写入 `last_error`，便于排查。
- `markSent` / `markRetry` / `markDead` 均清空 `claimed_at`。

### 4. Outbox 指标查询

M4-0 先提供仓储层查询能力，M4-1 再通过 Micrometer 暴露：

- `countByStatus(status)`：各状态事件数。
- `oldestPendingAge(now)`：最老 `PENDING` 事件的等待秒数。

## 后果

正面：

- 退款事务不再包裹外部调用，行锁持有时间与数据库连接占用显著下降。
- 卡在 `PROCESSING` 的退款可在进程重启后自动收敛，不依赖人工。
- 卡在 `SENDING` 的 Outbox 事件可自动回收，避免永久停摆。
- 幂等由「退款单号 + 渠道幂等键 + 数据库唯一键」三层兜底。

负面与限制：

- 退款从「一次调用内完成」变为「先受理、后可异步收敛」，极端情况下调用方拿到的退款单号
  可能短暂处于 `PROCESSING`。
- 补偿任务依赖渠道按退款单号幂等；接入不支持幂等退款的新渠道时，必须在适配器中自行实现去重。
- 支付单从 `REFUNDING` 回滚时仍统一回到 `SUCCEEDED`，部分退款失败后的历史状态回填问题
  维持 M3 行为，不在本次范围内调整状态机。
