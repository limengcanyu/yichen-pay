# ADR 0129：孤儿扫描覆盖人工补账与红冲凭证

- 状态：已接受
- 日期：2026-12-24
- 关联：ADR 0089（孤儿凭证）、0095（结算冲红认领）、0123（补账凭证）、0124（红冲）、0125（巡检认人工凭证与红冲净额）、0128（凭证按业务单号归集）

## 背景

孤儿扫描（`ORPHAN_ENTRY`）方向与逐笔链相反：从 `journal_entry` 出发，用凭证号前缀 `substring` 剥出单号，
`LEFT JOIN` 业务表，业务单不存在即「钱记了，单没了」。ADR 0089 建了支付与退款两支，ADR 0095 补了结算
出账与结算冲红两支，共四支。

M81/M82 引入的 `JE-MANUAL-`（人工补账）与 `JE-REVERSAL-`（红冲）两支都不在里面。于是出现两类漏报：

1. **人工补账凭证指向不存在的单**。补账入口校验的是 `manual_review` 台账行，不是业务表：台账被清、
   单号被手工改、或有人直接 `INSERT journal_entry` 塞一张 `JE-MANUAL-PO-不存在`，扫描全程无感。
   账上多出一笔钱，没有任何差异类型覆盖它。
2. **无源红冲**。红冲凭证号是 `JE-REVERSAL-<原凭证号>`，若原凭证已不存在（被删、从没写过），这条红冲
   就是凭空冲掉一笔钱。结算侧在 ADR 0095 用「批次要认领这张冲红凭证」堵住了同类问题，业务侧没有对应检查。

还有一个技术前提值得写下来：**人工补账凭证的单号不能再用 `substring` 剥**。ADR 0128 让同一单可以有多张
补账凭证（`JE-MANUAL-PO-1#2`），`substring` 会得到 `PO-1#2` 这个假单号，join 必然落空 → 全部误报成孤儿。
这是 ADR 0128 已经踩过一次的坑，孤儿扫描不能再踩。

## 决策

### 1. 人工补账支以 `subject_no` 为单号，不看凭证号

新增一支：

```sql
FROM journal_entry je
LEFT JOIN payment_order po ON po.id = je.subject_no
LEFT JOIN refund_order  ro ON ro.id = je.subject_no
WHERE je.entry_no LIKE 'JE-MANUAL-%' AND po.id IS NULL AND ro.id IS NULL
```

- 单号取 `COALESCE(subject_no, split_part(substring(entry_no FROM <offset>), '#', 1))`：正常情况下列里有值；
  迁移期漏填或手工导入时回落到凭证号并剥掉 `#n`，**不静默跳过**——漏报比误报更难发现。
- 两边都 join 而不是按单号前缀猜类型：ADR 0125 已经明确「单号格式不是类型的事实来源」，人工凭证的单号
  可能是支付单也可能是退款单。
- 按 `subject_no` 分组，一单一条：同一单的三张补账凭证（`#2`、`#3`）合并成一行，借方合计求和、时间取最新。
  按凭证号分组会让同一笔钱在巡检页刷出三行，处置动作却只有一个。

### 2. 红冲支只判「原凭证在不在」

```sql
FROM journal_entry je
LEFT JOIN journal_entry orig ON orig.entry_no = substring(je.entry_no FROM <reversalOffset>)
WHERE je.entry_no LIKE 'JE-REVERSAL-%' AND orig.entry_no IS NULL
```

- `order_id` 就是被冲的原凭证号（`JE-MANUAL-PO-1` 这种形态），不是业务单号。
- **不继承原凭证的孤儿判定**：原凭证若是孤儿，第 1 支或 ADR 0089 的支付/退款支已经报过；红冲是它的镜像，
  再报一次会让同一件事在页面上出现两条，运营得自己判断要不要处理两次。
- 结算冲红（`JE-UNSETTLE-`）不走这支，仍由 ADR 0095 的「批次认领」口径覆盖。

### 3. `order_type` 新增 `MANUAL` 与 `REVERSAL`，不新增 `LedgerIntegrityIssue` 枚举值

孤儿仍然是 `ORPHAN_ENTRY`，处置动作完全一样（查这笔钱从哪来、该不该存在）。新增两个 issue 值只会让
`byIssue` 从 6 项变 8 项、指标 tag 翻倍，却不改变任何动作。类型信息落在 `order_type` 上，前端标签区分。

孤儿行本来就不渲染跳转链接（ADR 0089 决策 7：业务单不存在，跳详情必然 404），所以新增两个类型不需要
新路由。`JE-REVERSAL-` 的 `order_id` 是凭证号更不可能有详情页。

### 4. `checkedPayments` / `checkedRefunds` / `checkedSettlements` 不变

这三个数是「逐笔链从单据侧扫了多少张单」。孤儿是反向扫描，单位是凭证而不是单据，掺进去会让
`scanned` 的含义漂移；它自己的量由 `findings` 与 `byIssue` 表达。

`checkedEntries` 相反必须跟着改：它是孤儿扫描**看过的凭证条数**（ADR 0089 决策 5），新增两支扫的也是凭证，
漏计会让页面少报覆盖面。计数并入同一个 `COUNT(*) FILTER`，参数与扫描共用。

## 被推翻的既有结论

无。ADR 0089 只规定了「孤儿 = 凭证指向的业务单不存在」这一判据与 `ORPHAN_ENTRY` 的语义，本条是在同一判据下
补齐凭证前缀覆盖面，不改判据、不改处置、不改枚举顺序。

## 后果

- 补账凭证与红冲凭证也进入反向扫描视野：账上凭空多出的钱，哪怕绕过应用写库，也能在巡检页露出来。
- 一轮扫描多两条 `UNION ALL` 分支，两条都以 `entry_no LIKE` 前缀为驱动条件，走 `journal_entry` 主键索引扫描
  （与既有四支同形），量级不变。
- 人工凭证的孤儿行 `expectedAmountMinor` 仍是 0、`actualAmountMinor` 是借方合计，语义与既有孤儿一致
  （「应记 0 表示单据不存在」，ADR 0089 决策 6）。
- 已知限制：按 `subject_no` 归集后，同一单的多张补账凭证只报一行，页面看不到「具体是哪几张凭证」。
  需要下钻时走 `/api/console/ledger/entries/{entryNo}` 或商户净额页，不在巡检行里展开。

## 验证

- `LedgerOrphanManualEntryIntegrationTest`（4 例）：补账指向不存在的单报一条 `MANUAL`；同一单多张补账凭证
  仍只报一条且借方合计求和；补账指向真实支付单不报；无源红冲报 `REVERSAL` 且 `order_id` 是原凭证号。
- 既有 `LedgerIntegrityIntegrationTest` / `LedgerSettlementIntegrityIntegrationTest` /
  `LedgerIntegrityManualEntryIntegrationTest` 全绿，证明四支老口径未被扰动（尤其「结算凭证不误报」）。
- 前端 `LedgerIntegrityView.spec.ts` 补两条标签渲染断言。
