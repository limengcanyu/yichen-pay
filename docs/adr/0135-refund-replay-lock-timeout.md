# ADR 0135：退款卡单重放的等锁上限

## 状态

已采纳（M87）

## 背景

ADR 0134 给控制台的人工入口（补账、红冲）加了 `lock_timeout`，并把回调路径明确排除在外，理由是
「回调由渠道驱动，渠道自己有超时与重试」。这条边界留下了一个没被归类的第三种驱动方：**本地定时器**。

`RefundRecoverScheduler` 每 60 秒跑一轮 `recoverStaleRefunds()`：扫出停在 `PROCESSING` 超过
`processing-timeout-seconds` 的退款单，逐张重放渠道，再走 `doCompleteRefund` 回写结果。回写的第一步是：

```sql
SELECT * FROM refund_order WHERE id = :id FOR UPDATE
```

这把行锁与「退款补账」（`LedgerTargetLock.lock("REFUND", id)`）争的是同一行（ADR 0127）。在此之前
它是无限等的——一张被别人占住的退款单，后果不是「这一张慢一点」，而是**整轮调度挂在那里**：

- 后面排着的其它卡单一起等；
- 下一轮不会开始（`@Scheduled` 单线程，上一轮没返回就没有下一轮）；
- 挂住的线程还握着一个数据库连接，卡单越多、越久，越接近耗尽连接池。

比控制台那次更隐蔽：没有人看着页面转圈，只有调度日志少了几轮。

## 决策

### 1. 把「等待上限」抽成可复用的组件

M86 的 `SET LOCAL` 与 SQLState 判断原本写在 `LedgerTargetLock` 里。现在抽到
`app.lock.StatementLockTimeout`（`apply` / `translate`）与 `app.lock.LockTimeoutException`，
`LedgerTargetLock` 改为委托。

不只是去重：那段 SQLState 判断踩过一次坑（Spring 按 JDBC `errorCode` 匹配，PG 行锁超时的
`errorCode` 是 0，实际抛的是 `UncategorizedSQLException`），第二次照抄很容易又写错。
一个地方写对，两个调用点共用。

包放在 `app.lock` 而不是 `app.infrastructure.persistence`：架构测试禁止 `app.console` / `app.api`
直接依赖持久化层，放这里两个入口都能用。

### 2. 立一条判据，而不是继续列特例

ADR 0134 用的是「人工入口加 / 回调不加」的清单。这次补上判据：

> **等待上限加在「谁在等」这一侧，判据是这次等待有没有上游超时兜底。**
>
> - 人点的（控制台补账、红冲、手动重放）：没有兜底，人只会重复点、越排越多 → 必须加；
> - 本地定时器的（退款卡单重放、巡检任务）：没有兜底，挂住就是整轮不跑 → 必须加；
> - 外部渠道驱动的（支付回调）：渠道自己有超时与重试，本地提前放弃只会让渠道重试更多次 → 不加。

按这条判据，回调不进清单不是因为「它是回调」，而是因为它的上游会替我们放弃。

### 3. 补偿任务跳过被占的单，不中断整批

`recoverStaleRefunds` 循环里新增一支 `catch (LockTimeoutException)`：写一条 WARN
（「退款单被占用，本轮跳过」）、继续下一张、`recovered` 不计数。下一轮自然重试。

原来那支 `catch (RuntimeException)` 已经能让整批不中断，但它会把这件事记成「退款补偿异常」——
排不上队和真出错混在同一句话里，排障时看不出区别。单列一支是为了日志可读，不是为了改变控制流。

### 4. 手动重放把冲突交给调用方

`replayRefund` 不吞 `LockTimeoutException`：`ApiExceptionHandler` 映射 409，页面提示「该单据正被
另一个操作占用」。理由同 ADR 0134：这是人在点，重试该由人决定；服务端静默重试会把「点了一次」
变成一次他看不见的补偿动作。

### 5. 结算出账不加，因为它根本不持行锁

全仓 `FOR UPDATE` 只有四处：凭证行（红冲）、业务单行（补账/红冲）、退款单行（退款回写）、
支付单行（回调）。结算批次的出账、冲红、作废都走乐观锁 `version` 比较更新，撞车时抛冲突立即返回，
不存在无限等的面。**上一轮把「结算出账」列进待办是按名字猜的，核对代码后撤回。**

## 已知限制

1. **渠道调用发生在加锁之前**。超时意味着渠道已经受理、本地没回写，这张单保持 `PROCESSING` 到下一轮。
   这是安全的：渠道按退款单号幂等（`Idempotency-Key`、假渠道按 `refundNo` 去重），重放不会重复退款。
   反过来（先锁再调渠道）会让行锁跨越 HTTP 调用，那是 M4-0 明确废弃的形态。
2. **回调路径仍无限等**。理由见 ADR 0134，判据见本文决策 2；将来若要加，需要先想清「渠道超时
   与我方超时谁先到」，不能照抄 3 秒。
3. **上限只作用于加锁语句**。`refundOrders.update` 的乐观锁冲突不等锁，本来就会立即失败，
   不归这条上限管。
4. **多实例部署时上限只让两个补偿任务错开，不保证只跑一次**。互斥仍由 `PROCESSING` 守卫与渠道幂等
   保证；上限治的是「挂死」，不是「重复」。

## 验证

`RefundReplayLockTimeoutIntegrationTest` 三例（`yichen.refund.lock-timeout-ms=400`）：

1. 退款单行被另一个事务占住时 `recoverStaleRefunds()`：返回 0、在预算内返回（不是挂死）、
   退款单仍是 `PROCESSING`、没有 `JE-REFUND-` 凭证；
2. 同一批里一张被占、一张空着：返回 1，空着那张正常收敛、落了凭证——证明单张占住不拖垮整批；
3. 手动重放遇到被占：抛 `LockTimeoutException` 且指向那张退款单，状态不变。

反向验证（做过）：把 `yichen.refund.lock-timeout-ms` 设为 0（退回无限等）→ 三例全红
（都要等到持锁事务 10 秒后自己放开才继续，断言随之失效）。

回归：`LedgerLockTimeoutIntegrationTest` 3 例、`LedgerReversalLockIntegrationTest` 4 例、
`ManualEntryLockIntegrationTest` 2 例、`ManualEntryReentryIntegrationTest` 4 例、
`ManualLedgerEntryIntegrationTest` 5 例、`RefundRecoveryIntegrationTest` 1 例必须全绿——
`LedgerTargetLock` 换成委托之后，M86 的行为不能有任何变化。
