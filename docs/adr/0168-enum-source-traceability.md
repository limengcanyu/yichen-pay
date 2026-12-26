# ADR 0168：契约枚举必须能溯源到取值域（`x-enum-source`）

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M120
- 相关：ADR 0151（字段名）、ADR 0155（前端标签）、ADR 0156（状态域枚举）、ADR 0165（防空真）、ADR 0167（前端联合）

## 背景

`docs/openapi.yaml` 是对外唯一承诺。契约里给字段写 `enum`，就是在告诉 SDK、文档站与第三方
「只有这些取值」。取值域在本仓有四处声明：后端枚举（或后端 SQL 里写死的字面量）、契约 `enum`、
前端字面量联合、前端标签表。守卫现状：

- ADR 0156 守**状态域**：契约里与某个状态域相等或是其真子集的枚举，必须相等或写明豁免。
  它明确写着「与任何精确域都不是真子集：…根本不是状态枚举，交给别的检查，这里不猜」。
- ADR 0167 守前端联合 ↔ 契约 `enum` 的取值集合。
- ADR 0151 守字段名，ADR 0155 守前端标签表。

**「别的检查」当时并不存在。** 契约 61 个带 `enum` 的字段里有 38 个是非状态字段，没有任何守卫。
本期探针抓到三类真实缺口，都是构建全绿、线上失效：

### 缺口一：后端多一个值，契约少一个，前端是对的

`LedgerIntegrityIssue`（`app/console`）有七个常量，其中 `DUPLICATE_ENTRY`（同一笔钱被独立记了
两次，ADR 0130 决策 5）会经 `ConsoleQueryRepository` 返回到响应里，前端 `types.ts` 的联合、
`LedgerIntegrityView` 的标签表与一键红冲按钮都包含它——**只有契约的
`LedgerIntegrityFinding.issue` / `LedgerIntegrityBucket.issue` 停在六个值**。第三方按契约写
`switch`，这个「本应最需要人看的」类型会落到 `default` 分支。

### 缺口二：描述点名了后端枚举，字段却没声明 `enum`

`ChargeRecoverResult.outcome` 的描述写着「回查结论，取 `SettlementOutcome` 的枚举名：SUCCEEDED /
FAILED / STILL_UNKNOWN / …」，`RefundReplayResult.outcome` 同样点名 `RefundReplayOutcome`，
但两个字段都只有一个 `example`。描述里说了几个值，机器读不到——`x-enum-source` 缺失时，
「哪几个值」只活在人写的散文里。

### 缺口三：同源列在契约里被两处投影，一处有 `enum` 一处没有

`AuditLogRow.action` 给了完整的 42 值块状 `enum`；`ReconTicketTimelineEntry.action` 与它同源
（同一张 `audit_log` 的动作名），却什么约束都没有。ADR 0167 的已知限制里已经记过这条。

三种缺口的共同点：**契约里 `enum` 的取值集合，与后端实际会产出的值之间，没有任何机器可读的绑定。**

## 决策

### 1. 用 `x-enum-source` 声明取值域来源

OpenAPI 3.0 允许在 schema 上加 `x-` 扩展关键字。非状态字段的 `enum` 旁边必须写一行来源：

```yaml
        issue:
          type: string
          x-enum-source: enum:LedgerIntegrityIssue
          enum: [MISSING_ENTRY, UNBALANCED_ENTRY, ...]
```

三种取值：

| 写法 | 含义 | 校验方式 |
|---|---|---|
| `enum:<Type>` | 后端 Java 枚举（含嵌套、包私有）或常量类的简单名 | 契约值集合必须**等于**该类型解析出的常量集合 |
| `sql:<列名>` | 后端 SQL 里写死的字符串字面量投影列（`'X' AS col` 或 `CASE … END AS col`） | 契约值集合必须等于后端该别名下出现的字面量集合 |
| `contract` | 契约自定义值域，后端没有单一类型承载 | 必须进脚本的 `REASONS` 白名单，逐条写明理由并指向真正的守卫 |

