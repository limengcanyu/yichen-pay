# ADR 0256：契约必填与前端可选性的守卫必须覆盖显式别名

## 背景

M103 / ADR 0151 建立 `check_console_types_contract.py` 时只比同名结构；M137 / ADR 0185 与
M138 / ADR 0186 给字段名比对加了显式别名表 `ALIASES`（`ConsoleRefund → Refund`、
`PaymentMethodDetail → SubscriptionPaymentMethod`、`PageResult → 12 个 XxxPage` 等 28 组 /
39 对），字段名守卫从此覆盖了改名结构。

但 M109 / ADR 0157 的 `check_contract_required.py`（契约 `required` / `nullable` ↔ 前端
`field?` / `| null`）一直沿用最初「只比同名结构」的口径，没有跟上 `ALIASES`。改名结构上的
可选性与可空性从未被任何守卫核对过：

- **契约说必填、前端标可选 / 可空**：前端到处写 `?.` 与 `|| '-'`，真出现缺失时页面静默显示
  占位符；或反过来，契约没要求必填、前端却当必填，真机上缺字段就是 `TypeError`；
- **整张响应 schema 没写 `required`**：旧口径把「没写 `required`」当成「契约没表态」放过，
  于是整张 schema 的可缺性没有任何东西可核对，前后端怎么写都绿；
- 前端 `types.ts` 的 `PaymentBrief` 既有一个独立 interface，又因为文档注释与 `export interface`
  写在同一行，被两个守卫的正则同时漏掉；M103 还把 `PaymentBrief` 放进 `UNPAIRED_SCHEMAS`
  写着「前端不单独建类型」，这个豁免本身已经过时。

首跑扩展后的守卫抓到 4 条真实不一致（展开到字段是 10 处）：

- `PaymentMethodDetail`（契约 `SubscriptionPaymentMethod`）：契约 schema 完全没有 `required`，
  后端 record 与前端类型里 6 个非空字段（`id` / `subscriptionId` / `provider` / `status` /
  `createdAt` / `updatedAt`）没有被契约承诺为必填；
- `Plan`（契约 `PlanDetail`）.`merchantId`：契约与数据库 `plan.merchant_id NOT NULL` 都是必填
  非空，前端却写成 `merchantId?: string | null`；
- `ConsoleRefund`（契约 `Refund`）.`merchantOrderNo`：前端必填非空，契约 `required` 漏写；
- `RefundOverview`（契约 `RefundDetail`）.`merchantOrderNo`：同上，详情 schema 也漏写。

这些漂移不会让 TypeScript 编译、前端单测（全 mock `http`）、lint、build、`OpenApiContractTest`
或既有 84 个静态守卫失败。

## 决策

**不新增脚本，扩展既有 `scripts/check_contract_required.py`（仍在 CI docs job 运行，脚本总数
仍为 84），把配对集合收敛到与 M103 同一张 `ALIASES` 表，并要求配对的响应 schema 必须显式声明
`required`。**

- **R1 配对集合单一来源**：同名结构（`PaymentBrief` 修正后 81 个）+ 直接读取
  `check_console_types_contract.ALIASES` 的显式别名配对（28 组 / 39 对），共 120 对；别名逐项
  反证：interface 存在、目标 schema 存在、不与同名配对撞车、不得重复登记；配对表失效或数量
  低于下限 exit 2，不静默跳过。
- **R2 配对响应 schema 必须声明 `required`**：不再把「没写 `required`」当成不表态放过；配对到
  前端 interface 的响应 schema 缺少 `required` 列表即报红。`SubscriptionPaymentMethod` 因此被
  抓出并补齐 6 个非空必填字段（`brand` / `last4` / `expMonth` / `expYear` 仍为可选可空）。
- **R3 必填可缺性双向核对（覆盖别名）**：
  - `required` 且非 `nullable` ⇒ 前端必须 `field: T`（不可 `?`，不可 `| null`）；
  - `required` 且 `nullable` ⇒ 前端必须 `field: T | null`（不可 `?`）；
  - 非 `required` ⇒ 前端必须可缺（`field?` 或 `| null`），写成必填非空即报红；
  - 报错文案带配对标签（`ConsoleRefund（契约 Refund）.merchantOrderNo`），差异 exit 1。
- **R4 解析器覆盖同行注释接口**：`IFACE` 正则允许 `/** ... */ export interface` 同行声明；
  `types.ts` 同时把 `PaymentBrief` 的注释与声明拆成两行，并删除 M103
  `UNPAIRED_SCHEMAS` 中已过时的 `PaymentBrief` 豁免。M103 因此从 80 同名 / 840 字段变为
  81 同名 / 849 字段（`types.ts` 124 个 interface，契约侧未配对豁免 38 → 37）。
- **自证下限（ADR 0165）**：schema ≥ 100、interface ≥ 80、同名结构 ≥ 70、配对结构 ≥ 110（120）、
  显式别名配对 ≥ 30（39）、声明了 `required` 的配对 ≥ 110（120）；低于下限或配对表失效 exit 2，
  差异 exit 1。

## 修正的真实漂移

- `docs/openapi.yaml`
  - `SubscriptionPaymentMethod` 增加
    `required: [id, subscriptionId, provider, status, createdAt, updatedAt]`；
  - `Refund.required` 补 `merchantOrderNo`；
  - `RefundDetail.required` 补 `merchantOrderNo`。
- `yichen-pay-console/src/api/types.ts`
  - `Plan.merchantId` 从 `merchantId?: string | null` 改为 `merchantId: string`；
  - `PaymentBrief` 的注释与 `export interface` 拆行，恢复被两个解析器识别。
