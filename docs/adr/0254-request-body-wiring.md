# ADR 0254：每个 OpenAPI 操作的请求体 record 必须与契约 requestBody schema 接线一致

## 背景

M203 / ADR 0251、M204 / ADR 0252、M205 / ADR 0253 已经把响应侧守住了：控制台视图 record、
控制器返回的 service record、每个操作的成功响应 schema 都有逐字段守卫。请求侧只有 M152 / ADR 0152
的 `check_console_request_fields.py`：它只看 `/api/console` 前缀，只比字段名与数组 / 对象形态，
不比标量类型、基本类型 required，也不比 `requestBody.required` 与 `@RequestBody(required = false)`；
开放 API（支付、退款、订阅、套餐、对账流水）的请求体没有逐端点守卫。

于是请求体这一层有大量静默失效可能：

- 把某个 `@RequestBody` 的 `$ref` 改成另一个已有 schema（字段碰巧相同或前端按旧契约发），
  端点接线错了但 record ↔ schema 各自仍能通过既有守卫；
- 后端把请求 record 的 `long` 改成 `String`、或 `String` 改成 `boolean`，契约不改，
  Jackson 按 target 类型尽力转，字段值静默变质或绑定失败；
- 契约把基本类型字段从 `required` 里删掉，调用方漏传也通过文档检查；
- 契约写 `requestBody.required: true`，控制器却写 `@RequestBody(required = false)`，双方对
  「省略 body 会怎样」的承诺相反。

## 决策

**新增第 83 个脚本 `scripts/check_request_body_shapes.py`（CI 的 console job 里运行，
脚本总数 82 → 83、`console` job 43 → 44、序号 83），以「HTTP 方法 + 归一化路径」为锚点，
逐请求体端点核对 OpenAPI `requestBody` schema 与控制器 `@RequestBody` record。**

- **R1 请求体端点双向相等**：从 `app` 包所有 `*Controller.java` 的 `@Get/Post/Put/Delete/PatchMapping`
  解析路径（复用 ADR 0253 的路径归一化与注解解析），识别方法参数里的 `@RequestBody`（支持
  `required = false` 与 `final` 修饰）；契约里带 `requestBody` 的操作与控制器带 `@RequestBody`
  的映射一一对应，多一个、少一个、重复映射、同一方法多个 `@RequestBody` 都报红。
- **R2 请求体接线与形状**：
  - **原始报文白名单**：`String` 原始报文只允许显式登记的端点与媒体类型（当前只有
    `POST /api/notifications/{provider}` 的 `application/json` 与
    `application/x-www-form-urlencoded`），每个媒体 schema 必须是 `{type: string}`；新增原始报文
    端点必须显式登记，不能被静默放过。
  - **结构化请求体**：媒体类型必须恰好是 `application/json`；后端是 record（或 `List<record>`），
    契约必须是 `$ref` 或数组 `items.$ref`（也支持 `$ref` 到具名数组 schema）；后端与契约的
    「单对象 / 数组」形态必须相同。
  - **record ↔ schema 配对**：record 名与 schema 名不同必须走别名单一来源——复用 M203 的
    `ALIASES`（覆盖 `LoginRequest` / `ResolveTicketRequest` / `AddPlanPriceConsoleRequest` 等
    ConsoleViews 请求 record），本脚本新增 `REQUEST_ALIASES` 登记 `AddPriceRequest →
    AddPlanPriceRequest`、`StatementInput → ChannelStatementInput`；合并冲突直接解析失败（exit 2）。
    契约 `$ref` 必须指向该 record 对应 schema，否则按端点接线错误报红。
  - **record 解析与消歧**：带限定名的类型（`ConsoleViews.X` / `Outer.X`）按外层类型所在文件解析；
    裸类型优先当前控制器内嵌 record，否则在 `app` 包按 simple name 唯一解析；同名多定义且无法
    消歧、或找不到 record 定义，直接报红，不静默跳过。
  - **字段、类型与必填**：record 字段名 ↔ schema `properties` 双向相等；标量字段复用 M203 的
    `is_scalar` / `expected_java` 逐字段对 Java 类型族（string / date-time / date / integer
    int32|int64|无 format / boolean / 字符串枚举 `$ref`）；数组字段要求 Java 是
    `List` / `Set` / `Collection` 或数组；`long` / `int` / `boolean` 基本类型字段必须在 schema
    `required` 里；schema 的 `required` 必须全部落在 `properties` 内。
  - **请求体必填标志**：`requestBody.required`（缺省 true）必须等于
    `@RequestBody(required = false)` 推导出的必填性；不等即报红，不允许契约与运行时相反。
