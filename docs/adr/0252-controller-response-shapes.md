# ADR 0252：控制器返回的 service record 必须与契约 schema 配对

## 背景

M203 / ADR 0251 把 `ConsoleViews.java` 里的 117 个控制台视图 record 与契约 schema 全量配对，
但控制台包之外还有一批响应 record 由控制器直接返回，M203 的守卫看不到：

- 开放 API：`PaymentApplicationService.PaymentDetail`（契约 `OpenPaymentDetail`）、
  `SubscriptionApplicationService.SubscriptionDetail` / `InvoiceDetail` / `PlanChangeQuote`、
  `PlanApplicationService.PlanDetail` / `PlanPriceDetail`、
  `PaymentMethodApplicationService.PaymentMethodDetail`；
- 对账接口：`ReconciliationService.BatchDetail`（递归带出 `BatchSummary` / `ReconItem` /
  `ReconTicket`）、`RerunResult`（递归带出 `RerunComparison` / `DiffChange` / `RerunLog`）、
  `BatchResolveResult`；
- 渠道流水导入 `ChannelStatementImportService.ImportResult`、套餐价目迁移
  `PlanPriceMigrationService.MigrationResult` / `MigrationBatchView`；
- 控制器自身声明的 `IdResponse`，以及控制台控制器直接返回的上述 service record。

`OpenApiContractTest` 只反射控制器的路径与方法，不看返回 record 的字段；前端守卫
`check_console_types_contract.py` 比的是 TS interface ↔ 契约，也不看后端 record。于是后端把
`ReconTicket` 多返回了两个字段 `resolvedBy` / `resolvedAt`，`docs/openapi.yaml` 与前端
`types.ts` 的 `ReconTicket` 都漏写，所有测试、静态守卫与构建仍然全绿。

## 决策

**新增第 81 个脚本 `scripts/check_controller_response_shapes.py`（CI 的 console job 里运行，
脚本总数 80 → 81、`console` job 41 → 42、序号 81），以控制器映射方法的返回类型为锚点，
覆盖 `ConsoleViews.java` 之外的全部响应 record。**

- **锚点选择**：从 `app` 包所有 `*Controller.java` 的 `@Get/Post/Put/Delete/PatchMapping`
  方法返回类型出发，取叶类型名（`ReconciliationService.BatchDetail` → `BatchDetail`，
  `List<PaymentMethodDetail>` → `List` + `PaymentMethodDetail`，`ResponseEntity<byte[]>` →
  `ResponseEntity`），再递归展开 record 字段类型里引用到的非 `ConsoleViews` record。这样
  `AuditLogRepository.AuditLogPage`（只在仓储内部流转，控制器实际返回
  `ConsoleViews.PageResponse<ConsoleViews.AuditLogRow>`）不会被误当响应；`ConsoleViews.java`
  里的 record 仍由 M203 的 `check_console_view_shapes.py` 负责。
- **R1 登记完备**：控制器响应 record 闭包内每个 record 必须配对契约 schema——同名自动配对；
  名字不同但结构是同一份的写进 `ALIASES`（本期 7 组，逐条注明理由）；没有配对又没登记别名
  报红；返回类型里的叶类型名（容器 / 框架包装 / 标量白名单之外）必须在 `app` 包的 record
  定义里找得到，避免返回类型写错或搬到别处时被静默忽略；闭包外同名 record 不扫。
  `ALIASES` 源 record 必须在闭包内、目标 schema 必须存在、不得同名。
- **R2 字段名双向**：record 组件不得有 schema 没有的字段；schema 的 `required` 字段不得缺席；
  契约可选字段允许列表投影不返回（与 ADR 0251 同口径）。
- **R3 标量字段类型映射**：复用 `check_console_view_shapes.py` 的 `is_scalar` /
  `expected_java` 单一来源（string / date-time / date / integer[int64|int32|无 format] /
  boolean / 字符串枚举 `$ref`），整数族区分 `int/Integer` 与 `long/Long`；复合形状只判存在。
