# ADR 0126：自动记账避让已生效的补账凭证

## 状态

已采纳（M83-2）

## 背景

M81 的补账只堵住了一个方向：渠道先回调成功、账上已有 `JE-PAY-` 时再补账，`ManualLedgerEntryService`
靠 `ManualReviewRepository.hasAnyEntry` 拦成 409。反方向——**先补账、渠道后回调成功**——没有任何守卫：

```
补账（PAYING 单，MANUAL_SETTLED） →  JE-MANUAL-PO-1（1101 借 100 / 2201 贷 100）  → 账上 100
渠道回调成功 → applyNotification 成功分支无条件 ledger.post(…) →  JE-PAY-PO-1（同样 1101 借 100 / 2201 贷 100）
                                                                          → 账上 200
```

`applyNotification`（支付）与 `doCompleteRefund`（退款）的成功分支都是**无条件**记账：它们的前提是
「状态刚从 `PAYING` / `PROCESSING` 推进成功」，而这个前提只说明「渠道收了钱」，不说明「账上还没记过」。
补账发生在同一状态的悬置窗口里，两件事互不知情。

M83-1 之后这条双记**看得见**了（巡检把人工凭证纳入候选，`own = 200 ≠ 单据金额` → `AMOUNT_MISMATCH`），
但「看得见」不等于「可接受」：

- 双记不是账面虚增 100 而已，它同时抬高了商户待结算净额（`merchantBalance` 同步翻倍），会真的多付钱给商户；
- 发现靠巡检每日一轮，处置靠人工红冲，中间这段时间账是错的；
- 补账动作恰恰是「为了救一笔悬置单」而做的，救的过程里制造新的错账，是最坏的一类回归。

根因与 ADR 0125 同源：`journal_entry` 表不关心凭证是哪条路径写的，**账本事实由分录净额定义**。
自动记账在做「记账」这个动作之前，必须问一次「这笔钱账上有没有」。

## 决策

### 1. `LedgerPort` 增加只读能力 `exists(entryNo)`

```java
boolean exists(String entryNo);
```

`JdbcLedgerRepository` 用主键点查 `journal_entry`。端口只提供「这张凭证在不在」这个事实，
不提供业务语义的方法（`hasManualEntryFor(orderId)` 之类），因为凭证号规则属于
`PaymentPosting` / 调用方，注入端口会把记账规则搬到端口层。

### 2. 自动记账前判定「人工凭证是否生效中」

```java
private boolean manualEntryEffective(String targetId) {
    String manual = PaymentPosting.MANUAL_ENTRY_PREFIX + targetId;
    return ledger.exists(manual) && !ledger.exists(PaymentPosting.REVERSAL_ENTRY_PREFIX + manual);
}
```

两个条件合起来才是「账上已经有这笔钱」：

| `JE-MANUAL-` | `JE-REVERSAL-JE-MANUAL-` | 账上净额 | 自动记账 |
|---|---|---|---|
| 不存在 | 不存在 | 0 | 照常写 `JE-PAY-` / `JE-REFUND-` |
| 存在 | 不存在 | 单据金额 | **跳过**（本轮要解决的场景） |
| 存在 | 存在 | 0 | 照常写：人工那张已被冲回，账上是空的，回调成功正好把账补回来 |

第三行与 M83-1 的口径一致：巡检判「净借方是否等于单据金额」，避让也判「净额是否为 0」，
而不是「有没有那张凭证」。若只看 `exists(JE-MANUAL-)`，红冲后的单会永久失去自动记账，
变成「账上 0 而钱在渠道」——把一个方向的双记换成另一个方向的漏记。

### 3. 只跳过记账，不跳过状态推进

被跳过的是 `ledger.post(…)` 一行。`markSucceeded` / `applyRefund`、Outbox 事件、账单回写
（`markInvoicePaid`）、订阅恢复、`yichen.payments{result=succeeded}` 全部照常执行。

理由：渠道回调是**资金事实的送达**，与「这张凭证有没有写过」是两件事。因为账已记过就丢掉状态推进，
会把一个已经收到的钱留在 `PAYING`，从「账多记一笔」退化成「单单卡住 + 账上没错但状态错」，
比原问题更难收拾。台账页与巡检页的分工同样如此（ADR 0124 决策 3）。

### 4. 支付与退款两个成功分支都要避让

- 支付：`applyNotification` 的成功分支，对象是支付单号；
- 退款：`doCompleteRefund` 的成功分支，对象是退款单号。

退款侧一处改动即覆盖三条入口——自动补偿（`recoverStaleRefunds`）、控制台手动重放
（ADR 0117）、扣款结果回查（ADR 0036），因为它们最终都走 `doCompleteRefund`。

### 5. 避让要留痕：WARN 日志 + `yichen.ledger.posting_skipped{reason}`

避让是「本该记账却没记」的动作，必须能被解释，否则事后无法区分「避让」和「bug 导致没记」。
日志带单据号与两张凭证号；计数器按 `reason` 分桶，本轮只有一个取值 `manual_entry`，
留位给将来的其他避让原因（例如「对账已补记」）。

不做告警规则：避让本身是正确行为，长期非零只说明「有人一直在补账」，那是台账页该回答的问题，
不是账本要报警的异常。

### 6. `hasAnyEntry` 的反向拦截保持原样

M81 的 `hasAnyEntry`（`JE-PAY-` / `JE-REFUND-` / `JE-MANUAL-` 任一存在即 409）不改。两个方向
合起来才闭环：回调已记账 → 不许补账（409）；补账已生效 → 不再自动记账（避让）。

## 后果

### 已知限制

1. **补账与回调并发仍有窗口。** 避让是「先查再写」，`exists` 与 `post` 之间没有行锁：
   回调事务查到「没有人工凭证」→ 补账事务提交 `JE-MANUAL-` → 回调事务提交 `JE-PAY-`，仍是双记。
   收窄这个窗口需要两侧都对支付单行 `SELECT … FOR UPDATE`（补账侧还要新开事务），
   属于仓储层改动，留作后续；当前靠巡检 `AMOUNT_MISMATCH` + 人工红冲兜底。
   该窗口要求同一单的补账与回调落在同一瞬间，且补账侧还要求单据仍处于 `PAYING`。
2. **不回溯修历史。** 本 ADR 之前已经形成的双记不做自动修正：自动红冲需要判断「哪一张是多余的」，
   而两张凭证在经济事实上都成立（都声称同一笔钱），机器无法替人决定冲哪张。巡检会把它们报成
   `AMOUNT_MISMATCH`，人工红冲一张即可。
3. **不解决「红冲后重新补账」。** 红冲后 `JE-MANUAL-<单号>` 这个号仍被占用，`hasAnyEntry` 仍为 true，
   补账入口照样 409；凭证号序号化留作后续。

### 验证

- 集成测试 `ManualEntryAutoPostingIntegrationTest`：
  1. 补账后渠道回调成功 → 账上只有 `JE-MANUAL-`，无 `JE-PAY-`，单为 `SUCCEEDED`，巡检无 finding；
  2. 补账 + 红冲后回调成功 → 补回 `JE-PAY-`，账净额回到单据金额，巡检无 finding；
  3. 无人工凭证的普通回调 → 照常写 `JE-PAY-`（防回归）；
  4. 退款侧：补账后退款回调成功 → 账上只有 `JE-MANUAL-`，无 `JE-REFUND-`，支付单 `REFUNDED`；
  5. 避让计入 `yichen.ledger.posting_skipped{reason="manual_entry"}`。
- 契约不变（无新增端点）；前端不变；`docs/operations.md` 指标表新增一行。