- **R3 自证下限（ADR 0165）**：控制器 ≥ 20（24）、请求体操作 ≥ 35（38）、结构化请求体 ≥ 34（37）、
  数组请求体 ≥ 2（2）、原始报文 ≥ 1（1）、字段 ≥ 100（111）、标量字段 ≥ 95（109）；低于下限或
  YAML / 控制器 / record 解析失败 exit 2，接线或形状不一致 exit 1。

**同步修控制器**：首跑发现 `ConsoleSettlementController.reverse` 的契约
`POST /api/console/settlements/{batchId}/reverse` 声明 `requestBody.required: true`（`reason` 必填，
schema 也在 `required` 里），控制器却写 `@RequestBody(required = false)`；已去掉 `required = false`
对齐契约。服务层 `SettlementBatch.reverse` 的原因非空校验保留，缺失 body 时由 Spring 按
`HttpMessageNotReadableException` 返回 400，与同族 `voidBatch` 的 `@RequestBody` 写法一致。

## 首跑实测

修控制器前首跑退出码 1，命中 1 处真实缺口：

```
[FAIL] 请求体 record 与契约 requestBody 不一致：1 处（ADR 0254）
  - console/ConsoleSettlementController.java:reverse（POST /api/console/settlements/{}/reverse，请求体 ConsoleViews.ReverseSettlementRequest）：契约 requestBody.required=true，控制器 @RequestBody(required = false) 不一致——客户端按契约省略 / 必传会与后端实际行为相反（ADR 0254）
```

修完基线零漂移：

```
[OK] 请求体 record 与契约 requestBody 全部接线：38 个请求体操作 / 24 个控制器（37 个结构化含 2 个数组、1 个原始报文）；111 个字段（109 个标量逐字段比类型），端点集合双向相等、record ↔ schema 配对、requestBody.required 与 @RequestBody 一致（ADR 0254）
```

## 反向验证

`/tmp/m206_rev.py`，基线、复位与 29 组变异 / 5 组正对照共 36 项全部符合预期
（基线 / P1–P5 / 复位 exit 0；V1–V22 exit 1；V23–V29 exit 2）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| BASELINE | 当前仓库状态 | exit 0：38 请求体操作 / 24 控制器 / 37 结构化含 2 数组 / 1 原始报文 / 111 字段 / 109 标量 |
| V1 | 给 `voidBatch` 的 `@RequestBody` 加 `required = false` | exit 1：必填标志不一致 |
| V2 | `ReverseSettlementRequest` 字段 `reason` 改名 `note` | exit 1：字段名双向不一致 |
| V3 | `VoidSettlementRequest` 的 `String reason` 改 `int reason` | exit 1：标量类型不匹配 |
| V4 | `PaymentController.create` 请求体换 `RefundRequest` | exit 1：record 与端点 schema 配对错 |
| V5 | 控制台流水导入 `List<StatementInput>` 去掉 `List<>` | exit 1：数组 / 单对象形态不一致 |
| V6 | 删掉 `PaymentController.create` 的 `@RequestBody` | exit 1：契约有 requestBody、后端没有 |
| V7 | 请求体类型改 `Map<String, String>` | exit 1：不支持的请求体类型 |
| V8 | 限定名改 `ConsoleViews.GhostRequest` | exit 1：找不到 record 定义 |
| V9 | `PaymentController.create` 请求体改 `String` | exit 1：原始报文端点未在白名单 |
| V10 | 同一方法塞两个 `@RequestBody` | exit 1：解析报错 |
| V11 | 控制台绑定支付方式去掉 `ConsoleViews.` 限定 | exit 1：同名 record 裸类型歧义 |
| V12 | 新增 `GhostRequestBodyController` 带 `@RequestBody` | exit 1：后端多一个请求体端点 |
| V13 | `CreatePaymentRequest` 的 `$ref` 改 `CreatePlanRequest` | exit 1：端点 schema 接线错 |
| V14 | 数组 `items.$ref` 从 `ChannelStatementInput` 改 `CreatePlanRequest` | exit 1：数组接线错 |
| V15 | `ReverseSettlementRequest` 契约漏 `reason` 属性 | exit 1：required 字段不在 properties / 字段缺失 |
| V16 | `ReverseSettlementRequest` 契约多 `extra` 属性 | exit 1：契约多字段 |
| V17 | `CreatePaymentRequest.amountMinor` 从 int64 改 int32 | exit 1：整数宽度不匹配 |
| V18 | `CreatePaymentRequest.required` 删 `amountMinor` | exit 1：基本类型字段不在 required |
| V19 | `POST /api/payments` 的 `requestBody.required` 改 false | exit 1：requestBody.required 不一致 |
| V20 | 结构化请求体多声明 `text/plain` 媒体类型 | exit 1：媒体类型不是唯一 application/json |
| V21 | 通知端点 form 媒体 schema 从 string 改 integer | exit 1：原始报文 schema 不是 string |
| V22 | 通知端点删掉 `application/x-www-form-urlencoded` | exit 1：原始报文媒体类型少一种 |
| V23 | `MIN_REQUEST_BODIES` 抬到 99 | exit 2：请求体操作解析退化 |
| V24 | `MIN_STRUCTURED_BODIES` 抬到 99 | exit 2：结构化请求体解析退化 |
| V25 | `MIN_ARRAY_BODIES` 抬到 99 | exit 2：数组请求体解析退化 |
| V26 | `MIN_RAW_BODIES` 抬到 99 | exit 2：原始报文解析退化 |
| V27 | `MIN_FIELDS` 抬到 999 | exit 2：字段解析退化 |
| V28 | `MIN_SCALAR_FIELDS` 抬到 999 | exit 2：标量字段解析退化 |
| V29 | `REQUEST_ALIASES` 塞入与 M203 冲突的 `LoginRequest → Refund` | exit 2：别名冲突解析失败 |
| P1 | 契约追加 YAML 注释 | exit 0：无关注释放行 |
| P2 | `PaymentController.create` 写显式 `@RequestBody(required = true)` | exit 0：与缺省等价 |
| P3 | 裸嵌套 record 改限定的 `PaymentController.CreatePaymentRequest` | exit 0：限定名解析等价 |
| P4 | `List<...StatementInput>` 泛型加空白 | exit 0：空白不影响类型解析 |
| P5 | `PaymentController.create` 方法改名 `createPayment` | exit 0：锚点按方法 + 路径，不按方法名 |
| RESET | 全部变异复位后重跑 | exit 0：基线恢复 |

