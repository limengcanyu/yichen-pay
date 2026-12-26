# ADR 0175：枚举列的值域从 `status` 扩到全部带 CHECK 的列

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M127
- 相关：ADR 0174（状态列以建表 CHECK 为单一来源，本轮取代其脚本与映射键）、ADR 0169（差异类型收敛成枚举）、
  ADR 0165（空真约束）、ADR 0121（契约侧的枚举子集必须写明理由）

## 背景

ADR 0174 建立的守卫只认一个列名：`status`。迁移里以 `CHECK (col IN (...))` 上锁的列其实有 10 个，
`status` 之外还有 9 个：

| 列 | 表 | 值域 | 后端来源 |
|---|---|---|---|
| `kind` | `recon_item` / `settlement_item` / `settlement_statement_item` | PAYMENT / REFUND | `SettlementBatch.ItemKind` |
| `kind` | `channel_statement` | **无 CHECK** | `ChannelStatementPort.Kind` |
| `direction` | `journal_line` | DEBIT / CREDIT | `LedgerPort.Direction` |
| `direction` | `settlement_month_statement_item` | SETTLE / REVERSE | 无枚举 |
| `period_unit` | `plan` / `subscription` | DAY / MONTH | `PeriodUnit` |
| `invoice_kind` | `invoice` | PERIOD / PRORATION | `InvoiceKind` |
| `diff_type` | `recon_item` | 5 个差异分类 | `ReconciliationDiffType` |
| `diff_type` | `recon_diff_ticket` | **无 CHECK** | `ReconciliationDiffType`（抄写） |
| `conclusion` | `manual_review` | 4 个结案结论 | `ManualReviewConclusions` 常量 |
| `role` | `app_user` | PLATFORM_ADMIN / MERCHANT_USER | Spring Security 字符串 |
| `target_type` | `manual_review` | PAYMENT / REFUND | 无枚举 |
| `batch_status` | `settlement_statement` | CONFIRMED / SETTLED / REVERSED | 无枚举 |
| `batch_status` | `settlement_month_statement_item` | **无 CHECK** | 结算批次状态快照 |

这些列与 `status` 有完全相同的结构问题，却没有一条自动核对：

### 缺口一：列名不是键，按表挂枚举会在扩列时立刻错配

ADR 0174 的映射是「表 → 枚举」。这个键在只有 `status` 时成立，一旦扩列就撞两处同名不同域：

- `direction` 在 `journal_line` 是 DEBIT / CREDIT（借贷记账方向），在 `settlement_month_statement_item`
  是 SETTLE / REVERSE（月报行是出账还是冲红）。同名，语义无关，取值不重叠。
- `target_type` 在 `manual_review` 是 PAYMENT / REFUND（人工结案对象是支付单还是退款单），
  在 `audit_log` 是任意资源名（20 处引用里有 `RECON_TICKET` 这种 `manual_review.target_type`
  永远不该出现的取值）。后者根本没有 CHECK，也不该有——新增资源就会新增取值。

也就是说：扩列的动作本身会验证键的设计，而这个键现在是错的。

### 缺口二：三列有枚举语义却一条 CHECK 都没有

`channel_statement.kind`、`recon_diff_ticket.diff_type`、`settlement_month_statement_item.batch_status`
都有唯一的本地写入点、明确的值域，却没有约束：

- `channel_statement.kind`：写入点是 `JdbcChannelStatementRepository` 的 `record.kind().name()`，
  只有 `ChannelStatementPort.Kind` 的两个取值；但 `(provider, kind, biz_no)` 是唯一键，
  写进第三个值会多出一条永远匹配不上的流水，对账时变成 `CHANNEL_ONLY`；
- `recon_diff_ticket.diff_type`：建工单时从对账明细抄写。抄错一个字母，工单照建，
  但按 `diff_type = 'AMOUNT_MISMATCH'` 统计的差异面板查不到它；
- `settlement_month_statement_item.batch_status`：月报行的批次状态快照，拼错就会让月报与
  批次台账对不上，而两侧都是「已出账、钱没错」，只有报表数字不合。

