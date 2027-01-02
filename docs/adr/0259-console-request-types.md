# ADR 0259：控制台写操作前端请求体字段类型与必填性必须被契约接受

## 背景

控制台写操作请求体在 M211 之前已经有三层守卫，但三层都只看「字段名」或后端结构：

- M152 / ADR 0152 的 `check_console_request_fields.py` 只核对「契约 requestBody schema properties == 后端 `@RequestBody` record 组件 == 前端发出的键集合」与数组形态，不看前端输入类型每个字段允许什么类型、哪些字段必填；
- M206 / ADR 0254 的 `check_request_body_shapes.py` 核对的是后端 `@RequestBody` record 的字段标量类型、基本类型 `required` 与 `requestBody.required`，不看 `types.ts` 里的前端输入 interface、内联对象形参与调用点对象字面量；
- M208 / ADR 0256 与 M209 / ADR 0257 只覆盖 M103 配对的**响应** interface 的必填 / 可空 / 类型形状，M210 / ADR 0258 只覆盖 `console.ts` 的**响应**泛型。

于是前端输入类型这一层仍可与契约静默脱节，TS 编译、mock 单测（只断言自己构造的 payload）、lint、build、`OpenApiContractTest` 与全部既有守卫都不会红：

- 契约字段是 `integer`，前端输入类型写成 `string`：`JSON.stringify` 发出的值类型错，后端反序列化 400 或按 0 处理；
- 契约字段是 `string enum: [...]`，前端写成 `conclusion: string`，或联合里多一个非法值：下拉新增选项 / 拼错一个值 TS 不报错；
- 契约 `required` 字段，前端输入类型写成可选 `field?: T` 或函数形参带 `?`：调用方漏传后运行时 400；
- 契约字段不可空，前端写成 `field: T | null` 或形参 `T | null`：页面「清空」发 `null`；
- 契约数组 `items` 是 `string`，前端写成 `number[]` 或单对象：M152 只守数组形态，元素类型漂移无感；
- 契约 `requestBody` 必填，整包形参却写成可选。

## 决策

**新增第 87 个脚本 `scripts/check_console_request_types.py`，在 CI 的 console job 里运行（脚本总数 86→87、docs 39 不变、console 47→48、序号 26–87），逐字段核对控制台写操作前端可提交的请求体类型与契约接受范围。**

- **方向：前端可提交的类型集合 ⊆ 契约接受**，不是结构盲比。前端比契约更严格（契约可选而前端必填、契约可空而前端不接受 `null`）是运行时安全，不报红；前端更宽才报红：
  - 契约必填字段在前端请求体类型里缺失或写成可选（`?` / 形参可选）→ 报红；
  - 前端类型 / 数组元素允许 `null` 而契约 `nullable` 非 true → 报红（契约可空而前端不接受 `null` 不报红）；
  - 标量族必须一致：`string` ↔ 契约 string / enum，`number` ↔ integer / number，`boolean` ↔ boolean；
  - 契约字段带 `enum`：前端字面量联合必须是 enum 的子集（多一个非法值报红），前端写更宽的 `string` 也报红（TS 拦不住任意字符串）；契约普通 string 时前端写更窄字面量合法；
  - 数组递归核对元素类型（含元素 enum / 标量族 / 元素可空性）。
  - 一阶结构补充：前端请求体多出契约没有的字段报红（与 M152 双保险）；契约 `requestBody` 必填（非 `required: false`）而整包形参标成可选报红。

- **前端请求体来源全覆盖**（`console.ts` 25 个带请求体写操作 / 64 个字段）：
  - 命名输入 interface（`CreatePlanInput`、`StatementImportInput`、`MarkManualReviewInput`、`AddPlanPriceInput`、`BindPaymentMethodInput`、`MigratePlanPriceInput`、`GenerateMonthStatementInput`、`GenerateMonthStatementBatchInput`、`GenerateSettlementInput`）；
  - 函数形参的内联对象类型（`createMerchant(payload: { code: string; name: string })`、`updateMerchantWebhook`、`createUser`）；
  - 调用点直接写的对象字面量（登录 `{ username, password }`、`{ status }`、`{ rateLimitPerMinute }`、`{ name, expiresAt }` 等）：shorthand 与显式键都回溯到所属函数形参类型与 `?` 可选性；
  - `StatementImportInput[]` 数组请求体：取元素类型并核对契约数组形态。
  - 解析不了（展开运算符、模板表达式、非标识符 / 非字面量的第二实参、未知字段类型写法、`X[]` 外的命名类型）显式报红或 exit 2，不静默跳过。

- **R1 写操作与字段解析**：按 `^export async function` 切块，重解析 `http.post/put/patch/delete` 的第二个实参；`null` / `undefined` / 缺省视为无请求体跳过（`triggerReconciliation` 的 `http.post(..., null, config)` 不在范围，`logout` 等无体调用也不在）；路径归一化 `${...}` 与契约 `{...}` 后拼接 `http.ts` 的 `baseURL`，按「方法 + 路径」查契约操作；找不到操作 / 缺少 `requestBody` / 形态不支持报红。

