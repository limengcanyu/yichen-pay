# ADR 0255：record 的嵌套对象与数组元素必须与契约 schema 接线一致

## 背景

M203 / ADR 0251、M204 / ADR 0252、M206 / ADR 0254 已经把 record 的**顶层字段**守住了：
字段名双向、标量类型族、基本类型必填和请求体 `requestBody.required` 都有逐字段守卫。但对象字段
与数组字段只检查了「这个名字在不在」：

- `PaymentDetailView.refunds` 从 `List<RefundRow>` 改成 `List<PaymentRow>`：两个 record 各自都能
  与自己的 schema 配对，契约 `items.$ref` 仍是 `Refund`，所有既有守卫仍绿，但详情页拿到的退款行
  会被序列化成另一种行结构；
- `RefundDetailView.payment` 从 `PaymentBrief` 换成 `LedgerBrief`：`PaymentBrief` / `LedgerBrief`
  都各自配对成功，字段引用错位无人发现；
- `SettlementMonthStatementDriftView.current` 的 `allOf` 可空包装里 `$ref` 换一张 schema，
  或 `SettlementDetailView.batch` 的 `$ref` 换成另一张已有 schema；
- `ResolveTicketsRequest.ticketIds` 从 `List<String>` 改成 `List<Long>`，或
  `SettlementBlockerView.diffTypes.items` 从 `{type: string}` 改成 `{type: integer}`：数组元素
  类型漂移不会被顶层标量比较看到（标量判断只看 `properties` 的字段，不展开 `items`）。

请求侧问题同样存在：M206 只要求数组字段的 Java 类型是 `List` / `Set` / `Collection`，不核对
`items.$ref` 指向哪个 schema；对象字段只核对字段名存在与 record 配对，不核对本字段到底引用哪个
record。这些断线不会让编译、`OpenApiContractTest` 或既有 83 个静态守卫失败，属于静默失效。

## 决策

**新增第 84 个脚本 `scripts/check_nested_record_wiring.py`（CI 的 console job 里运行，脚本总数
83 → 84、`console` job 44 → 45、序号 84），以 M203 / M204 / M206 的已配对 record 并集为锚点，
递归展开嵌套字段引用到的 record，只核对对象字段与数组元素的接线。**

- **R1 配对闭包**：根 record 来自三处——
  - `ConsoleViews.java` 的全部 record（M203 配对范围，117 个）；
  - M204 的控制器响应闭包（非 ConsoleViews 的 20 个 service record）；
  - M206 解析出的结构化请求体根 record（33 个；含 `List<record>` 请求体的元素 record）。
  三者合并去重后，再递归展开对象字段与数组元素引用到的 record；每个被引用的 record 必须能在
  `app` 包找到定义、能唯一解析（同名不同字段必须写限定名）、且配对契约 schema（别名复用 M203
  `ALIASES` + M204 `ALIASES` + M206 `REQUEST_ALIASES` 的并集，冲突 exit 2）。配对闭包基线
  146 个 record。
- **R2 对象字段**：Java record 字段的契约属性必须是 `$ref` 或单 `$ref` 的 `allOf` 可空包装，
  且 `$ref` 必须指向该 record 对应的 schema；没有 `$ref`（内联对象 / 组合结构）、引用目标不存在、
  Java 是数组 / 标量而契约非标量、或 Java 是 record 而契约是数组，都报红。对象字段按 schema
  别名映射核对（如 `RefundDetailView.payment` ↔ `PaymentBrief`）。
- **R3 数组字段**：Java `List<T>` / `Set<T>` / `Collection<T>` / `T[]` 对应契约
  `type: array`，且必须有 `items`：
  - `T` 是 record：`items.$ref`（或单 `$ref` 的 `allOf`）必须指向 `T` 对应的 schema；
  - `T` 是标量（`String` / `int` / `Integer` / `long` / `Long` / `boolean` / `Boolean` /
    `LocalDate` / `Instant`）：`items` 必须是匹配的标量 schema（`String` 允许指向字符串枚举
    schema 的 `$ref`），类型或 `format` 不匹配即报红；
  - Java 不是容器而契约是数组、容器元素是嵌套泛型 / `Map` 等不支持类型、或契约缺少 `items`，
    都报红，不静默跳过。
- **自证下限（ADR 0165）**：配对 record ≥ 140（146）、非标量字段 ≥ 65（72）、对象字段 ≥ 28（32）、
  record 数组字段 ≥ 30（33）、标量数组字段 ≥ 6（7）；低于下限或 YAML / record 解析失败 exit 2，
  接线不一致 exit 1。

## 首跑实测

首跑零既有漂移，基线输出：

```
[OK] 已配对 record 的嵌套对象与数组元素全部接线：146 个 record / 72 个非标量字段（32 个对象、33 个 record 数组、7 个标量数组），对象与数组元素都指向配对 schema（ADR 0255）
```

基线覆盖 146 个 record 的 72 个非标量字段：32 个对象字段（24 个直接 `$ref` + 8 个 `allOf` 单
`$ref` 可空包装）、33 个 record 数组、7 个标量数组（`List<String>`）。

## 反向验证