### 缺口三：`journal_line.direction` 的 40 处字面量无人比对

方向写反不会报错：105 处借贷合计、商户余额、账本能平衡性巡检都按 `direction = 'DEBIT'` /
`'CREDIT'` 过滤。把某处写成 `'SETTLE'`（另一个同名域的取值），SQL 仍然合法、仍然能跑，
只是那一项恒 0。这类错误在 ADR 0174 的脚本里完全看不见。

## 决策

### 1. V39 给三列补 CHECK

```sql
ALTER TABLE channel_statement
    ADD CONSTRAINT ck_channel_statement_kind
        CHECK (kind IN ('PAYMENT', 'REFUND'));

ALTER TABLE recon_diff_ticket
    ADD CONSTRAINT ck_recon_ticket_diff
        CHECK (diff_type IN ('MATCHED', 'LOCAL_ONLY', 'CHANNEL_ONLY', 'AMOUNT_MISMATCH', 'STATUS_MISMATCH'));

ALTER TABLE settlement_month_statement_item
    ADD CONSTRAINT ck_settlement_month_statement_item_batch_status
        CHECK (batch_status IN ('SETTLED', 'REVERSED'));
```

月报行取 `(SETTLED, REVERSED)` 而不是结算批次的五态：`SettlementMonthlyQuery` 只取
`settled_at` / `reversed_at` 落在当月内的批次，DRAFT / CONFIRMED / VOID 没有出账时间，
进不了月报。这是运行时子集，宁可窄一点——宽了等于放行永远不该出现的那三种。

同样不用 `NOT VALID`：历史脏值应当让迁移失败。

### 2. 脚本改名为 `check_column_domains.py`，域键改成 `(表, 列)`

原 `check_status_literals.py` 删除。改名不是重命名文件那么简单——它现在管的不再是 `status`，
继续叫原名就是「名字与语义不一致」，而这正是 M92 之后这一族治理要消灭的东西。

域键从 `table` 改成 `(table, column)`，直接解决缺口一：

```python
ENUM_BY_COLUMN = {
    ("payment_order", "status"): "PaymentStatus",
    ...
    ("journal_line", "direction"): "Direction",
    ("recon_item", "diff_type"): "ReconciliationDiffType",
    ("recon_item", "kind"): "ItemKind",
    ("channel_statement", "kind"): "Kind",
    ...
}
```

枚举按**短名**引用（`Direction`、`ItemKind` 都是嵌套枚举），因此短名必须唯一——但只对
被映射引用的名字要求唯一。仓库里还有 `Outcome` 这种两个 Job 各自私有的内部枚举，同名无妨。

### 3. 三条规则

**R1 定义侧**：按 Flyway 版本顺序解析每个 `(表, 列)` 的有效域。支持四种形态：

- `CREATE TABLE` 内联 `CONSTRAINT ck_x CHECK (col IN (...))`；
- `ALTER TABLE ... ADD CONSTRAINT ck_x CHECK (col IN (...))`；
- 可空列写法 `CHECK (col IS NULL OR col IN (...))`（V22 的 `plan.period_unit` / `subscription.period_unit`）；
- `ALTER TABLE ... DROP CONSTRAINT ck_x` —— 约束名不含列名，必须按建约束时记下的
  「约束名 → (表, 列)」反查清空。

有枚举的域要求与枚举常量集合**双向相等**；无枚举的进 `NO_ENUM` 白名单，每条写理由。

**R1b 缺约束侧**：有枚举列的定义却没有任何 CHECK 的表，必须进 `NO_CHECK` 白名单并写清
「为什么允许裸列」。这条防的是「新表加列忘了写约束」——缺口二的三个列正是这条规则第一次
运行时报出来的。当前 `NO_CHECK` 只有一条：`channel_statement.status`（状态原样来自渠道账单）。

**R2 引用侧**：所有关注列的 `alias.col = 'X'` / `alias.col IN (...)` / 无别名写法，取值必须落在
该 `(表, 列)` 的域内。作用域沿用 ADR 0174 的三层收法。

### 4. 解析不到的作用域必须逐条登记，不静默跳过