- `scripts/check_console_types_contract.py`：`IFACE` 正则兼容声明前同行注释；删除
  `UNPAIRED_SCHEMAS` 里过时的 `PaymentBrief` 豁免。
- `scripts/check_contract_required.py`：扩为别名配对 + required 必须显式声明。

## 首跑实测

修完基线输出：

```
[OK] 契约 required 与前端可选性一致：
  配对结构 120 对（同名结构 81 个 + 显式别名 39 对；其中 120 对声明了 required），逐个字段核对 684 个必填字段的「可缺性」
  其中 required + nullable 的 16 个字段，前端一律写成 `field: T | null`（不可写成可选）
```

M103 同次输出同名结构 81 个 / 显式别名 28 组 39 对 / 契约与 TS 字段各 849 个，全部相等。

## 反向验证

`/tmp/m208_rev.py`，基线、复位与 11 组变异 / 4 组下限退化 / 2 组正对照共 19 项全部符合预期
（BASELINE / P1–P2 / RESET exit 0；V1–V11 exit 1；D1–D4 exit 2）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| BASELINE | 当前仓库状态 | exit 0：120 对 / 684 个必填字段 / 16 个 required+nullable |
| V1 | `Refund.required` 删 `merchantOrderNo` | exit 1：`ConsoleRefund（契约 Refund）.merchantOrderNo` 契约没写进 required |
| V2 | `RefundDetail.required` 删 `merchantOrderNo` | exit 1：`RefundOverview（契约 RefundDetail）.merchantOrderNo` |
| V3 | `PlanDetail.required` 删 `merchantId` | exit 1：`Plan（契约 PlanDetail）.merchantId` 反向缺失 |
| V4 | 删掉 `SubscriptionPaymentMethod` 整条 `required` | exit 1：契约 schema 没有声明 required |
| V5 | `Plan.merchantId` 改成 `?` | exit 1：契约要求必填但 TS 标可选 |
| V6 | `Plan.merchantId` 加 `| null` | exit 1：契约必填非 nullable 但 TS 写了 `| null` |
| V7 | `ConsolePayment.id` 加 `| null` | exit 1：同名结构必填非 nullable 的 null 漂移 |
| V8 | `PaymentDetail.provider`（required+nullable）改 `?` | exit 1：required+nullable 字段不可标可选 |
| V9 | `PaymentDetail.channelTradeNo`（非 required）改必填 | exit 1：契约可选字段 TS 当必填非空 |
| V10 | 别名 `ConsoleRefund.amountMinor` 改可选 | exit 1：别名配对上的 required 字段被标可选 |
| V11 | `PaymentBrief.required` 加 `provider` | exit 1：`PaymentBrief` 确实纳入检查（不再被豁免漏掉） |
| D1 | `MIN_PAIRS` 抬到 200 | exit 2：配对口径退化 |
| D2 | `MIN_ALIAS_PAIRS` 抬到 50 | exit 2：别名表退化 |
| D3 | `MIN_REQUIRED_PAIRS` 抬到 200 | exit 2：解析器或契约结构变了 |
| D4 | M103 `ALIASES` 塞一个 `GhostView → Refund` | exit 2：配对表失效（interface 不存在） |
| P1 | `SubscriptionPaymentMethod.required` 改成换行续行写法 | exit 0：两种 required 写法等价 |
| P2 | `Plan` 字段加尾随分号 | exit 0：TS 字段尾部分号不影响解析 |

## 关键取舍

- **扩展现有脚本而不是新增第 85 个**：required / nullable 本来就是 ADR 0157 的职责，别名是
  同一份配对事实的延伸；复用 M103 的 `ALIASES` 单一来源，不复制第二张别名单，也不新增 CI step。
- **配对响应 schema 必须声明 `required`**：ADR 0157 当初的「没写 required 就当不表态」等于给
  `SubscriptionPaymentMethod` 这类整张漏写留了后门；响应结构是给调用方的承诺，必须显式给出
  必填集合。request 体 schema 不在本脚本的配对范围，不受影响。
- **只处理「能不能缺 / 能不能为 null」，不处理字段类型形状**：TS `string` / `number` / 对象 /
  数组元素与契约 schema 的类型匹配仍没有守卫，留作后续独立组件，不在本期混做。
- **修 `PaymentBrief` 解析而不是扩豁免**：一个真实 interface 被打上「前端不单独建类型」的陈旧
  豁免会让它的 required 与类型永远失守；宁可让 M103 多守 9 个字段，也不保留假豁免。

## 已知限制

- 只覆盖控制台前端 `types.ts` 的 `export interface` 与契约 `components.schemas` 的配对；不覆盖
  前端组件内联类型、`api/console.ts` 的调用签名或请求体输入类型（请求体字段仍由 M152 / M206）。
- 只核对必填 / 可空性；TS 字段类型形状（标量族、对象引用、数组元素）仍未比对。
- 依赖 M103 的 `ALIASES` 表作为单一来源；如果 M103 把某个别名删掉，本脚本就不再守那一对
  （但 M103 自己会因为未配对结构未登记而报红）。

## 影响

- 修改 `scripts/check_contract_required.py`、`scripts/check_console_types_contract.py`、
  `docs/openapi.yaml`、`yichen-pay-console/src/api/types.ts`。
- `docs/operations.md` 增加本节说明；`docs/adr/index.md`、`AGENTS.md`、`README.md`、
  `CHANGELOG.md` 登记 M208 / ADR 0256。
- 脚本总数保持 84，CI job 分布不变（docs 39 + console 45）。
