# ADR 0111：多版本月度对账单的版本标识

## 状态

已采纳（M70-2）

## 背景

月度对账单只增不改（ADR 0100）：数字变了就再生成一份新的，旧的那份留作审计。M70-1 让这件事在
体检对话框里一键可做之后，同一商户同一个月同一个币种出现两三份是常态。

问题是界面上它们长得一模一样：同样两行「MS-xxxx · 2026-12 · CNY」，只有生成时间差几十秒。
运营要发一份给商户时，得靠猜哪一行是当前口径——猜错就是把过时数字发出去。

## 决策

### 1. 版本是派生信息，不落库

`(merchant_id, month, currency)` 这一组里，按 `(generated_at, id)` 升序的第几份就是第几版。
加一个 `version` 列等于让每次插入都去抢同一个值（要锁、要处理并发），而它随时可以从已有数据算出来。

`id` 参与排序是因为 `generated_at` 可能同毫秒——批量出单时确实会。排序键必须全序，否则「第几版」
在两次查询里可能不一样。

### 2. 分组键用 `month`，不用 `month_start` / `month_end_exclusive`

两者由 `month` 唯一决定，语义等价；但 `idx_settlement_month_statement_period`
`(merchant_id, month, currency, generated_at DESC)` 正好覆盖这个分组键，用它不必再比两个 DATE。
`month` 就是业务口径的「哪个月」，也比「两个日期相等」更好读。

### 3. 用相关子查询，不用窗口函数

`ROW_NUMBER() / COUNT(*) OVER (PARTITION BY ...)` 要先对**整张表**算窗口再过滤，控制台列表带
`LIMIT 20` 也一样扫全表。改成两个相关子查询，每次只在同组内数几行、走上面那个索引：

```sql
(SELECT COUNT(*) FROM settlement_month_statement o
  WHERE o.merchant_id = s.merchant_id AND o.month = s.month AND o.currency = s.currency) AS version_count,
(SELECT COUNT(*) FROM settlement_month_statement o
  WHERE o.merchant_id = s.merchant_id AND o.month = s.month AND o.currency = s.currency
    AND (o.generated_at, o.id) <= (s.generated_at, s.id)) AS version_no
```

`version_no` 用「不晚于自己的份数」表达序号，`<=` 里带上 `id` 保证同毫秒也稳定。

### 4. 列表与详情都给

版本只标在列表上等于点进详情就丢——而详情才是要发给商户前最后核对数字的地方。
列表一次批量取（`Map<id, 版本>`），详情单条取；两处共用同一段列表达式，避免两套口径。

### 5. 批量查询的过滤、排序、limit 必须与列表逐项一致

版本查询不是「按 id 查」，而是「用同样的条件再取一遍」：分组内计数不受 `LIMIT` 影响，所以
只要两批行的**集合**相同就能按 id 对齐。为此过滤参数（商户、月份、币种）与
`ORDER BY generated_at DESC, id DESC LIMIT` 三处必须逐字对齐；列表 SQL 本来就是这个排序，
本次没有改动它。

对不上的行用 `版本 (1, 1)` 兜底而不是抛错：宁可少标一个徽标，不要让整页列表 500。

### 6. `versionCount == 1` 不显示徽标

绝大多数单子只有一份，满屏 `v1 最新` 是纯噪声。只有同组出现两份以上才显示：
最新一份标「vN 最新」（绿），其余标「vN 旧版」（灰）。

「旧版」不是「作废」：旧版仍是当时发给商户的有效凭证，只是不再代表当前口径。措辞上
刻意避开「失效」「作废」，免得有人以为要清理它。

## 后果

- 无迁移、无新端点、无新表；列表与详情各多两个字段，`openapi` 只改 schema 不增 path。
- 补发之后旧版自动变成「v1 旧版」，运营不必自己比对生成时间。
- 版本数上限没有约束：一个月补发十次就是 v1..v10，界面按实际数量显示，不做「只留最近 N 版」——
  旧版是审计凭据，不该因为界面好看而隐藏。

## 验证

- `SettlementMonthStatementIntegrationTest#versionsAreNumberedWithinGroup`：补发一版后列表两行分别
  2/2 与 1/2，详情能报出 1/2，另一币种（另一组）仍是 1/1。
- `SettlementListView.spec.ts`：多版本行渲染「v2 最新」「v1 旧版」，单版本行不出徽标。