缺口一里 `direction` 的两处引用（`t.direction`、`e.direction`）落在 CTE 与派生表上，都不是真实表。
ADR 0174 的教训是「查不到就跳过」等于没有检查，因此本轮把「不是表」的三种情形显式登记：

- **CTE 名**：`WITH tagged AS (...)` 之后 `FROM tagged t`，脚本会把 `tagged` 当成表名解析出来，
  于是走到「域为空」分支而不是「别名解析失败」分支。两个分支查同一张 `NON_TABLE_SCOPE` 登记表；
- **派生表别名**：`FROM (<union>) e`，`e` 本身不是任何表；
- **聚合投影伪列**：`CASE … END AS kind` 算出来的归类标签（`SETTLE` / `UNSETTLE` /
  `MANUAL` / `MANUAL_REVERSAL`），取值是查询自己定义的，不来自任何表的列。

登记条目必须命中，命中不到算失效——和白名单、豁免清单同一套规矩。

### 5. 防空真

`(表, 列) 域 ≥ 22`、`有枚举的域 ≥ 14`、`枚举数 ≥ 8`、`字面量处数 ≥ 150`、未解析处数必须为 0。

实测：29 组域、19 组有枚举、178 处字面量、16 处登记命中、0 处未解析。

### 6. 不做的事

- **不做 CTE 投影解析**：`tagged.direction` 的真实归属是 CTE 体内 `jl.direction`，正确解法是
  按投影列追踪到 `journal_line`。这需要在 CTE 体内再做一次别名解析，本仓在 ADR 0174 已经证明
  这层解析容易错配；先登记、人工确认，价值已经覆盖（那两处取值 `CREDIT`、`SETTLE` 都在各自
  真实表的域内）。
- **不给 `audit_log.target_type` 补 CHECK**：它的取值域由 `AuditAction` 的动作-资源配对表决定，
  已有 ADR 0171/0173 的 `check_audit_actions` 守着；补 CHECK 反而会让「新增资源」必须改迁移。
  它登记在 `FREE_DOMAIN`，语义是「列名像枚举，但取值域由别的机制守」。
- **不把 `manual_review.conclusion` 的常量类当枚举解析**：`ManualReviewConclusions` 是 `final`
  类的字符串常量，解析它要另写一套常量类读取逻辑，收益是 4 个取值。留白名单。

## 影响

- 迁移：新增 `V39__add_enum_column_checks.sql`（纯 DDL，不动数据）。
- 脚本：`scripts/check_status_literals.py` 删除，新增 `scripts/check_column_domains.py`；
  CI 的 docs job 改成调用新脚本（调用次数不变，仍 25 个）。
- Java：不需要改动（178 处字面量当前全部合法，由新脚本首次运行证明）。
- 契约、前端、观测栈、文档站：不改动。

## 已知限制

- **CTE 与派生表里的引用靠登记，不靠解析**。5 条登记覆盖 5 个作用域；新增一个 CTE 里引用
  `direction` 时，脚本会报「域为空且未登记」，逼人补登记——它不会自己算对。
- **只认 `= 'X'` 与 `IN (...)`**。`LIKE 'X%'`、`:param` 绑定、Java 里拼字符串都扫不到。
- **列名白名单是显式的**：`CHECK_COLUMNS` 里没有的列不会被解析，即使它在迁移里带了
  `CHECK (col IN (...))`。这是刻意的——自动发现全部 IN 约束会把 `ck_*_amount > 0` 这类
  非枚举约束混进来；代价是新增枚举列必须手动加一行。
- **只比对取值集合，不比对语义**。`journal_line.direction = 'DEBIT'` 写成 `'CREDIT'` 是合法值，
  脚本看不出来；借贷方向正确性仍由账本借贷平衡不变量（ADR 0051 一族）与巡检守。
- **不校验 Java 枚举的 `name()` 与 DB 存储值是否同形**。当前全部枚举都是「`name()` 直接入库」，
  但仍然只是约定；某天加 `@JsonValue` 或自定义 `code()` 时这条限制才会显形。
