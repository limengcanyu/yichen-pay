# ADR 0257：控制台前端字段类型形状必须与契约 schema 一致

## 背景

控制台前端 `types.ts` 与契约 `docs/openapi.yaml` 之间已经有三道守卫：

- M103 / ADR 0151（M208 / ADR 0256 扩到别名）守**字段名**：120 对结构、849 个字段逐个结构完全相等；
- M109 / ADR 0157（M208 / ADR 0256）守**必填与可空性**：`required` / `nullable` ↔ `?` / `| null`；
- M119 / ADR 0167 只守同名结构里 inline 字面量联合的取值集合。

但字段到底写成了什么**类型形状**仍然无人核对：

- 契约 `amountMinor` 是 `integer`，前端写成 `string`：TS 编译、mock 单测、lint、build、
  `OpenApiContractTest` 与既有守卫全绿，真机上 `toFixed` / 比较 / 排序静默失效；
- 契约 `refunds` 是 `array` 且 `items.$ref = Refund`，前端写成单个 `ConsoleRefund`、
  `ConsolePayment[]` 或 `string[]`：字段名与可缺性不变，页面 `map` 报错或拿到另一个结构；
- 契约字段是对象引用（`manualReview` → `ManualReviewSummary`），前端换成另一个已有 interface；
- 契约 `nullable: true` 与前端 `| null` 任何一侧多写或少写；
- 契约字段带 inline `enum`（或 `$ref` 到字符串枚举 schema），前端写成另一个字的字面量联合，
  或者写成命名类型别名 `LedgerIntegrityIssue`（M119 只认识 inline 联合，不展开命名别名）。

ADR 0256 的「已知限制」已明确把字段类型形状留作后续独立组件；本期补齐这一角。

## 决策

**新增第 85 个脚本 `scripts/check_console_type_shapes.py`，在 CI 的 console job 里运行
（脚本总数 84→85、docs 39 不变、console 45→46），字段级核对控制台前端 `types.ts` 与契约
`components.schemas` 的类型形状。**

- **R1 配对单一来源**：直接读取 `check_console_types_contract.ALIASES`（同名 81 + 显式别名
  28 组 / 39 对，共 120 对），不另抄第二张别名表；别名逐项反证（interface 存在、目标 schema
  存在、不与同名撞车、不重复），配对表失效或低于下限 exit 2。
- **R2 标量映射**：TS `string` ↔ 契约 `string`（含带 `enum` 的字段与字符串枚举 `$ref`；
  TS 写更宽的 `string` 是允许的，例如 `ConsolePayment.status`）；TS `number` ↔ 契约
  `integer` / `number`；TS `boolean` ↔ 契约 `boolean`。
- **R3 字面量域**：TS 字面量联合（含命名类型别名展开）必须与契约字段 `enum` 的取值集合
  **相等**；报错指出哪边多了 / 少了哪个值；契约普通 `string` 字段不接受前端写成字面量收窄
  （取值域没有来源）。
- **R4 对象与数组**：TS 具名类型引用 ↔ 契约 `$ref`（或单 `$ref` 的 `allOf` 可空包装），
  别名目标按同一张 `ALIASES` 解析；TS `T[]` / `Array<T>` ↔ 契约 `type: array` 且必须有
  `items`，元素递归核对（对象引用、标量、字符串枚举 `$ref` 都核）。
- **R5 可空性**：契约 `nullable: true` 与 TS `| null` 双向一致；字段可缺性由 M208 负责，不重复。
- **R6 泛型接口**：纯泛型接口 `PageResult<T>` ↔ 12 个 `XxxPage` 时，`T[]` 元素允许任意类型
  参数，但契约 `items` 仍必须是 `$ref` 对象 schema；数组形态与可空性照常核对。
- **R7 自证下限（ADR 0165）**：契约 schema ≥ 100、TS interface ≥ 80、同名 ≥ 70、配对结构
  ≥ 110（120）、别名配对 ≥ 30（39）、字段 ≥ 800（849）、标量 ≥ 700（739）、数组 ≥ 40（50）、
  对象引用 ≥ 25（32）、字面量 ≥ 20（28）、nullable ≥ 100（155）、命名类型别名 ≥ 2（2）；
  解析失败 / 低于下限 / 配对表失效 exit 2，形状不一致 exit 1。

