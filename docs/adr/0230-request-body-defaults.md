# ADR 0230：契约请求体字段的默认值必须与后端实际兜底行为一致

## 背景

`docs/openapi.yaml` 的 5 个请求体 schema 里共有 7 处字段级 `default:`：

| 请求体 schema | 字段 | 契约 default |
|---|---|---|
| `UpdateWebhookConfigRequest` | `enabled` | `true` |
| `CreatePlanConsoleRequest` | `periodUnit` / `trialDays` | `DAY` / `14` |
| `GenerateMonthStatementBatchRequest` | `limit` | `500` |
| `CreatePlanRequest` | `periodUnit` / `trialDays` | `DAY` / `14` |
| `MigratePlanPriceConsoleRequest` | `limit` | `200` |

这些 `default` 承诺的是「调用方省略该字段时后端会按这个值处理」。真正决定结果的是后端代码里的兜底
表达式：`request.enabled() == null || request.enabled()`、`periodUnit == null ? "DAY" : periodUnit`、
`command.trialDays() == null ? DEFAULT_TRIAL_DAYS : command.trialDays()`、
`request.limit() == null ? DEFAULT_BATCH_LIMIT : request.limit()`、
`if (limit == null) return DEFAULT_LIMIT;` 以及各自类内 `static final` 常量。

此前没有任何守卫比对契约 `default` 与后端兜底行为：

- 后端把 `DEFAULT_TRIAL_DAYS` 从 14 改成 7，契约仍写 `default: 14`：省略 `trialDays` 的调用方
  以为会拿到 14 天试用，实际拿到 7 天；
- 契约把迁移 `limit` 默认值从 200 改成 100，后端 `requireLimit(null)` 仍返回 `DEFAULT_LIMIT = 200`；
- 后端改写默认 `enabled` 表达式或删掉兜底分支，调用方省略 `enabled` 时行为随之改变，契约原地不动；
- 契约新增一个请求体字段默认值而后端没有对应兜底，或后端兜底改了常量名。

M178 的 `check_query_param_defaults.py` 只覆盖 GET query 参数与 `@RequestParam(defaultValue)`，
并在已知限制里明确「不校验 body `default`」；M181 的 `check_contract_defaults.py` 只校验 `default`
是否满足同一 schema 的自身约束（类型 / 区间 / 枚举 / 长度），不看后端行为。

## 决策

新增第 73 个校验脚本 `scripts/check_request_body_defaults.py`（纯标准库 + PyYAML，只读），以
「显式登记 + 源码证据」的方式把每一处请求体 `default` 锚定到后端兜底表达式：

- **R1 契约与登记表双向一致**：只收集 `paths.*.requestBody.content.application/json.schema` 指向的
  `components.schemas.*.properties.*.default`；每个契约 `default` 必须在登记表有 `(schema, field)`
  对应条目，登记表里的每一项也必须在契约里仍然存在（删字段、加未登记字段、改名都报）；
- **R2 后端兜底表达式存在且唯一**：登记了证据文件与正则，文件里必须恰好命中 1 次（0 次或 2 次都
  判不一致，防止表达式被删或出现两套兜底各说各话）；捕获的兜底值支持标量字面量（`"DAY"` /
  `true` / 整数字面量）或同文件 `static final int|long|String|boolean` 常量，常量解析不到或形状
  不支持归入解析退化（退出码 2）；
- **R3 默认值严格相等 + DTO 字段存在**：契约 `default` 与后端解析出的兜底值按类型严格比较（避免
  Python 里 `True == 1` 误判）；每个带默认值的 schema 名在 main 代码里必须恰好有一个同名 `record`，
  且默认值字段必须是该 record 的组件之一；
- **R4 自证下限（ADR 0165）**：请求体引用操作 ≥ 30（实测 35）、唯一请求体 schema ≥ 25（实测 30）、
  带默认值 schema ≥ 5、契约默认值字段 ≥ 7、已解析证据 ≥ 7、后端证据文件 ≥ 4（实测 5）、DTO
  record ≥ 5；文件缺失 / YAML 解析失败 / 不支持的兜底值形状 / 低于下限退出码 2，默认值不一致或
  证据缺失退出码 1。

## 登记表（首跑实测）

| schema.field | 后端证据文件 | 兜底表达式 / 解析结果 | 契约 |
|---|---|---|---|
| `UpdateWebhookConfigRequest.enabled` | `ConsoleWebhookController.java` | `request.enabled() == null \|\| request.enabled()` → `true` | `true` |
| `CreatePlanConsoleRequest.periodUnit` | `PlanController.java` | `periodUnit == null ? "DAY" : periodUnit` → `"DAY"` | `DAY` |
| `CreatePlanConsoleRequest.trialDays` | `PlanApplicationServiceImpl.java` | `DEFAULT_TRIAL_DAYS` → 常量 `14` | `14` |
| `GenerateMonthStatementBatchRequest.limit` | `ConsoleSettlementMonthStatementController.java` | `DEFAULT_BATCH_LIMIT` → 常量 `500` | `500` |
| `CreatePlanRequest.periodUnit` | `PlanController.java` | `periodUnit == null ? "DAY" : periodUnit` → `"DAY"` | `DAY` |
| `CreatePlanRequest.trialDays` | `PlanApplicationServiceImpl.java` | `DEFAULT_TRIAL_DAYS` → 常量 `14` | `14` |
| `MigratePlanPriceConsoleRequest.limit` | `PlanPriceMigrationServiceImpl.java` | `if (limit == null) return DEFAULT_LIMIT;` → 常量 `200` | `200` |