`/tmp/m207_rev.py`，基线、复位与 19 组变异 / 5 组正对照共 24 项全部符合预期
（BASELINE / P1–P5 / RESET exit 0；V1–V14 exit 1；V15–V19 exit 2）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| BASELINE | 当前仓库状态 | exit 0：146 record / 72 非标量字段（32 对象、33 record 数组、7 标量数组） |
| V1 | `PaymentDetailView.refunds` 改为 `List<PaymentRow>` | exit 1：数组元素 record 与 `items.$ref` 不一致 |
| V2 | `RefundDetailView.payment` 改为 `LedgerBrief` | exit 1：对象字段 record 与 `$ref` 不一致 |
| V3 | `SettlementDetailView.batch` 的 `$ref` 改 `SettlementStatementView` | exit 1：契约对象字段接线错 |
| V4 | `PaymentDetail.refunds.items.$ref` 改 `PaymentBrief` | exit 1：契约数组元素接线错 |
| V5 | `SettlementMonthStatementDriftView.current` 的 `allOf` `$ref` 改另一 schema | exit 1：可空包装引用错 |
| V6 | `SettlementBlockerView.diffTypes.items.type` 改 `integer` | exit 1：标量数组 items 类型漂移 |
| V7 | `ResolveTicketsRequest.ticketIds` 改 `List<Long>` | exit 1：Java 标量数组元素类型与 items 不一致 |
| V8 | `SettlementDetailView.items` 从 `List<...>` 改成单对象 | exit 1：Java 对象字段对应契约 array |
| V9 | `RefundDetailView.payment` 改成 `String` | exit 1：Java 标量对应契约对象 |
| V10 | `RefundDetailView.payment` 改成 `GhostNested` | exit 1：嵌套 record 找不到定义 |
| V11 | `RefundDetail.payment` 契约改成内联 object | exit 1：契约对象字段没有 `$ref` |
| V12 | `PaymentDetail.refunds` 契约 `items` 置空 | exit 1：数组缺少 items |
| V13 | `ResolveTicketsRequest.ticketIds` 改成 `List<Map<String, String>>` | exit 1：不支持的嵌套泛型 |
| V14 | `PaymentDetail.refunds.items.$ref` 指向不存在的 schema | exit 1：数组引用目标缺失 / 接线错 |
| V15 | `MIN_RECORDS` 抬到 9999 | exit 2：解析退化 |
| V16 | `MIN_NESTED_FIELDS` 抬到 9999 | exit 2：解析退化 |
| V17 | `MIN_OBJECT_FIELDS` 抬到 9999 | exit 2：解析退化 |
| V18 | `MIN_ARRAY_RECORD_FIELDS` 抬到 9999 | exit 2：解析退化 |
| V19 | `MIN_SCALAR_ARRAY_FIELDS` 抬到 9999 | exit 2：解析退化 |
| P1 | 契约追加 YAML 注释 | exit 0：无关注释不影响解析 |
| P2 | `List< String >` 泛型加空白 | exit 0：空白不影响类型解析 |
| P3 | `List<RefundRow>` 改写成限定名 `ConsoleViews.RefundRow` | exit 0：限定名等价 |
| P4 | 对象字段从 `$ref` 改成单 `$ref` 的 `allOf` 包装 | exit 0：可空包装等价 |
| P5 | 契约 schema 追加无关注释字段 | exit 0：无关注释字段不影响判据 |

## 关键取舍

- **只核对非标量字段的接线**：标量字段的类型 / 必填、字段名缺失、端点接线仍由 M203 / M204 /
  M205 / M206 负责，本脚本不重复判，避免同一处漂移四处报错；但会补一条反方向判据——契约是
  标量而 Java 是数组 / record 时仍报红，因为顶层守卫不一定能覆盖形态相反的组合。
- **对象字段强制 `$ref` 或单 `$ref` 的 `allOf`**：不展开内联 object。内联对象与后端 record
  之间没有稳定的 schema 名可配对，静默放过等于没有守卫；遇到时直接报红，促使契约把结构提成
  具名 schema。
- **数组标量元素只比对类型族与 format**：与 M203 的标量映射一致，不递归展开对象元素内部字段；
  record 元素本身已通过配对闭包核对顶层字段，闭包同时递归展开嵌套 record，不需要另写一套全量
  JSON Schema 递归校验器。
- **记录名取并集，别名冲突 exit 2**：M203 / M204 / M206 的别名表继续各自保持单一来源，本脚本
  合并时若发现同一 record 被两张表指向不同 schema 直接报红，不任选一个覆盖。

## 已知限制

- 只静态解析 Java record 与 `docs/openapi.yaml`；运行期 Jackson 绑定、前端渲染与 SDK 反序列化
  由既有测试与 e2e 负责。
- 只支持单层 `List` / `Set` / `Collection` / 数组与对象字段；`Map`、嵌套泛型、`Optional`、
  多 `$ref` 的 `allOf` 等形态会报红，需要显式扩展判据，不会静默跳过。
- 数组标量元素不支持 `format: uuid` / `decimal` 等本仓库尚未使用的类型；`BigDecimal` 等类型
  需先扩展 `SCALAR_JAVA` 与 `scalar_item_matches` 映射。
- 不检查 `requestBody` 嵌套对象是否有独立的请求体端点接线（根 record 由 M206 负责）；本脚本
  只核对 record 字段到 schema 的嵌套引用。

## 影响

- 新增 `scripts/check_nested_record_wiring.py`（第 84 个脚本，CI console job 在
  `check_request_body_shapes.py` 后运行）。
- `docs/operations.md` 新增说明，并同步脚本总数 84、`docs` job 39 + `console` job 45、
  序号 26–84；`docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 登记 M207 / ADR 0255。