### 2. 谁负责哪一半

`status` / `batchStatus` / `subscriptionStatus` 这些状态字段沿用 ADR 0156（状态域全集、子集豁免、
required 域必须至少一处完整枚举）。本脚本**跳过**它们，不做第二遍——两个脚本守同一批字段，
改一处口径就得同步两处，正是本项目一直在治的病。

### 3. `contract` 不当作逃生门

`contract` 的 18 处每一处都要在 `REASONS` 里写清「为什么不溯源到 Java 类型」与「那谁在守」：

- `ConsoleUser.role` / `ConsoleUserRow.role`：角色名散在 `hasRole("PLATFORM_ADMIN")` 里，
  三方一致由 ADR 0158 的 `check_console_route_guard.py` 守；
- `AuditLogRow.action` / `ReconTicketTimelineEntry.action`：42 个动作名散在 44 个
  `ConsoleAuditRecorder.record(...)` 调用点，由 ADR 0162 的 `check_audit_actions.py` 守；
- 迁移脚本 `CHECK` 约束产生的值域（`conclusion`）：由迁移的 `CHECK` 与集成测试守；
- SQL `CASE` 生成、后端无 Java 类型承载的（`bucket`、`kind` 里 CASE 那一支、`diffType`）：
  记明生成位置。

命中不到的 `REASONS` 条目报「豁免失效」，与 ADR 0156 的 `EXEMPT` 同一纪律。

### 4. 防空真（ADR 0165）

四个下限：`MIN_FIELDS=30`（非状态 `enum` 字段数）、`MIN_SOURCED=15`（真溯源到后端类型的处数）、
`MIN_CONTRACT=8`（`contract` 处数）、`MIN_ENUMS=25`（后端正则退化检测：解析出的枚举不得少于 25 个）。
任何一段解析器退化到扫不到东西，立刻红。

### 5. 枚举常量解析必须包含最后一个

Java 枚举最后一个常量后面**没有逗号也没有分号**，直接换行接 `}`。本轮探针第一版用
`[A-Z_]+[,;(]` 做分隔符，把 `SettlementOutcome.UNRESOLVABLE`、`RefundReplayOutcome.SKIPPED`、
`ChargeStallReason.RETRY_WAIT`、`LedgerIntegrityIssue.DUPLICATE_ENTRY` 全部漏掉——正是这四个漏值
让缺口看起来「契约多了一个值」。正则必须写成「行首缩进 + 全大写标识符 + 可选分隔符」。

## 影响

- 契约修改 5 处字段、38 处加 `x-enum-source`；
- 新增 `scripts/check_enum_sources.py`，接入 CI 的 console job（需全仓 checkout，与 M119 同）；
- 已修缺口：`issue` 六 → 七值、两个 `outcome` 补 `enum`、`ReconTicketTimelineEntry.action`
  补 42 值 `enum`；
- `docs/operations.md` 增加一节说明口径。

## 已知限制

- **只覆盖非状态字段**。状态域的完整性、子集豁免、required 覆盖归 ADR 0156，本脚本不重复。
- `contract` 的 18 处仍是人工承诺：脚本只保证「登记过、有理由、有人守」，不保证与后端实现同步。
  下一步若无更好办法，就把这些值域收敛成后端常量类再回来标 `enum:`。
- 只比取值集合，不比语义。`PAYMENT / REFUND` 这种两值域在 `kind`、`targetType`、`aggregateType`
  上都出现，各自标来源、各自核对——脚本不判断「这两个字段是不是同一个语义」。
- 不支持带方法体、构造参数的复杂枚举解析（当前无此类枚举，出现再加）。
- 同一字段在多个 schema 里出现时逐个标注，不提供「所有同名一起标」的捷径——ADR 0167 的反向
  验证已经证明同名不同结构必须按 schema 块定位。