- **R2 契约 requestBody 解析**：只接受 `application/json` 单一媒体；schema 为 `$ref` 对象或 `type: array` + `items.$ref`；复用 `check_console_type_shapes` 的 `contract_shape` 与 `ts_shape`（含 `export type` 命名类型别名展开），不新建第二套形状解析。

- **R3 自证下限（ADR 0165）**：`types.ts` interface ≥ 120（125）、命名类型别名 ≥ 2（3）、`console.ts` 导出异步函数 ≥ 95（102）、带请求体写操作 ≥ 24（25）、核对的字段 ≥ 55（64）、标量字段 ≥ 40（62）、数组字段 ≥ 1（2）、契约 enum 检查 ≥ 4（5）；契约 schema ≥ 150（157）。低于下限 / YAML、TS 解析失败 / 请求体形态无法解析 exit 2，字段类型或必填 / 可空 / 枚举不一致 exit 1。

- **只读脚本**：只读 `docs/openapi.yaml`、`types.ts`、`console.ts`、`http.ts`，不修改任何文件。

## 修正的真实漂移

首跑基线抓到 **2 处同源真实不一致**（同一个 `MarkManualReviewInput` 被支付单与退款单两处复用）：

- `POST /api/console/payments/{orderNo}/manual-review` 与 `POST /api/console/refunds/{refundNo}/manual-review` 的 `conclusion`：前端 `MarkManualReviewInput.conclusion: string`，契约 `MarkManualReviewRequest.conclusion` 是 enum `["CHANNEL_CONFIRMED", "CHANNEL_ABSENT", "MANUAL_SETTLED", "OTHER"]`（`x-enum-source: domain:ManualReviewConclusion`）。前端写成宽 `string`，下拉选项拼错或后端枚举调整都 TS 不报错。
- 修法：`types.ts` 新增 `export type ManualReviewConclusion = 'CHANNEL_CONFIRMED' | 'CHANNEL_ABSENT' | 'MANUAL_SETTLED' | 'OTHER'`，`MarkManualReviewInput.conclusion` 收窄为该 union；`ManualReviewAction.vue` 的 `CONCLUSION_OPTIONS` 与 `conclusion` ref 显式按该 union 标注（收窄后组件内原本推断为 `string` 的位置会破编译，必须一起改）。
- 其余 24 个带请求体写操作 / 64 个字段均通过。修完基线零漂移：

```
[OK] 控制台写操作前端请求体字段类型与必填性被契约接受：
  带请求体写操作 25 个 / 字段 64 个：标量 62 / 数组 2 / 契约 enum 字段 5 / 字面量联合 5
  方向：前端可提交类型 ⊆ 契约接受（必需字段不得缺、不可空不得放 null、枚举不得更宽 / 含非法值）；前端更严格不报红
```

M103 配对响应结构与 M208 / M209 / M210 数值不变（未新增 / 改名配对 interface，仅新增一个 `export type` 字面量别名）；M119 仍为 19 处同名结构字面量联合一致。

## 反向验证

`/tmp/m211_rev.py` 共 55 项全部符合预期：基线 / 复位 2（exit 0）+ 正对照 10（exit 0）+ 变异 28（exit 1）+ 退化 15（exit 2）。

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| BASELINE / RESET | 当前仓库状态 | exit 0：25 写操作 / 64 字段：标量 62 / 数组 2 / enum 5 / 字面量 5 |
| P01–P03 | 对象字面量显式键、内联类型尾部分号、别名联合重排 | exit 0：等价写法不误报 |
| P04–P07 | 契约可选 / 可空而前端必填非空、前端枚举为契约子集、契约收紧为不可空（前端本就不接受 null）、契约可选字段前端改必填 | exit 0：前端更严格不误报 |
| P08–P10 | `Array<string>` 泛型写法、前端字面量窄于契约普通 string、契约 enum 扩值（前端联合仍为子集） | exit 0：更窄合法 / 契约更宽合法 |
| V01–V04 | 接口标量 / 内联对象标量 / 函数形参标量 / 数组元素类型漂移 | exit 1：标量族或数组元素不一致 |
| V05 | 数组形态漂移（`string[] → string`） | exit 1：数组形态不一致 |
| V06–V08 | 契约必填但前端 interface / 内联字段 / 函数形参写成可选 | exit 1：必填字段可缺 |
| V09 / V10 | 前端字段 / 形参可空但契约不可空 | exit 1：前端可发 null |
| V11 / V12 | 前端联合含契约 enum 非法值 / 契约 enum 但前端写宽 string（回归原始漂移） | exit 1：枚举集合不被契约接受 |
| V13 | 请求体内联对象类型多出契约没有字段 | exit 1：多出字段 |
| V14 / V15 | 契约数组元素 enum 而前端元素写宽 string / 契约数组元素标量族漂移 | exit 1：元素类型不被接受 |
| V16 / V17 | 契约必填字段在前端类型缺失 / 契约 required 新增字段而前端没有 | exit 1：键集合缺必填项 |
| V18 | 不支持的前端字段类型写法（`Record`） | exit 1：显式报解析盲区 |
| V19 | 契约 requestBody `$ref` 指向不存在 schema | exit 1：契约 schema 缺失 |
| V20 | 前端写操作路径在契约里找不到 | exit 1：路径 / 方法不命中 |
| V21 | 契约字段标量变数组 | exit 1：形态不一致 |
| V22 | 调用点对象字面量直接写非法 enum 字面量 | exit 1：字面量非法值 |
| V23 | 契约 requestBody 必填但整包形参写成可选 | exit 1：整包可省略 |
| V24 / V25 | 契约 enum 收窄而前端联合保留被删值 / 契约字段类型与前端标量族不符 | exit 1：枚举 / 标量族不一致 |
| V26 / V28 | 前端字段可空但契约不可空 / 契约收紧为不可空而前端仍允许 null | exit 1：可空方向放开 |
| V27 | 命名接口多出契约没有字段 | exit 1：多出字段 |
| D01–D07 | 七个自证下限常量逐个抬到 9999 | exit 2：门槛退化 |
| D08 | 契约 YAML 损坏 | exit 2：YAML 解析失败 |
| D09–D11 | `types.ts` 解析不到 interface / 命名类型别名、`console.ts` 解析不到导出异步函数 | exit 2：解析器退化 |
| D12–D14 | 形参类型无法解析为对象字段 / 对象字面量含展开运算符 / 第二实参不是标识符或对象字面量 | exit 2：解析器需扩展，不静默跳过 |
| D15 | `http.ts` 缺少 `baseURL` | exit 2：路径前缀来源缺失 |