## 修正的真实漂移

首跑基线报 2 处真实不一致（都是可空性方向），修完归零：

- `docs/openapi.yaml`
  - `LedgerIntegrityFinding.merchantId`：契约 `type: string` 没有标 `nullable: true`，但描述
    明确写「孤儿凭证为 null」，Java `ConsoleViews.LedgerIntegrityFinding(String merchantId)`
    可为 null，前端写 `merchantId?: string | null`；给契约补 `nullable: true`（与同 record 的
    `detail` / `redundantEntryNo` 写法一致，字段仍非 `required`）。
  - `PlanPriceMigrationBatch.required` 补 `merchantId`：数据库迁移
    `V21__add_plan_price_migration.sql` 的 `merchant_id VARCHAR(64) NOT NULL`、Java
    `PlanPriceMigrationService.MigrationBatchView.merchantId` 与
    `PlanPriceMigrationRepository.MigrationBatch.merchantId` 都是非空 `String`，前端测试夹具也
    带 `merchantId: 'MRC-A'`；契约原本漏进 `required`，前端因此写成 `merchantId?: string | null`。
- `yichen-pay-console/src/api/types.ts`
  - `PlanPriceMigrationBatch.merchantId` 改为 `merchantId: string`。
  - `LedgerIntegrityFinding.merchantId` 保持 `merchantId?: string | null`。
- 连带变化：M208 的 `check_contract_required.py` 逐字段核对的必填字段数由 684 增至 685
  （多出 `PlanPriceMigrationBatch.merchantId`）。

覆盖提升但无漂移的写法：`LedgerIntegrityFinding.issue` 与 `LedgerIntegrityBucket.issue` 的
TS 类型是命名类型别名 `LedgerIntegrityIssue`（7 个字面量），新脚本展开别名后与契约 inline
`enum` 完全一致。

## 首跑实测

修完基线输出：

```
[OK] 控制台前端字段类型形状与契约一致：
  配对结构 120 对（同名 81 + 显式别名 39 对），逐字段核对 849 个字段：标量 739 / 字面量 28 / 对象引用 32 / 数组 50（含泛型数组 12）
  可空字段 155 个与契约 nullable 双向一致；对象引用按同一张 ALIASES 解析
```

M103 输出仍为同名 81 / 别名 28 组 39 对 / 契约与 TS 字段各 849 个；M208 输出为 120 对 /
685 个必填字段 / 16 个 required+nullable。

## 反向验证

`/tmp/m209_rev.py` 共 34 项全部符合预期：基线 1 + 复位 1（exit 0）+ 正对照 4（exit 0）+
变异 17（exit 1）+ 退化 11（exit 2）。

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| BASELINE / RESET | 当前仓库状态 | exit 0：120 对 / 849 字段 / 标量 739 / 字面量 28 / 对象 32 / 数组 50 / nullable 155 |
| V01–V03 | TS `ConsolePayment` 的 `amountMinor: number→string`、`merchantOrderNo: string→number`、`id: string→boolean` | exit 1：标量类型不一致 |
| V04 / V05 | `PaymentDetail.refunds` 改成单对象 `ConsoleRefund` / 元素换成 `ConsolePayment[]` | exit 1：数组形态 / 数组元素对象引用不一致 |
| V06 | `ConsolePayment.manualReview` 的 `ManualReviewSummary` 换成 `Merchant` | exit 1：对象引用不一致 |
| V07 / V08 | TS 给 `merchantId` 多写 `\| null` / 契约给 `merchantId` 多写 `nullable: true` | exit 1：可空性不一致（两个方向） |
| V09–V11 | 命名字面量别名写单值 / 契约 inline enum 少 `REFUND` / TS 字面量联合少 `REFUND` | exit 1：字面量取值集合不一致 |
| V12 | `PaymentPage.items.items` 从 `$ref ConsolePayment` 改 `type: string` | exit 1：泛型元素 T 只接受对象 schema `$ref` |
| V13 | `PageResult<T>.items` 从 `T[]` 改成 `T`（12 对一起丢数组，数组字段 50→38） | exit 2：触发数组字段自证下限（38 < 40） |
| V14 | TS 写 `Record<string, number>` | exit 1：无法解析前端类型写法 |
| V15 | 契约 `ConsolePayment.amountMinor` 从 `integer` 改 `string` | exit 1：标量类型不一致 |
| V16 / V17 | `PaymentDetail.refunds` 改 `string[]` / `ConsolePayment.manualReview` 去掉 `\| null` | exit 1：数组元素标量不一致 / 可空性不一致 |
| D1–D9 | 九个自证下限常量逐个抬到 9999 | exit 2：门槛退化 |
| D10 | M103 `ALIASES` 塞入不存在的 `GhostShape → Refund` | exit 2：配对表失效 |
| D11 | 破坏契约 YAML | exit 2：YAML 解析失败 |
| P01 | `refunds: ConsoleRefund[]` 改等价写法 `Array<ConsoleRefund>` | exit 0：数组两种写法等价 |
| P02 | `provider: string \| null` 去掉空格写成 `provider:string\|null` | exit 0：空白不影响判定 |
| P03 | `LedgerIntegrityBucket.issue` 从命名类型别名改成等价内联 7 值联合 | exit 0：别名展开与内联等价 |
| P04 | 只改契约字段描述文字 | exit 0：不误报 |

