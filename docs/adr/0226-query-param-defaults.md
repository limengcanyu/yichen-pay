# ADR 0226：契约 query 参数的默认值必须与后端 `@RequestParam(defaultValue)` 一致

## 背景

ADR 0159 的 `check_contract_query_params.py` 守住了 query 参数的**名字**与 `required`，但从没比对
`docs/openapi.yaml` 里的 `schema.default` 与后端 `@RequestParam(defaultValue = "...")`。两边各写一份
默认值，任一单方面改动都不会让任何构建失败：

- 契约把 `size` 默认值改成 50，后端仍是 20：SDK / 第三方按契约估算每页条数，实际每页只回 20 条；
- 后端把 `limit` 默认值从 200 改成 100，契约仍承诺 200：调用方不传 `limit` 时拿到的不是文档说的数；
- 后端有 `defaultValue` 而契约没写 `default`：接入方不知道可以不传，也不清楚不传会得到什么；
- 契约写了 `default` 而后端没有默认值：不传即 400，契约却告诉调用方可省略。

M159 只判「有没有 defaultValue」（有无默认值影响 `required`），不判默认值本身是几。

## 决策

新增第 69 个校验脚本 `scripts/check_query_param_defaults.py`（纯标准库，只读），复用
`check_contract_query_params.py` 的路径规范化与 `@RequestParam` 解析（ADR 0159 同口径）：

- **R1 契约 → 后端**：契约里每个带 `schema.default` 的 query 参数，后端同操作同参数必须有
  `@RequestParam(defaultValue = "...")`，且两值相等；
- **R2 后端 → 契约**：后端每个带 `defaultValue` 的 query 参数，契约必须写 `schema.default` 且相等；
- **R3 操作与参数存在性**：契约 query 参数与后端 `@RequestParam` 集合双向一致，缺失即报；
- **R4 自证下限（ADR 0165）**：契约 query 参数 ≥ 100、带 query 参数的操作 ≥ 35、默认值配对 ≥ 35；
  解析退化 / 重复 operation 键 / 不支持的默认值类型 / 低于下限退出码 2，默认值不一致退出码 1。

默认值按标量归一化成字符串比较（布尔转 `true` / `false`，数值与字符串转 `str`）；契约 `default`
缺失与后端无 `defaultValue` 等价，双方都无默认值不算不一致。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| query 参数（契约与后端并集） | 119 个 |
| 带 query 参数的操作 | 43 个 |
| 双方都有的默认值配对 | 41 处 |
| 不一致项 | 0 处 |

## 反向验证

`/tmp/m178_rev.py`，16 段变异 + 基线绿 + 复位后绿（18/18）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 契约 payments `size` 默认 20→25 | exit 1 |
| V2 | 契约 ledger-integrity `limit` 默认 200→100 | exit 1 |
| V3 | 后端 payments `size` 默认 20→25 | exit 1 |
| V4 | 后端 ledgerIntegrity 默认 200→100 | exit 1 |
| V5 | 契约删 payments `page` default | exit 1 |
| V6 | 后端删 payments `page` defaultValue | exit 1 |
| V7 | 契约给 `status` 加 default | exit 1 |
| V8 | 后端给 `status` 加 defaultValue | exit 1 |
| V9 | 契约把 payments `size` 改名 | exit 1 |
| V10 | 后端把 payments `page` 改名 | exit 1 |
| V11 | 契约重复 payments `page` 参数 | exit 2 |
| V12 | 契约默认值非标量 `[20]` | exit 2 |
| V13 | openapi 空 paths | exit 2 |
| V14 | `MIN_PARAMS` 抬高 | exit 2 |
| V15 | `MIN_OPS` 抬高 | exit 2 |
| V16 | `MIN_DEFAULTS` 抬高 | exit 2 |

## 关键取舍

- **复用 ADR 0159 的解析器**：路径规范化（`{x}` 抹平）、`@RequestParam` 属性括号平衡与注解跳过都复用
  `check_contract_query_params.py`，避免另写一套在两种注解写法上分叉；
- **覆盖所有 query 参数而非只看带默认值的**：R3 让「一侧多出 / 少掉参数」也能被本脚本报出，不依赖
  M159 的存在性检查才不静默；
- **默认值按字符串比较**：当前 41 处全是整型；布尔与字符串同样支持，契约 `type: integer` 的写法
  不必在脚本里重复推导 Java 类型；
- **重复 key 判解析退化**：契约同一操作重复声明同名 query 参数、后端同一操作出现同名 `@RequestParam`，
  都退出码 2 而不是后写覆盖前写。

## 已知限制

- 只覆盖 query 参数（`in: query`）与 `@RequestParam` 的 `defaultValue`；body 字段的 `default`、header /
  cookie 参数不在本期范围；
- 不校验契约 `schema.type` 与 Java 参数类型（M159 明确不比类型），也不校验默认值落在 `minimum` /
  `maximum` 区间内（区间由 ADR 0189 的 `check_query_ranges.py` 守）；
- 只识别 `@RequestParam(defaultValue = "...")` 的字符串字面量写法，引用常量表达式的默认值会解析不到
  默认值并归入「契约有 default 后端无 defaultValue」而报红（当前无此写法）。

## 影响

- 新增第 69 个脚本 `scripts/check_query_param_defaults.py`，接进 CI 的 `console` job
  （紧随 `check_contract_query_params.py`）；
- `docs/operations.md` 新增本节说明并同步脚本总数 68 → 69、分布 `docs` 32 + `console` 37、
  序号 26–69；ci.yml 注释 68 → 69；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。
