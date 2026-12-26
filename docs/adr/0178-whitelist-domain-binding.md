# ADR 0178：白名单必须给出取值域来源，域绑定的列必须被列守卫看见

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M130
- 相关：ADR 0177（契约枚举溯源到状态域、白名单不得是伪装的自定义）、ADR 0175（枚举列的值域从
  status 扩到全部带 CHECK 的列）、ADR 0176（字面量状态域的取值必须显式声明）、ADR 0174（状态列以
  建表 CHECK 为单一来源）、ADR 0165（校验脚本的空真）

## 背景

M129 清掉了 `check_enum_sources` 里「只写一句理由就放行」的 `contract` 白名单之后，同一形状的问题
在 `check_column_domains` 里还剩两处，而且它们互相看不见对方：

**缺口一：`NO_ENUM` 与 `NO_CHECK` 的值是自由文本。**
两本白名单的准入条件都只是「(表, 列) 在迁移里存在」，值是一句话。于是「这一列有 CHECK 但没有枚举」
和「这一列有枚举但没有 CHECK」都靠一句人话通过，没有任何东西检查这句话是否成立。

**缺口二：域与列守卫各说各话。**
M129 新建了 6 个读建表 CHECK 的状态域（`UserRole`、`ManualReviewConclusion`、`ManualReviewTargetType`、
`OutboxStatus`、`MerchantStatus`、`ReconBatchStatus`），它们读的正是 `check_column_domains` 守的那几列。
两边的取值集合必然相等（域就是从 CHECK 读的），但没有一处比对：域的 `check:` 写错一个列名，
`check_status_labels` 会读到另一列的 CHECK 照样通过，而 `check_column_domains` 完全不知道有人在读它。

**缺口三：域可以声明一个列守卫根本不认识的列。**
M129 给 `OutboxAggregateType` 加了 `column` 绑定 `("outbox_event", "aggregate_type")`。这一列不在
`CHECK_COLUMNS` 里，也不在 `ENUM_BY_COLUMN` 里，`check_column_domains` 连它是「枚举列」都不认为——
于是域守着它、列守卫却看不见它。ADR 0177 的「已知限制」写的就是这一条：`aggregate_type` 无 CHECK、
尚未登记进 NO_CHECK。

还有一处解析缺陷让它更难被发现：`has_column` 只收 `CHECK_COLUMNS` / `ENUM_BY_COLUMN` 里登记过的
列名，用它判「域绑定的列是否存在」时，`aggregate_type` 会被判成「迁移里找不到这一列」——报的是
**假错**，而真错（列守卫看不见它）反而被这条假错盖住。

## 决策

### 一、两本白名单的值必须是 `domain:<域名>` 或 `free:<理由>`

```python
NO_ENUM = {
    ("app_user", "role"): "domain:UserRole",
    ("settlement_statement", "batch_status"): "free:CONFIRMED/SETTLED/REVERSED 由结算批次状态抄写……",
}
NO_CHECK = {
    ("channel_statement", "status"): "free:状态原样来自渠道账单……",
    ("outbox_event", "aggregate_type"): "domain:OutboxAggregateType",
}
```

- `domain:Xxx`：这一列的值域由状态域 `Xxx` 承载。域必须存在、必须绑定**同一列**；有 CHECK 时域与
  CHECK 的集合还要相等。
- `free:<理由>`：真的没有域承载。但反过来要校验「该列确实没有域绑定」——一旦有人给这列建了域，
  这一行必须改成 `domain:`，否则说明域存在却没接上（与 ADR 0177 的 R5 同一逻辑）。

改完的结果：`NO_ENUM` 10 条里 6 条变成 `domain:`（正好是 M129 那 6 个 check 域），4 条保留 `free:`
（`settlement_month_statement_item.direction`、`settlement_statement.batch_status`、
`settlement_month_statement_item.batch_status`、`merchant_api_key.status`）；`NO_CHECK` 2 条，
1 条 `free:`（渠道流水状态）、1 条 `domain:OutboxAggregateType`（新增覆盖）。合计 7 处指向域。

