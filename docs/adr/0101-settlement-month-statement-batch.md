# ADR 0101：月度对账单批量出单

## 状态

已采纳（M65-1）

## 背景

ADR 0100 把月度对账单做成了「商户 + 币种 + 月份」一份快照。但接口一次只出一家：

```
POST /api/console/settlements/monthly/statements  {merchantId, currency, month}
```

月末运营的真实动作是「给这个月有结算资金的所有商户各出一份」。按现在的方式，几十家商户就是几十次点击，
每家都要重新选月份、填币种；漏掉一家、重复点一次，事后都要靠翻单据列表才能发现。

单份生成的语义是对的（一张单只写一个商户的账、幂等、空月 409），批量不该重写这些规则，
只该把「谁需要出单」和「这一轮的账目」的问题解决掉。

## 决策

### 1. 批量只编排，不重写口径

新增 `POST /api/console/settlements/monthly/statements/batch`，body 为 `{month, currency, merchantIds?}`。
服务端对每个商户**逐个调用既有的生成逻辑**：指纹幂等、空月 409、明细排序、单据号规则全部沿用，
批量层不做第二套判断。

为此把单份生成从 `SettlementMonthStatementServiceImpl` 抽成独立的 `SettlementMonthStatementGenerator`，
它的 `generate` 返回 `Outcome(单据, 明细, 是否新建)`，靠 `created` 标志区分「新建」与「复用」。
**必须是独立 bean**：同一 bean 内 `this.generate(...)` 的自调用不走 Spring 代理，`@Transactional` 会失效，
整批就变成一个大事务——某一家失败会把已经出好的单一起回滚，而「部分成功」正是批量要的语义。

### 2. 不传商户号就是「这个月有资金流的全部商户」

`merchantIds` 省略时，用 `SettlementMonthlyQuery.merchantIdsWithActivity(from, to, zone, currency, limit)`
枚举候选——它复用月报那段 `UNION ALL` 的归月规则（出账计 `settled_at`、冲红计 `reversed_at`、
只算净额大于 0 的批次），所以「批量出单的候选」与「月报里出现的商户」天然一致。

显式传 `merchantIds` 时只处理这些（顺序保留、去重），用来处理「就这几家要重发」。

### 3. 四种结果，逐户给结论

| 状态 | 含义 |
|---|---|
| `CREATED` | 这一轮新生成了一份 |
| `REUSED` | 内容与既有单据一致（事件数、出账合计、冲红合计都相同），返回既有那份 |
| `SKIPPED` | 该月该币种没有净额大于 0 的批次，按 ADR 0100 决策 3 不出全零空单 |
| `FAILED` | 单户在执行中报错（数据异常等），不中断其他商户 |

显式传入的商户号要求存在：只要有一户不存在就整体 404，与单份生成「越权与不存在统一 404」保持一致——
批量不该把「你写错了商户号」悄悄降级成一条 skipped。

批量返回 `requested / created / reused / skipped / failed` 五个计数与逐户结果，**整批不因为某一家失败而失败**。
要「要么全成要么全不成」的语义就做不到部分成功，而月末的实际需求是「能出的先出，剩下的再补」。

### 4. 只给平台管理员

批量一定是跨商户的，商户自助没有意义：商户用户自己的那份走单份生成。

`ConsoleSecurityConfig` 必须把这个 POST 加进结算那组 `hasRole("PLATFORM_ADMIN")`（出账、作废、冲红同一组），
否则会落到后面 `/api/console/**` 的 `authenticated()`——商户用户就能触发批量。

### 5. 批量规模有上限

`merchantIds` 最多 500 户（同一次请求），枚举模式用同一个上限。超出直接 400：
一次出几千份单据既不是运营会做的事，也会把一个 HTTP 请求拖成批处理任务。

### 6. 审计记一条批次，不记 N 条

审计动作 `SETTLEMENT_MONTH_STATEMENT_BATCH`，`targetId` 为「月份 + 币种」
（`2026-12/CNY`），detail 写五个计数。逐户单据本身可由 `settlement_month_statement.generated_at`
与单据号追溯，不必在审计里重复 N 行——但批量是「一次动作影响 N 份对外单据」，这条留痕不能省。

### 7. 不引入批次表

批量是纯编排，没有「批次」这个领域概念需要记住：谁出过单看 `settlement_month_statement` 就知道，
重复执行天然幂等。加一张批次表只会多一层「批次与单据对不上」的可能。

## 后果

- 运营月末从「点 N 次」变成「点一次」，漏单与重复都能从返回的逐户结果里直接看出来
- 批量与单份的语义完全一致（同一段 SQL、同一套指纹），不存在「批量出的单和单独出的单不一样」
- 部分成功是刻意的：一家商户数据异常不该挡住其他几十家
- 不做异步任务与进度查询：500 户上限下一轮同步执行在秒级完成，先不引入队列

## 验证清单

- 不传商户号：枚举出的商户逐户出单，`created = 商户数`；再跑一次全部 `reused`
- 显式指定商户号：只处理指定商户；无资金流的记 `skipped`，不产出单据
- 指定列表里有不存在的商户：整体 404，不产生任何单据
- 商户用户调用：403；未登录：401
- `merchantIds` 超过 500 或 `limit` 越界（1..500）：400；缺 `month`：400
- 审计 `SETTLEMENT_MONTH_STATEMENT_BATCH` 一条，detail 含五个计数
