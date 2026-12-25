# ADR 0157：契约的 required 必须等于前端类型的「可缺性」

- 状态：已采纳
- 日期：2026-12-25
- 相关：ADR 0151（前端类型与契约字段名）、ADR 0156（契约枚举与状态域）

## 背景

同一个字段，两侧各说一句话：

- `docs/openapi.yaml` 的 `required` 说的是「这个键一定在响应里」，是对 SDK 与第三方的承诺；
- `yichen-pay-console/src/api/types.ts` 的 `field?` 说的是「这个键可能不在」，是前端对自己的承诺。

这两句话必须一致，但没有任何东西比对它们。ADR 0151（M103）比字段**名**，ADR 0156（M108）
比枚举**取值**，可选性是同一条链上剩下的最后一维。两种方向都会静默失效：

- **契约说必填、前端标可选**：前端到处写 `?.` 和 `|| '-'`，把「一定在」的字段当「可能不在」。
  上游真出问题时页面显示占位符而不是报错，没人发现。
- **契约说可缺、前端当必填**：前端直接 `.map` / `.toFixed()`。单测 270 例全部 mock 掉 `http`
  （mock 数据自带字段）、lint、build、契约守卫四道关卡全绿，真机上一缺字段就是 `TypeError`。

## 决策

新增 `scripts/check_contract_required.py`，沿用 ADR 0151 的「只比同名结构」口径（名字不同时
无法可靠配对，硬配会误报），再按 `required` / `nullable` 与 `?` / `| null` 两个维度分别判定。

### 一、四个象限各有确定的期望

| 契约 | 前端 | 判定 |
|---|---|---|
| `required`、非 `nullable` | `field: T` | ✅ |
| `required`、非 `nullable` | `field?: T` 或 `field: T \| null` | ❌ 键一定在，前端却放行了缺失 |
| `required` + `nullable` | `field: T \| null` | ✅ |
| `required` + `nullable` | `field?: T \| null` | ❌ 值可为 null 不等于键可能不存在 |
| 非 `required` | `field?:` 或 `T \| null` | ✅ 两种都是「可能缺」的表达 |
| 非 `required` | `field: T` | ❌ 契约说可能缺，前端当必填 |

关键在于把 `?` 与 `| null` 当成两件事：前者是「键可能不在」，后者是「键在、值可能是 null」。
契约侧的 `required` 与 `nullable` 正是这两个维度的镜像，混成一个「宽松」标志就判不准。

### 二、只比显式声明了 `required` 的结构

契约里 **没写** `required` 不等于「所有字段都可缺」——那只是这条 schema 没表态。拿它当基准会把
半个仓库打红（实测 24 处，全部是「契约没表态」而非「前端写错」）。所以基准是「该 schema 声明了
`required` 列表」，此时「不在列表里的字段」才是契约明确说的「可能缺」。

### 三、守卫

契约 schema 数 < 100、TS interface 数 < 80、同名结构 < 70、声明了 required 的同名结构 < 60
即失败（退出码 2）。最后一条最要紧：如果把 `required:` 全写错，前三项都能过，脚本会「什么都没比」
地报绿。

## 关键取舍

- **与 ADR 0151 一样只比同名结构**：名字不同时（`Refund` ↔ `ConsoleRefund`）配对靠猜，
  误报比漏报更伤——一个爱误报的脚本很快会被 `# noqa` 掉。
- **`| null` 在「非 required」下算合格**：它虽然没表达「键可能不在」，但至少没把「值一定是非空」
  写死，不会造成 `TypeError`。要它更精确就得把每条 schema 的 `nullable` 都补齐，那是契约侧的活，
  不该由前端兜。
- **只查「可缺性」，不查字段类型**：`number` 写成 `string` 是另一类问题（需要类型系统映射
  OpenAPI 的 `type` / `format` / `$ref`），噪音远大于收益，本轮不做。

## 首跑抓到的缺口（全部修掉）

**契约漏列 required（16 处）**——后端是 Java `record`，Jackson 一定输出所有键，契约却没声明，
使用方按契约写代码就会漏判：

- `PaymentDetail.merchantId`、`PaymentDetail.refunds`
- `Invoice.kind`（DB `NOT NULL DEFAULT 'PERIOD'`）
- `LedgerIntegrityFinding.entryNos`（`splitEntryNos` 空值也返回空 `List`，永不为 null）
- `Subscription.cancelAtPeriodEnd`、`SubscriptionBrief.cancelAtPeriodEnd`
- `OverviewReconStats.oldestOpenSeconds`
- `SettlementMonthStatementBatchItem` 的 `statementId` / `netMinor` / `message`
- `SettlementMonthStatementItemRow` 的 `journalEntryNo` / `reversalEntryNo`
- `SettlementMonthStatementView.merchantName`
- `SettlementMonthlyEvent` 的 `journalEntryNo` / `merchantName` / `reversalEntryNo`

**契约缺 nullable（3 处）**——契约说「一定非空」，实际会为 null：

- `PaymentDetail.provider`：`payment_order.provider` 列可空，普通下单流程先落 `CREATED`
  再 `bindProvider`，两次写库之间控制台看到的就是 `null`。已加 `nullable: true`，
  前端相应改成 `provider: string | null`（原先写成可选，语义偏了）。
- `SettlementMonthStatementView.merchantName`、`SettlementMonthlyEvent.merchantName`：商户名
  是实时查的（`merchantName(...).orElse(null)`），商户查不到时就是 null。

**前端过保守（1 处）**——`SubscriptionDetail.trialEnd`：`subscription.trial_end` 是 `NOT NULL`，
后端一定会给，前端写成 `trialEnd?: string | null` 会让详情页对「一定有的试用结束时间」做无意义判空。
已改 `trialEnd: string`。

## 已知限制

- 契约里 schema **没有任何** `required` 时该结构不参与比对（理由见「只比显式声明」）。
- 只比 `properties` 一级字段，不比数组 `items` 里的内联结构。
- `nullable` 依赖两种写法：多行 `nullable: true` 与行内 flow `{type: string, nullable: true}`；
  OpenAPI 3.1 的 `type: [string, 'null']` 不识别（本仓库是 3.0.3）。
- 不校验类型正确性（`number` vs `string`），见上文取舍。

## 验证

脚本终态：同名结构 80 个（其中 76 个声明了 `required`），逐个核对 **428 个必填字段**的「可缺性」，
其中 `required + nullable` 的 12 个字段前端一律写成 `field: T | null`。

六处反向验证全部按预期变红并已还原：

1. `PaymentDetail.amountMinor` 改成可选 → 「契约要求必填（非 nullable），types.ts 标了 `?`」；
2. `PaymentDetail.currency` 加 `| null` → 「契约是必填且非 nullable，types.ts 写了 `| null`」；
3. 契约把 `amountMinor` 移出 `required` → 「契约没写进 required，types.ts 却是必填非空」；
4. 契约把 `SettlementMonthlyEvent.journalEntryNo` 的 `nullable` 去掉 → 「契约必填非 nullable 但前端写了 `| null`」；
5. 前端把 `SettlementMonthlyEvent.merchantName` 改成可选 → 「required + nullable 的字段标了 `?`」；
6. 把契约里所有 `required:` 改成 `require:` → 守卫「只有 0 个声明了 required（预期 ≥ 60）」退出码 2。

前端四项同时复跑：`npm run test` 270 例全绿、`lint` / `format:check` / `build` 通过
（`trialEnd` 收紧成必填后，所有 spec mock 都不需要改——说明它们本来就都提供了该字段，
这也是「前端过保守」而非「后端会缺」的反证）。