## 关键取舍

- **新增独立脚本而不是继续扩 M208**：required / nullable 与字段类型形状是两份不同的判定口径，
  各自有独立的配对、变异矩阵和失败信息；复用的只有 M103 的配对表这一份单一来源。
- **TS `string` 允许接契约 enum**：`ConsolePayment.status` 等前端故意不建枚举字面量类型，
  写成更宽的 `string` 不产生运行时风险；只有前端写成字面量联合时才要求取值集合严格相等，
  避免把「宽类型」误报成漂移，同时挡住「窄类型写错值」。
- **命名类型别名展开后再比**：`LedgerIntegrityIssue` 这类 `export type` 是 TS 侧对枚举域的
  命名，必须与 inline 联合同权，否则改别名里一个字就静默漂移。
- **泛型只用规则约束元素形态**：`PageResult<T>.items: T[]` 对应 12 个分页 schema，元素具体
  是谁由每个 `XxxPage` 的契约 `$ref` 决定；脚本只允许 `T` 对 `$ref` 对象 schema，不伪造
  类型参数绑定规则。
- **不查 `format: date` / `date-time`**：TS 侧两者都是 `string`，没有类型级区分；这类格式由
  前后端序列化测试与既有 record 守卫覆盖。

## 已知限制

- 只覆盖 `types.ts` 中与契约配对的响应 interface；不覆盖请求体输入 interface（仍由 M152 / M206
  与 M208 守字段名 / 必填）与组件内联类型。
- 对象引用只比「指向哪个 schema / 别名目标」，不递归展开目标结构的字段（目标本身若在配对集合
  里，会由同一脚本独立核对）。
- TS 侧只识别本仓实际使用的类型语法（标量、字面量联合、命名类型别名、`X[]`、`Array<X>`、
  具名引用、泛型参数、`| null`）；出现 `Record<K, V>`、交叉类型等新写法会 exit 1，明确要求
  扩展解析器而不是静默放过。
- 不检查字段可选性 `?`（M208 已守）、不检查契约 enum 的 `x-enum-source` 溯源（M120 / M129 /
  M130 已守）。

## 影响

- 新增 `scripts/check_console_type_shapes.py`；`.github/workflows/ci.yml` 的 console job 增加一步。
- 修改 `docs/openapi.yaml`（两处漂移修正）、`yichen-pay-console/src/api/types.ts`
  （`PlanPriceMigrationBatch.merchantId`）。
- `docs/operations.md` 增加本节与脚本总数 / job 分布 / 序号；`docs/adr/index.md`、`AGENTS.md`、
  `README.md`、`CHANGELOG.md` 登记 M209 / ADR 0257。
- 脚本总数 84→85，CI job 分布 docs 39 + console 46，序号 26–85。
