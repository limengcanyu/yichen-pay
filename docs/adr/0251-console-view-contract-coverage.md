# ADR 0251：控制台视图 record 与契约 schema 必须全量配对

## 背景

ADR 0185 引入 `scripts/check_console_view_shapes.py`，把后端 `ConsoleViews.RefundRow` 与契约
`Refund` 比过一遍，但当时只登记了退款这一组，理由是「上百个 record 逐个判断会把一期变成重构
契约层」。这个取舍留下一个洞：`ConsoleViews.java` 里 **117 个 record 只有 1 个被比过**，
其余 116 个（支付行 / 支付详情 / 对账行 / 总览 / 账本 / 结算 / 月报 / 订阅 / 账单 / 商户 /
密钥 / Webhook……）在契约里也各有对应 schema，却没有任何脚本读过后端 record 的字段名。

`OpenApiContractTest` 只反射控制器的路径与方法，不看返回 record 的字段；前端守卫
`check_console_types_contract.py` 比的是 **TS interface ↔ 契约**，也不看后端。于是「后端改了
`ConsoleViews.PaymentRow` 的字段名、契约没改」这类漂移，所有测试、静态守卫与构建全绿，按契约
写代码的调用方却拿不到那个字段。本轮把这一层铺开，首跑就挖出两批真实契约缺口：

1. **契约 `Subscription` 漏 5 个后端实际返回的字段**（`periodUnit` / `periodLength` /
   `periodAnchorDay` / `pendingPlanCode` / `pendingAmountMinor`）。`ConsoleViews.SubscriptionRow`
   有这 5 个组件、`GET /api/console/billing/subscriptions` 的 `items` 引用 `Subscription`，
   契约与前端 `Subscription` interface 都没写。账期规则快照与待生效变更（ADR 0049 / 0051）
   在订阅列表响应里真实存在，按契约解析的外部调用方完全看不到。
2. **5 个控制台月报 schema 没有 `required` 数组**（`SettlementMonthStatementCoverageRow` /
   `CoverageView` / `DriftTotals` / `DriftField` / `DriftScanView`），后端 record 的
   `boolean` / `int` / `long` 组件在 Java 里不可能为 null，前端 interface 也把字段全写成非可选
   （可空字段写 `| null` 而不是 `?`），契约却把全部字段声明成可选。`DriftView` 同样漏写
   `required`（它的组件没有基本类型，首跑没报，但前端 8 个字段也是必填，本轮一并补上）。

## 决策

**扩展既有 `scripts/check_console_view_shapes.py`（不新增脚本，总数仍 80、CI 仍只在 console
job 跑一次），从「只登记退款一组」改成「`ConsoleViews.java` 全部 117 个 record 必须被契约覆盖」。**

- **R1 登记完备**：`ConsoleViews.java` 每个 record 必须配对契约 schema——同名自动配对；
  名字不同但结构相同的写进 `ALIASES`（本期 24 组，逐条注明理由，例如 `PaymentRow → ConsolePayment`、
  `MerchantRow → Merchant`、`RefundRow → Refund`、`PlanRow → PlanDetail`、`SubscriptionRow → Subscription`）。
  `ALIASES` 条目必须命中真实 record、目标 schema 必须存在、不得与同名配对重复。
  `ConsoleViews.java` 新增一个未配对的 record 立刻报红。
- **R2 字段名双向**：record 组件不得有 schema 没有的字段（后端返回了、文档查不到）；schema 的
  **required** 字段不得缺席（契约承诺一定在、后端不返回）。schema 的**可选**字段允许列表投影
  不返回——`PlanRow` 是 `PlanDetail` 的严格子集（`priceId` / `priceVersion` /
  `priceEffectiveFrom` 三个可选字段不在列表行里），不能因为子集关系逼契约拆出第二份 schema。
- **R3 标量类型映射**：`string` / `date-time` / `date` / `integer[int64|int32|无 format]` /
  `boolean` / 指向字符串枚举的 `$ref` 逐字段比类型；整数族区分 `int/Integer` 与 `long/Long`，
  契约未写 `format` 时两种整数宽度都接受（仍拒绝 String 之类非整数类型）。对象 / 数组 /
  `allOf` 等复合形状只判存在、不比类型（ADR 0185 的取舍）。
- **R4 基本类型必填**：record 用 `long` / `int` / `boolean` 的字段必须在 schema `required` 里；
  包装类型（`Long` / `Integer` / `Boolean`）可空，不必进 required。
- **R5 自证下限（ADR 0165）**：record ≥ 110（当前 117）、字段 ≥ 650（当前 723）、标量字段 ≥ 500
  （当前 662）；低于下限或 `ConsoleViews.java` 解析不出足够 record 时退出码 2，不许「0 个视图
  全合规」；字段缺失 / 类型错配退出码 1。

同步修契约与前端：

- `docs/openapi.yaml` 的 `Subscription` 补 5 个字段（按 `SubscriptionDetailView` 的写法：
  `nullable: true`、不进 required、`periodUnit` 补 `x-enum-source: enum:PeriodUnit`）；
- 6 个月报相关 schema 补 `required`（属性全列，与前端非可选性一致；`DriftView.current` 仍为
  `nullable: true`，`required + nullable` 对应前端 `T | null` 的写法）；
- `yichen-pay-console/src/api/types.ts` 的 `Subscription` interface 补 5 个可选可空字段，
  与契约保持同名同可选性。

## 首跑实测

按新口径铺开首跑 26 处不一致（5 处 `SubscriptionRow` 多字段 + 21 处月报 schema 基本类型未进
`required`）；上述契约 / 前端修完后基线通过（零既有漂移）：

