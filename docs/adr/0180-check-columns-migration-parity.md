# ADR 0180：CHECK_COLUMNS 必须与迁移双向对齐，解析器不得依赖这张词表

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M132
- 相关：ADR 0175（枚举列的值域从 status 扩到全部带 CHECK 的列）、ADR 0178（白名单必须给出取值域
  来源）、ADR 0179（列守卫的枚举名必须能对上状态域）、ADR 0165（校验脚本的空真）

## 背景

`check_column_domains.CHECK_COLUMNS` 是 10 个列名的集合：`status`、`kind`、`direction`、
`period_unit`、`invoice_kind`、`diff_type`、`conclusion`、`role`、`target_type`、`batch_status`。
它是整个脚本的**输入**：解析器用 `if col not in CHECK_COLUMNS: continue` 过滤，`COLUMN_ALT`
由它拼出来，`COLUMN_DEF` / `ALTER_ADD_COLUMN` 再从 `COLUMN_ALT` 派生。于是「漏收一列」不是
「少守一点」，而是这一列在脚本里完全不存在：

- `live` 里没有它 → R1 的定义侧看不到；
- `has_column` 里没有它 → R1b 的缺约束侧也看不到；
- 词表本身只靠模块 docstring 一句「新增带 IN 约束的列必须加进来」维护，没有人检查。

这个形状有个隐蔽之处：**漏收「已登记列」并不会静默**。`conclusion` 从词表删掉后，
`NO_ENUM` 里的 `("manual_review", "conclusion")` 会因为「迁移里找不到 CHECK 约束」被 R6 报出来，
`ManualReviewConclusion` 域也会因为读不到 CHECK 而拒绝退化成空域（ADR 0176 加的守卫）。
被间接抓住的是「已经有域或白名单的人」。

真正静默的是**全新列**：有人新增一列 `xx_kind VARCHAR(16)` 并写了 `CHECK (xx_kind IN (...))`，
只加迁移、没加词表。这一列既不在 `live`（被过滤）、也不在 `has_column`（`COLUMN_DEF` 派生自词表），
于是它不存在于脚本的任何一侧，R1 / R1b / R2 全部不涉及它，**脚本原地全绿**。实测确认：
同样的临时迁移，旧解析器 `[OK]`，新解析器报 `probe_kind` 不在词表。

## 决策

### 一、解析器不再依赖词表

`parse_check_domains()` 去掉两处 `if col not in CHECK_COLUMNS: continue`，返回迁移里**全部**
带 `CHECK (col IN (...))` 与 `col IS NULL OR col IN (...)` 的 (表, 列) 有效域。词表退化为
「关注范围」——它决定哪些列进入枚举/白名单比对，不再决定哪些列能被看见。

`main()` 里切分：

```python
all_domains, has_column = parse_check_domains()
declared = {col for (_table, col) in all_domains}
domains = {key: values for key, values in all_domains.items() if key[1] in CHECK_COLUMNS}
```

`has_column` 保持由 `COLUMN_DEF`（派生自词表）产出，语义仍为「关注列有定义但可能没约束」，
R1b 的判定范围不变。

### 二、R8 双向对账

- **漏收（stray）**：`declared - CHECK_COLUMNS` 非空 → 每个列名一条
  「迁移里有列 X 带 CHECK 值域，但不在 CHECK_COLUMNS 里：R1 会静默跳过它」；
- **僵尸（zombie）**：`CHECK_COLUMNS - all_columns()` 的列名非空 → 报「词表条目已失效」。
  只判「迁移里连列定义都没有」；「列存在但 CHECK 被 DROP」交给 R1b（它按 `has_column` 报
  「有列定义但没有任何 CHECK」），两条不重复。

R8 必须在 `MIN_DOMAINS` / `MIN_ENUM_DOMAINS` 这些防空真检查**之前**返回：DETECT 到的 stray
列会被从 `domains` 里切掉，如果先让下限检查跑，它会以「脚本读错了结构」（exit 2）退出，
把 R8 的真错盖成假错——这与 ADR 0178 踩过的 `has_column` 假错是同一类问题。

### 三、防空真下限

`MIN_CHECK_COLUMN_NAMES = 8`：迁移里解析出的带 CHECK 列名数不足这个数，说明解析器读空了
（或这条正则被改坏），不许以 `[OK]` 退出。现状 10。

## 实现

`scripts/check_column_domains.py`：

- `parse_check_domains()` 去掉两处列过滤，docstring 说明「返回全部」与理由；
- `main()` 开头新增 R8 段（stray / zombie / 下限），并在此后切分出 `domains`；
- 新增 `MIN_CHECK_COLUMN_NAMES = 8`；
- 模块 docstring 增加第 6 条规则说明。

`docs/adr/index.md` 追加 0180 行。

## 取舍

**为什么不让 `COLUMN_DEF` 也脱离词表。** 若 `has_column` 收全部 VARCHAR 列，R1b 会要求
每一个 VARCHAR 列都写 CHECK 或进 `NO_CHECK`——业务上大部分列（`order_no`、`customer_id`、
`created_by`）本来就没有枚举语义，这条检查会变成噪音，随后必然加一张巨大的白名单绕过。
关注范围必须由人来划，脚本的职责是保证「划出来的范围」与「迁移里真实带 CHECK 的列」一致。

**为什么 R8 用列名而不是 (表, 列) 对。** `CHECK_COLUMNS` 的语义就是列名级（`direction` 在
两张表里取值不同、但都是「受关注的枚举列」）。R1 的 (表, 列) 粒度校验留在 `ENUM_BY_COLUMN`
与 `domains` 那一层，两者不混。

**已知限制。** ① 不在词表、也不带 CHECK 的新列仍无人管——但它没有值域口径，任何一侧都
不该指望它；② R8 只保证词表与迁移对齐，判不了「这一列该不该被关注」（例如把 `amount_minor`
加进词表会通过 R8，随后因没有 CHECK 被 R1b 报出来，但那是另一层的错）；③ 词表仍是手写的，
R8 把它从「靠记忆维护」变成「漏了立刻红」，没有把它变成自动派生。

## 反向验证

五段突变 + 两段对照，脚本在 `/tmp/m132_rv.py` 与 `/tmp/m132_rv2.py`：

1. 从词表删掉真实列 `conclusion` → R8 stray 报红；
2. 词表加一个不存在的列 `fake_kind` → R8 zombie 报红；
3. 删 `conclusion` 同时加 `ghost_col` → 两条都报，`共 2 处缺口`；
4. `MIN_CHECK_COLUMN_NAMES` 调成 99 → exit 2「脚本读错了结构」；
5. **对照**：把旧的两处 `continue` 加回解析器，再删词表里的 `conclusion` → 被 R6 与状态域守卫
   间接抓住（说明漏收已登记列并不静默）；
6. 用临时迁移 `V99__tmp_probe.sql` 新增 `probe_shadow.probe_kind` 带 CHECK、不加词表 →
   新解析器报红；
7. **对照**：同一临时迁移 + 旧解析器 → `[OK]`（这就是 R8 要堵的静默）。

恢复后 `[OK] 29 组 (表, 列) 有 CHECK 值域……`，与改动前逐字一致——说明本轮没有改变任何
既有判定，只是把「词表漏收」这条通道堵上。