- **R4 基本类型必填**：`long` / `int` / `boolean` 字段必须在 schema `required` 里；包装类型可空。
- **R5 自证下限（ADR 0165）**：解析到的控制器 ≥ 20（24）、映射方法 ≥ 120（136）、
  record 闭包 ≥ 18（20）、字段 ≥ 150（169）、标量字段 ≥ 140（158）；低于下限或解析失败
  exit 2，字段/类型不一致 exit 1。
- **同名多定义冲突直接报红**：`app` 包内非 `ConsoleViews` 的同名 record 若有多份不同字段定义且
  落入响应闭包，无法唯一配对契约，按差异 exit 1 列出来源文件；相同字段定义的多份（如多个
  控制器的 `IdResponse`）合并放行。闭包外同名记录（如 `SettlementStatement.Item` /
  `Detail`）不参与。

**同步修契约与前端类型**：

- `docs/openapi.yaml` 的 `ReconTicket` 补 `resolvedBy` / `resolvedAt`（均 `nullable: true`、
  不进 `required`——`OPEN` 工单尚无处理记录时后端返回 null）；
- `yichen-pay-console/src/api/types.ts` 的 `ReconTicket` interface 同步补
  `resolvedBy?: string | null` / `resolvedAt?: string | null`，与契约同名同可选性。

## 首跑实测

首跑（修契约前）退出码 1，命中 2 处真实缺口：

```
[FAIL] 控制器响应 record 与契约 schema 不一致：2 处（ADR 0252）
  - ReconTicket：响应 record 有 resolvedAt、契约没有——后端返回了但文档查不到，按契约写代码的调用方拿不到（ADR 0252）
  - ReconTicket：响应 record 有 resolvedBy、契约没有——后端返回了但文档查不到，按契约写代码的调用方拿不到（ADR 0252）
```

契约与前端同步补齐后基线通过（零既有漂移）：

```
[OK] 控制器响应 record 与契约 schema 一致：20 组 / 169 个字段（158 个标量逐字段比类型）；
     24 个控制器 / 136 个映射方法递归展开的 20 个 record 全部配对，字段名双向相等（契约可选
     字段允许投影缺席）、基本类型字段均在 required 里（ADR 0252）
```

## 反向验证

`/tmp/m204_rev.py`，基线、复位与 18 组变异 / 正对照全部符合预期（基线 / P1 / 复位 exit 0）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| BASELINE | 当前仓库状态 | exit 0：20 组 / 169 字段 / 158 标量 |
| V1 | `PaymentApplicationService.PaymentDetail.merchantOrderNo` 改名 `orderNo` | exit 1：响应 record 多字段 + required 缺失 |
| V2 | 删除 `InvoiceDetail.id` 组件 | exit 1：契约 required 字段缺失 |
| V3 | `PlanDetail.amountMinor` 由 `long` 改 `String` | exit 1：整数族类型错配 |
| V4 | `PlanDetail.createdAt` 由 `Instant` 改 `String` | exit 1：date-time 类型错配 |
| V5 | `BatchSummary.bizDate` 由 `LocalDate` 改 `String` | exit 1：date 类型错配 |
| V6 | 控制器新增返回未配对 `GhostResponse` record | exit 1：没有配对契约 schema |
| V7 | `ALIASES` 的 `ImportResult` 指向不存在的 schema | exit 1：别名目标缺失 |
| V8 | 把 `ChannelStatementImportService.ImportResult` 改名 | exit 1：返回类型找不到 record + 别名源丢失 |
| V9 | 删掉契约 `BatchSummary` 的 `required` 数组 | exit 1：3 个基本类型字段未进 required |
| V10 | 把契约 `PlanDetail.properties` 清空 | exit 1：契约 schema 解不出字段 |
| V11 | `MIN_CONTROLLERS` 抬到 99 | exit 2：控制器/方法解析退化 |
| V12 | `MIN_SCALAR_FIELDS` 抬到 9999 | exit 2：标量解析退化 |
| V13 | 删掉契约 `ReconTicket.resolvedBy`（首跑缺口） | exit 1：响应 record 多字段 |
| V14 | `PlanDetail.priceVersion` 由 `Integer` 改 `int` | exit 1：基本类型未进 required |
| V15 | `PlanChangeQuote.effective` 由 `String` 改 `boolean` | exit 1：String vs boolean |
| V16 | 在控制器里再定义一份不同字段的 `PlanDetail` | exit 1：同名 record 定义冲突 |
| V17 | 控制器返回类型写成 `UnknownResponse`（无 record 定义） | exit 1：返回类型找不到 record |
| V18 | 去掉 `PaymentDetail → OpenPaymentDetail` 别名 | exit 1：误配控制台 `PaymentDetail` schema（缺 required 字段） |
| P1 | 给契约 `BatchSummary` 加一个可选字段、record 不返回 | exit 0：契约可选字段允许投影缺席 |
| RESET | 全部变异复位后重跑 | exit 0：基线恢复 |