首跑零既有漂移：7 个默认值 / 5 个 schema / 7 条兜底一致 / 5 个后端文件 / 5 个 DTO record /
35 个请求体操作。

## 反向验证

`/tmp/m182_rev.py`，20 段反向变异（V1–V20）+ 1 段正对照（P1）+ 7 段下限抬高（T1–T7）+ 基线绿
+ 复位后绿（30/30）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | `CreatePlanRequest.periodUnit` 契约 `DAY`→`MONTH` | exit 1 |
| V2 | `CreatePlanConsoleRequest.trialDays` 契约 14→7 | exit 1 |
| V3 | `CreatePlanRequest.trialDays` 契约 14→7 | exit 1 |
| V4 | `UpdateWebhookConfigRequest.enabled` 契约 `true`→`false` | exit 1 |
| V5 | 批量出单 `limit` 契约 500→400 | exit 1 |
| V6 | 迁移 `limit` 契约 200→100 | exit 1 |
| V7 | 后端常量 `DEFAULT_TRIAL_DAYS` 14→7 | exit 1 |
| V8 | 后端 `periodUnit` 兜底字面量 `"DAY"`→`"MONTH"` | exit 1 |
| V9 | 后端常量 `DEFAULT_BATCH_LIMIT` 500→400 | exit 1 |
| V10 | 后端常量 `DEFAULT_LIMIT` 200→100 | exit 1 |
| V11 | 迁移 `return DEFAULT_LIMIT;` 改成 `return MAX_LIMIT;`（解析 1000） | exit 1 |
| V12 | webhook 默认 `enabled` 表达式 `\|\|` 改成 `&&`（模式 0 次命中） | exit 1 |
| V13 | 批量出单 `limit` 兜底表达式整句删除（模式 0 次命中） | exit 1 |
| V14 | 契约删除 `CreatePlanConsoleRequest.trialDays` 的 `default` | exit 1 |
| V15 | 契约新增未登记的请求体默认值字段 `extraLimit` | exit 1 |
| V16 | `CreatePlanRequest` record 改名 | exit 1 |
| V17 | `CreatePlanRequest` record 缺少 `trialDays` 组件 | exit 1 |
| V18 | 后端兜底表达式重复出现（注释里再写一遍，命中 2 处） | exit 1 |
| V19 | 兜底常量改成 `Integer.parseInt("14")`（非标量字面量） | exit 2 |
| V20 | `docs/openapi.yaml` 缺失 | exit 2 |
| P1 | 正对照：契约两处 `trialDays` 与后端常量同步改成 7 | exit 0 |
| T1–T7 | 七项自证下限逐项抬到 999 | exit 2 |

## 关键取舍

- **显式登记而不是全仓猜**：请求体字段到后端兜底没有统一的注解或命名约定（有的在控制器、有的在
  服务实现、有的藏在 `requireLimit` 里），按「文件 + 正则 + 捕获组」显式登记，新增默认值必须补登记，
  不让脚本靠猜测匹配到无关同名表达式；
- **表达式必须唯一命中**：`periodUnit == null ? "DAY" : periodUnit` 这类写法可能在另一处再出现一遍，
  命中 2 次说明「哪一处是真正生效的兜底」不再确定，按不一致处理而不是取第一次匹配；
- **正则应匹配包含兜底字面量的完整模式**：例如 webhook 的 `== null || request.enabled()` 如果被改成
  `&&` 或 `Boolean.TRUE.equals(...)`，模式直接 0 次命中；若只搜 `request.enabled()` 就会误判成仍
  存在；
- **常量解析限定在同一文件**：避免同名 `DEFAULT_LIMIT` 跨类串台；同文件里必须恰好有一个
  `static final` 声明且右值是标量字面量；
- **契约默认值只在 `requestBody` 引用的 schema 里收集**：响应 schema 上的 `default` 不是「调用方
  省略字段」的承诺，不纳入本守卫（仍由 ADR 0229 管自身约束）；内联对象请求体若将来出现带 `default`
  字段会显式按解析退化报出，不静默跳过；
- **DTO record 字段存在性**：防止契约 schema 与后端 record 组件名脱节，尤其是字段改名后只改一边的
  情况；同名 record 必须恰好一个。

## 已知限制

- 只支持字面量与同文件 `static final` 常量兜底；通过工具方法、环境配置、数据库默认值或跨类常量
  间接决定的默认值不支持，遇到会在常量解析阶段退出码 2，需要先改造成显式标量或扩展登记形状；
- 不解析内联 `allOf` / `oneOf` / `anyOf` 组合 schema 上的 `default`；当前 5 个请求体 schema 都是
  平铺 `properties`；
- 只校验 Spring Controller 接收的请求体 DTO 与兜底表达式，不校验 SDK / 前端是否按契约默认值预填
  字段，也不校验 Jackson 反序列化注解（如 `@JsonSetter(nulls = Nulls.SKIP)`）对 `null` 与省略的
  细微区别；
- 请求体字段默认值只覆盖 5 个 schema / 7 个字段；将来新增请求体 `default` 会被 R1 要求补登记，
  但登记条目仍需人工填写正确的证据文件与正则。
