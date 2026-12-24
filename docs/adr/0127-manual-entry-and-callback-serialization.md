# ADR 0127：补账与回调按业务单行串行化

## 状态

已采纳（M83-3）

## 背景

ADR 0126 让自动记账避让已生效的人工补账凭证，但避让是「先查再写」：

```
回调事务：exists(JE-MANUAL-1)?  →  false
补账事务：                        hasAnyEntry(单号)? → false → post(JE-MANUAL-1) → COMMIT
回调事务：post(JE-PAY-1) → COMMIT            ← 账上 200
```

两个事务都读到了「对方还没写」，各自写了一张凭证。ADR 0126 把这条留作已知限制，靠巡检
`AMOUNT_MISMATCH` 事后发现 + 人工红冲处置。这个兜底能止损，但它把「账算错」变成了一个需要人每天看一眼
才能维持的状态——而这一整条链路（M80 看得见缺口 → M81 补账 → M82 红冲 → M83 巡检认账 → M83-2 避让）
存在的意义恰恰是让账自己不出错。

根因不是判断写错了，而是**两侧的读与写之间没有互斥**：`hasAnyEntry`（补账侧）与
`manualEntryEffective`（回调侧）都是普通查询，读到的事实随时可以过期。

已有的并发设施都解决不了这件事：

- 支付单的乐观锁（`version`）保护的是**同一张单的状态推进**，而两张凭证的写入者可能都成功推进了各自
  关心的状态（补账不推状态、回调推 `SUCCEEDED`）；
- 凭证表没有「同一单据最多一张有效记账」的唯一约束可以加——同一单据本来就可能有多张凭证（人工、
  自动、以及各自的红冲），约束会误伤红冲与重新补账；
- 幂等键只在创建与扣款阶段生效，与「记账」不在同一层。

## 决策

### 1. 两侧都对**业务单行**加排他锁

`PaymentOrderRepository` / `RefundOrderRepository` 各增加一个 `findByIdForUpdate`（`SELECT … FOR UPDATE`），
与其他只读查询并存，不替换。锁的对象是 `payment_order` / `refund_order` 的那一行，也就是
「这笔钱属于哪张单」的唯一事实行。

宿主机是 PostgreSQL，行锁随事务提交或回滚释放，不需要额外的锁表、锁超时表或分布式锁。

### 2. 回调侧：读取单据时就取锁

- 支付：`applyNotification` 里读支付单改用加锁读（`requirePaymentOrderForUpdate`）；
- 退款：`doCompleteRefund` 里读退款单改用加锁读。

两处本来就已经在事务里（`handleNotification` 与 `completeRefund` 都包在 `TransactionTemplate` 中），
锁的持有期正好覆盖「判断要不要记账 → 写凭证 → 提交」这一段，不需要新增事务边界。

`doCompleteRefund` 后续对支付单的 `paymentOrders.update(payment)` 仍走乐观锁，不额外加锁：
退款回调的互斥对象是**退款单**，支付单在退款路径上是被累加的载体，加锁反而把锁范围放大。

### 3. 补账侧：`ManualLedgerEntryService.post` 改成事务方法并先锁单据

```
@Transactional post(reviewId):
    row = reviews.findById(reviewId)                 // 结案有效性、结论、目标单号
    require target 存在并 SELECT … FOR UPDATE         // 按 targetType 锁 payment_order 或 refund_order
    hasAnyEntry(targetId)? → 409                      // 锁住之后才查，读到的是最新事实
    取金额/币种 → ledger.post(manualEntry)
```

顺序不能反：先锁再查 `hasAnyEntry`。若先查再锁，两个事务仍会同时读到「没有凭证」——锁必须挡在
判断之前。

### 4. 锁顺序固定为「业务单行 → 凭证表」

| 路径 | 加锁顺序 |
|---|---|
| 支付回调 | `payment_order` 行 → `journal_entry` 插入 |
| 退款回调 | `refund_order` 行 → `payment_order`（乐观锁更新）→ `journal_entry` 插入 |
| 支付补账 | `payment_order` 行 → `journal_entry` 插入 |
| 退款补账 | `refund_order` 行 → `journal_entry` 插入 |

四条路径里，唯一可能出现「A 等 B、B 等 A」的组合是支付与退款路径交叉持有 `payment_order`，但退款路径
先拿 `refund_order`，补账路径先拿同一张单的行——两者最终都按「退款单 → 支付单 → 凭证」的偏序推进，
不构成环。

### 5. 并发结果由锁决定，不再由时序决定

| 谁先拿到锁 | 后到者看到 | 结果 |
|---|---|---|
| 补账 | `hasAnyEntry` 为 true（锁释放即对方已提交，读到的一定是已落库的凭证） | 409「账上已有凭证」，不写第二张 |
| 回调 | `manualEntryEffective` 为 true | 跳过自动记账，只推进状态（ADR 0126） |

两个方向都收敛到「账上一张凭证」，这正是 ADR 0126 决策 2 与 M81 `hasAnyEntry` 想要的结果；
差别只在于现在它是**由数据库保证的**，而不是「大多数时候成立」。

## 后果

### 已知限制

1. **只保护同一进程内的事务**。多实例部署时 PostgreSQL 的行锁仍然生效（锁在数据库侧，不在 JVM 内），
   所以这一条不构成限制；真正留白的是**跨系统的并发**——渠道回调与人工补账分别来自不同入口，
   但都会经过本地事务，仍被同一把行锁串行化。
2. **补账接口多一次 `SELECT … FOR UPDATE`**。它是管理员手工动作、频率极低，换来的是账本正确性。
3. **不做锁等待超时**。PG 默认无限等待；补账请求若撞上长事务回调会一直等。回调事务里没有外部 HTTP
   调用（退款两阶段已拆开，ADR 0003），单次事务是毫秒级，因此不设超时；真出问题时 `pg_stat_activity`
   能定位到等待链，比一个静默超时更好查。
4. **不覆盖「红冲」与「回调」的并发**。红冲只动 `JE-MANUAL-`、不改变单据状态，与回调同时发生时
   `JE-PAY-` 是否该写取决于红冲提交的先后——避让判断在锁内读到的就是确定值，但红冲本身不参与这把锁
   （它锁的是凭证行）。若需要更强保证，红冲也应先锁业务单行，留作后续。

### 验证

- `ManualEntryLockIntegrationTest`：
  1. 补账事务持锁未提交时，另一线程的渠道回调阻塞；提交后回调完成，账上只有 `JE-MANUAL-`、状态
     `SUCCEEDED`；
  2. 回调事务持锁未提交时（已写 `JE-PAY-`），另一线程的补账阻塞；提交后补账返回 409，账上仍只有
     `JE-PAY-`；
  3. 无并发时两条路径行为不变（既有测试覆盖，作为回归）。
- 契约、前端零改动；`docs/operations.md` 无需新增指标。