## 关键取舍

- **新增脚本而不是扩展 `check_console_view_shapes.py`**：后者只读一个 `ConsoleViews.java`，
  这里要遍历控制器、读全部 `app` Java 文件并递归展开响应闭包，职责与解析入口不同；新脚本
  复用它的 `java_records` / `is_scalar` / `expected_java` 作为单一来源，避免类型族表再抄一份。
- **以控制器返回类型为锚点，而不是全仓 record 与契约同名即配对**：全仓扫描会把
  `AuditLogRepository.AuditLogPage` 这类内部记录误报成缺 `page` / `size`；只从控制器返回类型
  递归展开，既覆盖真正会被序列化的响应，又不误伤内部流转结构。
- **同名自动 + 显式别名，不按字段集猜**：`PaymentDetail` 在契约里同时存在控制台 schema 与
  开放 API `OpenPaymentDetail`；显式别名把 service record 指到 `OpenPaymentDetail`，并能反证
  源 record、目标 schema 与非同名。去掉别名后脚本会按同名误配并报红（V18）。
- **返回类型叶类型名必须落到 app record**：否则控制器改成返回别的包里的 DTO / 拼错类型名时，
  闭包会悄悄变空、脚本仍报 OK；容器 / 框架包装用显式白名单（`List` / `ResponseEntity` /
  `PageResponse` 等）跳过。
- **复合形状只判存在、不比类型**：与 M203 一致；嵌套字段通过响应闭包递归展开成一等 record，
  仍逐个守字段名和标量类型，而不是只看外层顶层字段。
- **同步修发现的两处契约缺口**：`ReconTicket` 后端一直返回 `resolvedBy` / `resolvedAt`，
  契约与前端类型都没写；补成可选可空字段，不把 OPEN 工单可能为 null 的字段误列为 required。

## 已知限制

- 只扫 `app` 包内控制器的映射方法签名；返回 `Map<String, Object>`、`Object`、`byte[]` 等
  非 record 形态无法做字段级配对。
- 只展开返回 record 字段类型里能解析到 `app` 包 record 的类型；跨模块 DTO 不在本守卫范围。
- 响应闭包内同名 record 有多种不同字段定义时直接报红，不做命名空间消歧（目前无这种响应）。
- 复合字段仍只判存在、不递归比嵌套结构类型；`nullable` 与 Java 包装类型的对应关系仍不检查。
- 别名语义是否真的相同由登记理由与评审负责；脚本只反证源 record 在闭包、目标 schema 存在
  且非同名。

## 影响

- 新增 `scripts/check_controller_response_shapes.py`（第 81 个脚本，CI console job 在
  `check_console_view_shapes.py` 后运行）。
- `docs/openapi.yaml`：`ReconTicket` 补 `resolvedBy` / `resolvedAt` 两个可选可空字段。
- `yichen-pay-console/src/api/types.ts`：`ReconTicket` interface 同步补两个可选可空字段。
- `docs/operations.md` 新增说明，并同步脚本总数 81、`docs` job 39 + `console` job 42、
  序号 26–81；`docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 登记 M204 / ADR 0252。