### 二、域绑定的列与列守卫必须双向可见

- 域声明了 `column`（`explicit`）或 `check`（读 CHECK 的列）→ 该列必须在迁移里真实存在；
- 该列必须出现在列守卫的某本登记里（`domains` / `ENUM_BY_COLUMN` / `NO_ENUM` / `NO_CHECK` /
  `FREE_DOMAIN`），否则报「域守着它，列守卫却不认它」。

这一条把 `outbox_event.aggregate_type` 逼进 `NO_CHECK` 并指向 `OutboxAggregateType`，两边从此互相
咬合：域读什么、列守卫认什么，是同一份声明。

### 三、新增全列解析 `all_columns()`，把「列不存在」与「列没人认」分开报

`has_column` 是「关注列出现过的」集合，不是「存在的列」。新增 `all_columns()` 解析所有建表与
`ALTER TABLE ... ADD`，不限于关注列。它踩到一个解析坑：`statements()` 会把整条语句压成一行，
所以列名不能用行首锚点匹配，必须按顶层逗号切段后逐段取（`split_top_level`）。

两类错误现在分开报：

- `域绑定 X.Y，但迁移里找不到这一列` —— 列真的不存在；
- `域绑定 X.Y，但列守卫完全看不到这一列` —— 列存在，但没人守它。

## 结果

- `check_status_labels` 新增 `domain_columns()`（域 → 列绑定）与 `explicit` 域的 `column` 字段；
  `OutboxAggregateType` 绑定 `outbox_event.aggregate_type`；
- `check_column_domains` 新增 R6 与 `MIN_DOMAIN_BOUND = 7`，`NO_ENUM` 6 条 / `NO_CHECK` 1 条改
  `domain:`，`NO_CHECK` 新增 1 条，4 条保留 `free:` 且受「该列不得有域」反查；
- 输出：`29 组 (表, 列) 有 CHECK 值域：19 组与后端枚举相等，10 组无枚举进白名单，2 列允许裸列、
  1 列自由取值；其中 7 处白名单指向状态域、7 个状态域绑定到真实列且被列守卫看见`；
- 七段反向验证全红且各自独立：白名单条目退回裸自由文本、指向不存在的域、域绑定到别的列、
  有域承载的列写成 free、域绑定到不存在的列、域绑定的列不在任何白名单里、domain 指向数低于下限；
  恢复后回绿。

## 踩到的坑

**反向验证的「恢复后仍报错」是字节码缓存，不是真错。** 沙箱设了
`sys.pycache_prefix = …/sandbox_runtime/.cache/python/pyc-cache`，`.pyc` 不看 `__pycache__` 而看那里。
改坏文件 → 跑一轮（生成 pyc）→ 恢复文件，两次写入在同一秒内且文件 size 相同，Python 判为同一版本
继续用旧 pyc，于是「明明已经改回去了却还在报 `aggregate_kind`」。排查时先后怀疑了模块重名、DOMAINS
重复条目、文件系统缓存，最后靠 `python3 -c "import sys; print(sys.pycache_prefix)"` 定位。此后反向
验证脚本每段前后都清 pyc，并以 `PYTHONDONTWRITEBYTECODE=1` 运行。

## 已知限制

- `free:` 的校验只能反查「该列有没有域绑定」，不能判断理由写得对不对（无法自动判定）。它的作用是把
  「有没有来源」变成可执行检查，而不是把「理由质量」变成可执行检查。
- `all_columns()` 只认常见类型关键字（`VARCHAR` / `TEXT` / `INT` / `TIMESTAMPTZ` 等）。新增别的类型
  时列会漏解析，表现为「域绑定的列不存在」——这是保守方向的错（会红），不是静默通过。
- 域绑定的列目前只覆盖「有 CHECK」或「显式声明 column」的域；`AgingBucket`（查询投影）、
  `MonthCoverageStatus` / `MonthDriftStatus` / `MonthBatchOutcome`（计算结论）不落在任何列上，
  没有绑定，也就不在这条闭环里。