```
[OK] 控制台视图 record 与契约 schema 一致：117 组 / 723 个字段（662 个标量逐字段比类型）；
     ConsoleViews.java 的 117 个 record 全部配对，字段名双向相等（契约可选字段允许列表投影缺席）、
     基本类型字段均在 required 里（ADR 0251）
```

## 反向验证

`/tmp/m203_rev.py`，基线、复位与 17 组变异 / 正对照全部符合预期（基线 / 复位 exit 0）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V1 | `PaymentRow.merchantOrderNo` 改名 `orderNo` | exit 1：视图 record 多字段 |
| V2 | 删除 `PaymentRow` 的 required 字段 `merchantOrderNo` | exit 1：契约 required 字段缺失 |
| V3 | `PaymentRow.amountMinor` 改成 `String` | exit 1：整数族类型错配 |
| V4 | `PaymentRow.currency` 改成 `Instant` | exit 1：String vs date-time |
| V5 | `DailyStatRow.date` 改成 `String` | exit 1：LocalDate vs String |
| V6 | 新增未配对的 `GhostView` record | exit 1：没有配对契约 schema |
| V7 | `ALIASES` 指向不存在的 schema | exit 1：别名目标缺失 |
| V8 | 把 `CsrfResponse` 改名（别名记录的 record 被删） | exit 1：别名找不到 record |
| V9 | 删掉 `CoverageView` 的 required 数组 | exit 1：6 个基本类型字段未进 required |
| V10 | 把 `DriftTotals.properties` 清空 | exit 1：契约 schema 解不出字段 |
| V11 | `MIN_VIEWS` 抬到 200 | exit 2：解析退化按退出码 2 |
| V12 | `MIN_SCALAR_FIELDS` 抬到 9999 | exit 2：标量解析退化按退出码 2 |
| V13 | 删掉契约 `Subscription.periodUnit` | exit 1：`SubscriptionRow` 多字段（守住首跑缺口） |
| V14 | `ReconTicketRow.localAmountMinor` 由 `Long` 改成 `long` | exit 1：基本类型未进 required |
| V15 | `CsrfResponse.token` 由 `String` 改成 `boolean` | exit 1：String vs boolean |
| V16 | 删掉 `CoverageRow` 的 required 数组 | exit 1：基本类型未进 required |
| P1 | 给契约 `PlanDetail` 加一个可选字段、record 不返回 | exit 0：可选字段允许列表投影缺席 |
| P2 | 同名配对与别名配对共存（基线本身） | exit 0：不误报重复配对 |

## 关键取舍

- **不新增脚本**：`check_console_view_shapes.py` 本来就在 CI console job 里，扩展口径即可；
  脚本总数与登记簿不变。
- **同名自动配对 + 显式别名，不按字段集自动猜**：本轮实测 `ConsoleDailyStats` 与
  `ConsoleReconciliationDaily` 等结构字段名相同、只能靠嵌套元素区分，自动配对会误报；显式的
  `ALIASES` 必须逐条写理由且可反证（源 record 存在、目标 schema 存在、非同名）。
- **允许列表投影少于契约可选字段**：`PlanDetail` 的 price* 是「详情有、列表可能没有」的可选
  字段，同一 schema 被详情和列表共用；强制 record 字段集与 schema 完全相等会逼出重复 schema，
  而 required 字段缺席仍然会红。
- **复合形状只判存在**：`manualReview` / `rows` / `items` / `paymentMethod` 等对象和数组不递归
  展开，避免脚本变成第二个契约解析器；它们的嵌套元素由前端类型守卫、分页元素守卫与各自的
  契约枚举守卫覆盖。
- **包装类型不要求必填、基本类型必须必填**：Java `Long` 可空、`long` 不可能为 null，这是
  「契约有没有如实写出必填性」的可判定信号。
- **把发现的契约缺口一并修掉**：M203 不是只加守卫——`Subscription` 漏 5 字段与 6 个 schema
  漏 `required` 会让外部调用方按文档拿不到字段或以为字段可能缺席，必须在同一里程碑收口；
  前端 `types.ts` 同步补字段，避免契约与前端类型再次漂移。

## 已知限制

- 只比 `ConsoleViews.java` 里的 record；控制器方法直接返回嵌套对象、或控制台包下其他文件里
  的 record（如 `ConsoleViews` 之外的私有 record）不在扫描范围。
- 复合字段只判存在，不比对象/数组内部元素的类型与形状；`Map` / 泛型容器不展开。
- 只比字段名、标量类型、基本类型必填性；不检查 `nullable` 与 Java 包装类型的对应关系
  （`String` 与 `String` 都可空，`Integer` 与 `int` 的差别只从 basic type 体现）。
- 别名是否「语义真的相同」由登记理由与评审负责，脚本只反证源记录与目标 schema 都存在。

## 影响

- `scripts/check_console_view_shapes.py`：全量配对 + 别名表 + 类型族映射 + 自证下限，输出从
  「1 组 8 字段」变为「117 组 723 字段 / 662 标量」。
- `docs/openapi.yaml`：`Subscription` 补 5 个可选可空字段；`SettlementMonthStatementCoverageRow` /
  `CoverageView` / `DriftTotals` / `DriftField` / `DriftScanView` / `DriftView` 补 `required`。
- `yichen-pay-console/src/api/types.ts`：`Subscription` interface 补 5 个可选可空字段。
- `docs/operations.md` 新增说明；`docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md`
  登记 M203 / ADR 0251。