## 关键取舍

- **新增脚本而不是扩展 M152**：M152 的锚点含前端 `console.ts`，且只做控制台前缀与字段名 /
  形态；本脚本覆盖全仓 38 个请求体操作（含开放 API、控制台与原始通知），并补标量类型、
  基本类型 required、`requestBody.required` 与 record 限定名解析。M152 保留继续守前端 ↔ 契约 ↔
  后端的控制台字段名三方一致，两者职责不冲突。
- **端点接线按 record 名定 schema**：`contract requestBody $ref` 必须等于 record 对应 schema
  （显式别名或同名），避免两个字段形状恰好相同的 schema 互换却全绿；别名合并冲突 exit 2。
- **`String` 原始报文端点显式白名单**：渠道通知透传原始报文，是合法但不常见的形态；用白名单
  锁定端点与媒体类型组合，新增同类端点必须显式登记，不因后端类型是 `String` 就静默放过。
- **不自动猜同名 record 的归属**：同 simple name 多处定义且没有限定名时直接报红（如
  `BindPaymentMethodRequest` 同时存在于 `ConsoleViews` 与 `PaymentMethodController`），
  逼调用方写限定名，避免脚本任选一份定义核对。
- **不把数组字段元素类型展开成第二套 JSON Schema 解析器**：数组字段只判「契约 array ↔ Java
  容器类型」，对象 / 嵌套结构的完整展开由运行时绑定、既有 OpenAPI 校验与相关业务测试负责。

## 已知限制

- 只静态解析控制器签名与 `docs/openapi.yaml`；运行期 Jackson 绑定与业务校验由既有集成测试与
  e2e 负责。
- 结构化请求体严格要求媒体类型只有 `application/json`；将来支持表单 / 多部分上传时需要显式
  扩展判据。
- 只支持 `@RequestBody` 直接标注的 record / `List<record>` / `String` 原始报文；`Map`、
  `Optional`、嵌套泛型、`@JsonProperty` 改名、继承字段等形态不在判据内（遇到不支持类型会报红，
  需显式扩展）。
- 标量类型复用 M203 的映射口径，对象 / `allOf` 等复合字段只判字段名存在与数组 / 容器形态，
  不递归展开内部字段；schema 的 `minLength` / `maximum` / `pattern` 等约束仍由契约自身校验负责。
- 不检查前端实际发出的请求体（控制台侧仍由 M152 守）；不改写历史记录中的旧脚本计数。

## 影响

- 新增 `scripts/check_request_body_shapes.py`（第 83 个脚本，CI console job 在
  `check_operation_response_schemas.py` 后运行）。
- `yichen-pay-app/src/main/java/io/github/rock/yichen/pay/app/console/ConsoleSettlementController.java`：
  `reverse` 去掉 `@RequestBody(required = false)` 的 `required = false`，与契约 `required: true`
  和同族 `voidBatch` 对齐。
- `docs/operations.md` 新增说明，并同步脚本总数 83、`docs` job 39 + `console` job 44、
  序号 26–83；`docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 登记 M206 / ADR 0254。
