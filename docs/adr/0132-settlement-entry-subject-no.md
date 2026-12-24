# ADR 0132：结算凭证纳入 `subject_no`

## 状态

已采纳（M84-3）

## 背景

ADR 0128 让凭证的身份落在 `journal_entry.subject_no` 上，支付、退款、人工补账与业务红冲四类凭证都写；
结算凭证（出账 `JE-SETTLE-<批次号>`、冲红 `JE-UNSETTLE-<批次号>`）**留空**，理由写在当时的已知限制里：

> `subject_no` 只有支付、退款、人工及其红冲四类凭证在写，结算凭证留空；将来若要求结算凭证也归集，
> 需要另定口径（结算批次号与业务单号不是一个体系）。

「不是一个体系」是对的：批次号 `STL-…` 与支付单号 `PO-…`、退款单号 `RD-…` 不是一类东西。但留空带来
三处实际的不一致：

1. **「按单取凭证家族」对结算折返。** `findEntryNosBySubject(批次号)` 查不到结算与冲红两张凭证；
   想知道「这个批次记过几张凭证」只能去 `settlement_batch.journal_entry_no` 反查一列。同一个问题，
   对不同类型要用两套查法。
2. **孤儿扫描对结算仍靠 `substring` 剥号。** 支付、退款、结算、无源红冲四支都用
   `substring(je.entry_no FROM <前缀长度+1>)` 反解单据号；只有人工补账支因为 `#n` 后缀改用了
   `COALESCE(je.subject_no, …)`。结算链没有 `#n`，所以暂时没出错，但「靠字符串切」这件事本身在
   ADR 0128 之后已经只剩结算这一处。
3. **列上留下一个需要解释的空洞。** 读 `journal_entry` 的人看到结算凭证 `subject_no` 为空，
   会以为「结算凭证没有归属」，而事实上它明确归属某个批次。

## 决策

### 1. 结算凭证的 `subject_no` 写结算批次号

`SettlementPosting.settled(...)` 与 `SettlementPosting.reversed(...)` 改用带 `subjectNo` 的构造，
值是批次号本身（与凭证号里那段完全相同）。凭证号不变——`JE-SETTLE-<批次号>` / `JE-UNSETTLE-<批次号>`
仍是唯一索引与幂等的基础。

### 2. `subject_no` 的语义放宽为「凭证归属的单据号」，不新增 `subject_type`

这一列的用途只有一个：按单取凭证家族。至于那张单是支付单、退款单还是结算批次，由**凭证号前缀**与
单据表判断——ADR 0125/0129 已经把前缀当作唯一事实来源（六支孤儿扫描全靠前缀分支）。

加一列 `subject_type` 会引入一份必须与前缀保持同步的冗余枚举：前缀有六种组合，类型列一旦漂移就是
「按错了表去 join」这类静默错误，而它换来的能力（按类型筛）用前缀就能表达。

### 3. V37 回填存量，只填 `subject_no IS NULL` 的行

`JE-SETTLE-` 是 10 字符（`substring FROM 11`）、`JE-UNSETTLE-` 是 12 字符（`FROM 13`），
与 V36 里 `JE-PAY-` / `JE-REFUND-` / `JE-MANUAL-` / `JE-REVERSAL-` 的写法一致（`length + 1`）。
**只填空值**，所以脚本可重复执行；已有 `subject_no` 的行一个字都不动。

回填不校验「剥出来的批次号真的存在于 `settlement_batch`」——批次被删是既成事实，凭证还在，
这类行正是孤儿扫描要报的 `ORPHAN_ENTRY`，回填反而让它能被归集到批次号上。

### 4. 孤儿扫描的结算两支改 `COALESCE(je.subject_no, substring(...))`

与人工补账支同构：优先读列，列空时回退切字符串。这样即使有历史行没被 V37 覆盖（例如运维手工插入的
凭证、或回填之后才出现的异常写入），扫描也不会因为 `subject_no` 为空而漏掉一条孤儿。

**不动 join 条件**：结算出账支仍 `LEFT JOIN settlement_batch sb ON sb.id = …`，冲红支仍要求
`sb.reversal_entry_no = je.entry_no`。`settlement_batch.journal_entry_no` 是「这笔出账写了哪张凭证」的
事实来源，`subject_no` 是「这张凭证归属哪张单」的归集索引，两者刻意并存，不互相替代。

## 被推翻的既有结论

ADR 0128 已知限制第 1 条「结算凭证留空」被本 ADR 取代：结算凭证现在也写 `subject_no`，值是批次号。
当时的顾虑（「批次号与业务单号不是一个体系」）用「语义放宽为单据号 + 类型由前缀判断」化解，
而不是新造一套结算专用列。ADR 0128 原文保留不改。

顺带修正 V36 迁移里的一处注释漂移：那里把结算前缀写成 `JE-PAYOUT-`，实际常量是 `JE-SETTLE-`。
迁移文件已执行过，不改文件内容，口径以本节与 `SettlementPosting.PAYOUT_ENTRY_PREFIX` 为准。

## 后果

- `findEntryNosBySubject(批次号)` 对结算批次也能回答问题，出账与冲红两张凭证一起取回。
- 部分索引 `idx_journal_entry_subject` 覆盖更多行（结算凭证也进索引）。
- 孤儿扫描的结算两支变成「列优先、切字符串兜底」，与人工补账支同一种写法；支付与退款两支仍只剥号
  （它们没有后缀问题，多读一列只是多一次判断），无源红冲支剥的是**被冲的原凭证号**、不涉及归属，维持原样。
- 一次性的回填 UPDATE，改动行数与历史结算凭证数同阶（结算凭证在总量里占比很小）。

## 已知限制

1. **两套口径并存。** 结算链巡检与本 ADR 之前的查询仍以 `settlement_batch.journal_entry_no` 为准；
   `subject_no` 只服务「按单取家族」。不做「让一列成为唯一事实」的重构：出账写没写凭证是批次的状态，
   与凭证归谁所有是两件事。
2. **不新增 `subject_type`，因此不能只靠这一列筛类型。** 要「只看结算凭证」仍用
   `entry_no LIKE 'JE-SETTLE-%'`；这是刻意的，理由见决策 2。
3. **回填不纠正脏数据。** 剥出来是空串或怪格式的行原样保留，交给巡检报差异，不由迁移脚本猜。

## 验证

- `SettlementPostingTest`（ledger）：出账与冲红的 `subjectNo` 都是批次号，凭证号与分录不变。
- `SettlementEntrySubjectIntegrationTest`（app）：真实出账 + 冲红后 `journal_entry.subject_no` 落库；
  批次被删后孤儿扫描仍按批次号归集（`COALESCE` 兜底生效）；`findEntryNosBySubject` 能取回两张凭证。
- `JournalSubjectBackfillIntegrationTest`（app）：执行 V37 脚本两次，第二次改动 0 行；已有
  `subject_no` 的行不被覆盖；未回填的旧行在第二次执行时被补齐。
