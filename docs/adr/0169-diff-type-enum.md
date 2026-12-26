# ADR 0169：差异类型收敛成枚举，契约子集必须写明理由

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M121
- 相关：ADR 0168（枚举溯源）、ADR 0079（重跑对比）、ADR 0098（结算差异闸门）

## 背景

ADR 0168 给契约里 41 个非状态 `enum` 字段补了 `x-enum-source`，其中 21 处只能标 `contract`——
契约自定义、后端没有单一类型承载。差异类型占了 6 处，是最大的一块：

| 字段 | 取值 |
|---|---|
| `ReconItem.diffType` | 五值（含 `MATCHED`） |
| `RerunDiffChange.fromDiffType` | 四值 + `null` |
| `RerunDiffChange.toDiffType` | 五值 + `null` |
| `ReconTicket.diffType` | 四值（不含 `MATCHED`） |
| `ReconTicketRow.diffType` | 四值 |
| `SettlementBlockerView.diffTypes` | 四值 |

后端现状：`ReconciliationServiceImpl` 里只有一个 `private static final String MATCHED`，其余四个值
是散落的字面量——`"CHANNEL_ONLY"`、`"LOCAL_ONLY"`、`"AMOUNT_MISMATCH"`、`"STATUS_MISMATCH"`；
`ConsoleQueryRepository` 的 SQL 里还有五处 `i.diff_type = '…'` 过滤条件。**这个口径同时被对账页、
差异工单、结算出账闸门三处使用**，改错一个字符串没有任何构建会红：计数查询少一类、工单不生成、
结算闸门放过带差异的批次，全都表现为「数字对不上但没人报错」。

## 决策

### 1. 新增 `core.reconciliation.ReconciliationDiffType`

五个常量，javadoc 写清每类的处置方向：

- `MATCHED`：本地与渠道一致；
- `LOCAL_ONLY`：本地有、渠道无（漏单或渠道未结算）；
- `CHANNEL_ONLY`：渠道有、本地无（漏记，需补单）；
- `AMOUNT_MISMATCH`：金额或币种不符；
- `STATUS_MISMATCH`：金额一致但渠道状态不是成功。

### 2. app 层构造改用枚举，`ReconItem` 仍是 `String`

`ReconciliationServiceImpl.diffType(...)` 返回枚举，三处 `new ReconItem(...)` 传 `.name()`，
`MATCHED` 常量删除、比较改成 `ReconciliationDiffType.MATCHED.name().equals(...)`。

`ReconItem.diffType` 保持 `String`：它是跨层传输与 JSON 响应的形状，改成枚举会牵动契约与前端，
而本期要治的是「口径没有单一来源」，不是换类型。SQL 里的 `'MATCHED'` 也无法改成枚举——那是数据库里
的值。**枚举与 SQL 字面量的一致性由对账集成测试兜**（计数断言会直接暴露某一类查不到），脚本不管这一段。

### 3. 契约改标 `enum:`，合法子集用新属性 `x-enum-subset`

六处全部改标 `x-enum-source: enum:ReconciliationDiffType`。其中四处是**真子集**，都是业务上正确的：

- 工单只记真实差异，`MATCHED` 不会成为工单 → `ReconTicket` / `ReconTicketRow` / `SettlementBlockerView`
  四值；
- 重跑前后对比只列发生变化的组，`fromDiffType` 不可能是 `MATCHED`（相等的组不进来）→ 四值。

子集必须写 `x-enum-subset: <理由>`。这是对 ADR 0168 的补充：**「只开放一部分」是可以的，但必须
在字段旁说明为什么**，不能靠读脚本才知道。

### 4. 脚本新增两段

- `enum:X` 的值集合若小于 X 的常量集合：必须写 `x-enum-subset`，否则报「少了值但没说明」；
- `x-enum-subset` 只在「确实是真子集」时有效，写了却不是子集（或字段根本不存在）报豁免失效。

`REASONS` 删掉差异类型的六条，`contract` 从 21 降到 15，`MIN_CONTRACT` 同步调到 12 留余量——
把下限卡在真实值上，下一期再加一条 contract 就会误报。

## 影响

- 新增 `core/reconciliation/ReconciliationDiffType.java` 与单测（常量集合、`name()` 稳定）；
- `ReconciliationServiceImpl` 少一个字符串常量、四处字面量换枚举；
- 契约六处改标，四处加 `x-enum-subset`；
- `scripts/check_enum_sources.py` 加子集两段、删六条 `REASONS`、`MIN_CONTRACT` 15 → 12；
- `docs/operations.md` 的 ADR 0168 一节补子集写法。

## 已知限制

- SQL 里的 `'MATCHED'` 等仍是字符串：数据库值无法引用 Java 枚举。枚举改名而 SQL 没跟，集成测试
  会红（查不到数据），脚本不单独守这一段。
- `ReconItem.diffType` 仍是 `String`，编译期不保证只塞枚举名——本期只保证构造点收敛到一处。
- 子集理由只校验「写了没有」与「是不是真子集」，不校验理由写得对不对。
- 差异类型之外的其他 `contract` 条目（角色名、审计动作、核对结论等）仍按 ADR 0168 归各自守卫。