## 关键取舍

- **不做双向结构相等**：请求体方向是「前端可提交集合 ⊆ 契约接受」，前端把契约可选字段写成必填、把契约可空字段写成非空，运行时只会更安全；若照 M209 响应侧的双向相等会把前端收紧误报成漂移。
- **枚举只查「前端不比契约宽」**：前端字面量 union 是契约 enum 子集时，少一个值只会让某些合法值前端发不出，不会让非法值进后端；多一个值或写成宽 `string` 才是静默失效。契约 enum 扩值时前端联合不跟动不报红，由需要新选项的改动自己推动。
- **只覆盖 `console.ts` 的 `http.*` 写调用**：组件内直接 `axios` 调用或 `http.ts` 自定义封装不在范围；请求体字段名集合仍由 M152 负责，M211 只对共有字段核类型与必填 / 可空方向，并补「契约必填字段缺失 / 前端多字段」两道自身覆盖，不重复做后端 `@RequestBody` 核对（M206 / ADR 0254）。
- **复用 M209 形状解析**：`ts_shape` / `contract_shape` / `parse_ts_type_aliases` 直接 import，不复制第二套 TS 类型解析；新形态（交叉类型、泛型对象、`X[]` 外的命名别名元素等）统一报红要求扩展解析器。
- **未知写法宁可 exit 2 / exit 1 也不放过**：`Record<...>`、展开运算符、未知形参类型、第三实参表达式都不是合法静默场景；反向验证中 D12–D14 证明解析器退化不会报假绿。

## 已知限制

- 只覆盖 `console.ts` 写操作调用点及其 `types.ts` 输入 interface / 内联对象 / 对象字面量；组件内部自己构造并交给 `console.ts` 函数的对象由 TS 编译检查兜底（例如 `ManualReviewAction.vue` 的 `conclusion` ref 已因子集收窄而编译报错并被一起修正）。
- 属性值为函数调用表达式、模板字符串、三元表达式或变量引用的调用点字面量解析不了，会 exit 2 要求扩展解析器；不支持嵌套输入对象字段引用（`ref` 节点）与 `Record` / 索引签名，当前 25 个写操作没有这类字段，遇到会显式报红。
- 数组元素可空性的 TS 侧只识别 `Array<T>` / `T[]` 的简单元素形态；`(string | null)[]` 不在 `ts_shape` 支持范围，会以未知类型报红。
- 不核对字段的 `minimum` / `maxLength` / `pattern` 等约束（契约侧由 OpenAPI 校验与后端拒绝，前端数字大小约束不在 TS 类型层）。
- 不覆盖开放 API 的前端（仓库无开放 API 前端）与响应侧（M103 / M208 / M209 / M210 已守）。

## 影响

- 新增 `scripts/check_console_request_types.py`；`.github/workflows/ci.yml` 的 console job 在 `check_console_request_fields.py` 步骤后增加一步。
- 修改 `yichen-pay-console/src/api/types.ts`（新增 `ManualReviewConclusion` 命名类型别名并收窄 `MarkManualReviewInput.conclusion`）、`yichen-pay-console/src/components/ManualReviewAction.vue`（`CONCLUSION_OPTIONS` 与 `conclusion` ref 按 union 标注）。
- `docs/operations.md` 增加 M211 节与脚本总数 / job 分布 / 序号 / 当前实测（86→87、console 47→48、序号 26–87），更新「`scripts/check_*.py` 这 87 个脚本」与登记簿实测；`docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 登记 M211 / ADR 0259。
- 脚本总数 86→87，CI job 分布 docs 39 + console 48，序号 26–87。
