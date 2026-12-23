# ADR 0121：终局结案退出自动重放

## 状态

已采纳（M79）

## 背景

M77 给了悬置单一个「人已经核过」的记号（ADR 0119），M78 把这个记号做成可按记录检索的台账
（ADR 0120）。两者合起来，「人怎么想」这一侧是完整的，但**后台任务那一侧完全不知道人做过判断**。

四条自动重放/回查的候选 SQL 只认单据状态：

| 跑道 | 方法 | 判据 |
|---|---|---|
| 退款卡单重放 | `RefundOrderRepository.findStaleProcessing` | `status = 'PROCESSING' AND updated_at < before` |
| 扣款未知（窗口内重放） | `PaymentOrderRepository.findUnknownCharges` | `invoice_id IS NOT NULL AND status = 'PAYING'` + 时间窗 |
| 扣款未知（窗口外只读回查） | `PaymentOrderRepository.findParkedUnknownCharges` | 同上，无时间窗 |
| 普通支付悬置重放 | `PaymentOrderRepository.findRecoverablePayments` | `invoice_id IS NULL AND status = 'PAYING'` |

后果是运营标了结案、告警也确实不催了，但**再过几分钟同一个 Job 又把这张单拾起来**：

1. **白折腾**。结论是 `CHANNEL_ABSENT`（渠道确认没有这笔）时，重放注定拿不到结果——渠道那边根本
   没有这条记录。退款卡单每 60 秒重放一次，支付悬置也会不断回查，日志与渠道调用全是噪音。
2. **重复扣款/重复退款**。结论是 `MANUAL_SETTLED`（线下已经处理过）时更糟：本地仍是
   `PAYING` / `PROCESSING`，Job 会用原幂等键再发一次扣款或退款。幂等键能挡住大多数渠道，
   但它有有效期（ADR 0035 定为 24 小时），窗口外再发就是一次真实的新请求。人刚刚告诉系统
   「这单我已经线下结完了」，系统转头又扣一次钱——这是最不该发生的方向。
3. **结论与行为不一致**。反过来，`CHANNEL_CONFIRMED`（渠道确实受理了、只是本地没回写）时，
   重放是**正确且必要**的：它幂等、能让本地收敛，收敛后 M78 台账里这条结案就从
   `activeStuck` 走到 `activeSettled`。此时停重放反而是错的。

所以问题不是「结案后该不该停重放」，而是「**哪几种结论该停**」。

## 决策

### 1. 按结论分级，不新增列、不新增端点

结案的四个结论在语义上天然分成两组：

| 结论 | 含义 | 自动重放 |
|---|---|---|
| `CHANNEL_CONFIRMED` | 渠道侧确实受理了，等回写 | **保留**：幂等重放让本地收敛 |
| `MANUAL_SETTLED` | 线下已另行处理（打款/退款） | **停止**：再发一次是重复资金动作 |
| `CHANNEL_ABSENT` | 渠道确认没有这笔 | **停止**：重放永远无解 |
| `OTHER` | 信息不足的兜底 | **保留**：没证据支持停 |

所以「是否终局」是结论的函数，不落库、不加 `stop_retry` 列：一旦落库就有「结案时算出的值」与
「结论对应的值」两处口径，撤回重结时还会留下一条过期的布尔值。新增
`io.github.rock.yichen.pay.app.ManualReviewConclusions` 承载这层语义（枚举字面量 + `TERMINAL` 集合 +
`isTerminal`），JS 与 SQL 都以它为准。

### 2. 四条候选 SQL 各加一个 `NOT EXISTS`

```sql
AND NOT EXISTS (
    SELECT 1 FROM manual_review mr
    WHERE mr.target_type = :type
      AND mr.target_id = <单号>
      AND mr.revoked_at IS NULL
      AND mr.conclusion IN (:terminal)
)
```

- `revoked_at IS NULL` 是必须的：撤销后这张单**自然回到候选集**，不需要任何补偿任务去「恢复重放」。
  M77 把撤销设计成零成本，这一条是它的直接收益。
- `IN (:terminal)` 由常量集合传入，不在四处 SQL 里各写一遍字面量（写死就会有两处漏改的先例风险）。
- 只改实现、不改 `core.port` 的接口签名：判定是仓储内部的事，用例层看到的仍是「该重放哪些单」。

### 3. 计数口径跟着走

`countUnknownChargesBefore` / `countByStatus` 是**积压规模**的度量，表达「还有多少单在等」，
不表达「该不该自动处理」，所以**不加**结案过滤——否则结案一变，积压指标就掉，看板会误以为
悬置真的少了。真正表达「人已处理」的数字是 M77 就位的那一对：`unreviewed` 系列计数与
M78 台账的 `activeStuck` / `activeSettled`。这里不重复造第三个口径。

### 4. 可见性：台账给一列，结案对话框给一句

人做了「停止自动处理」这么重的决定，必须在两处看得到：

- **台账**：`ManualReviewLogRow` 加 `stopsRetry`（服务端算：生效 + 结论终局），表格里以
  「已停自动重放」徽标呈现，撤销后同一行变成不带徽标——历史行不改写，读到的是当前解释。
- **结案对话框**：每个结论配一句后果说明（`CHANNEL_ABSENT` / `MANUAL_SETTLED` →
  「该单将退出后台自动重放，需要人工推平账或撤销结案恢复」），避免运营把「消警」当成
  「什么都不影响」。

### 5. 不做

- 不做「一键平账」：结案后的账务处置要么走既有退款/关单用例，要么由人在对账侧处理，
  自动平账会把人工判断直接写进账本。
- 不新增端点、不改 openapi 的 path 数，只在既有读模型上加一个布尔字段。
- 不给结案加过期时间：终局结论是对当时事实的判断，它「过期」的表现是渠道后来有了结果，
  那时人应该撤销结案——而不是让系统猜。

## 后果

**好的一面**

- 结案第一次有了副作用：它真的让后台停下，而不只是让告警闭嘴。
- 撤销仍然零成本，且撤销即恢复重放，不需要补偿任务。
- `CHANNEL_CONFIRMED` 的收敛路径保持完好，M78 的 `activeSettled` 仍是可观测的「结案兑现率」。

**代价**

- `MANUAL_SETTLED` 的语义变重了：选它等于承诺「这单的资金我已经在系统外处理完毕」。
  对话框里的后果说明是唯一的护栏，这是刻意的产品选择——写一堆自动校验也判不了「线下到底做没做」。
- 终局结案 + 单据仍悬置的单会长期挂在 `activeStuck` 里。这是要的：它们是「需要人去平账」的
  工作清单，指标不该自己降下来。

## 验证

- `ManualReviewStopsRetryIntegrationTest`：退款卡单终局结案后退出 `findStaleProcessing`；
  观察性结论（`CHANNEL_CONFIRMED`）仍在候选；撤回复归候选；扣款未知终局结案后退出
  `findUnknownCharges` 与 `findParkedUnknownCharges`；普通支付终局结案后退出 `findRecoverablePayments`。
- 台账 `stopsRetry` 与「撤销后不再显示」在 `ConsoleManualReviewLogIntegrationTest` 补一条断言。
- 积压计数不受结案影响：`countUnknownChargesBefore` 在结案前后数值不变。
