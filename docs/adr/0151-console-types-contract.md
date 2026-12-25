# ADR 0151：控制台前端类型与控制台响应契约的字段必须双向一致

- 状态：已采纳
- 日期：2026-12-25
- 关联：ADR 0142（前端调用路径命中契约）、ADR 0147（方法 + 路径二元组命中契约）、ADR 0052（按比例账单）

## 背景

控制台前端的类型层 `yichen-pay-console/src/api/types.ts` 有 123 个 `export interface`，
契约 `docs/openapi.yaml` 的 `components.schemas` 有 171 个 schema。两边的字段名靠人肉对齐，
三道现有防线都碰不到它：

- **前端单测**（25 个文件 / 270 例）把 `http` 全量 mock 掉，返回的是**测试自己按 TS 类型手写的对象**。
  类型写错，测试跟着一起错，照样绿；
- **`vue-tsc --noEmit`** 只校验「前端代码内部自洽」：读一个类型里没声明的字段会报错，但类型本身
  与后端真实返回无关；
- **`OpenApiContractTest`**（ADR 0004 起）只反射控制器映射，比的是**路径与 HTTP 方法**；
  M94 / M99 又把前端调用侧的方法 + 路径补齐了。到这一步，「哪个接口存在」是对的，
  「接口返回的 JSON 里有哪些字段」仍然**没有任何人比**。

后果同 M92–M102 那一族：构建全绿，线上取字段拿到 `undefined`。典型三种形态——

1. 后端返回了、契约没写、前端类型也没写：外部按契约写代码，字段查不到也没法用；
2. 后端返回了、契约写了、前端类型没写：前端只能靠 `as any` 断言绕过；
3. 前端类型写了、后端根本不返回（常由 `extends` 带进来）：类型说谎，编译期看不出来。

**首跑就抓到 3 处真实缺陷**（全部是第 1 / 3 类）：

- `Invoice`：后端 `ConsoleViews.InvoiceRow` 第三个字段就是 `String kind`，契约与前端类型都缺；
- `LedgerIntegrityFinding`：后端有 `redundantEntryNo`（ADR 0130 决策 5）与 `entryNos`（ADR 0131），契约缺；
- `PaymentDetail`：契约缺 `refunds` 与 `merchantId`；前端 `PaymentDetail extends ConsolePayment` 因而
  带上了列表行才有的 `manualReview`（人工结案标记，ADR 0119），而详情响应并不返回它。

## 决策

新增 `scripts/check_console_types_contract.py`（纯 stdlib，3.9+ 兼容），比对**同名结构**的字段集合：

1. 契约侧：解析 `docs/openapi.yaml` 的 `components.schemas`，取每个 schema 的 `properties:` 块。
   字段行缩进恰好 8；**同时兼容 `name: {type: string}` 这种行内 flow 写法**，缩进 ≤ 6 视为离开
   `properties` 块；`allOf` / `$ref` 组合不展开（组合结构不纳入比对集合）；
2. 前端侧：解析 `types.ts` 的 `export interface X { ... }`，取一层缩进的字段名；`extends` 的父接口
   **递归合并**（父也在同名集合里时一并比，所以继承来的多余字段会被抓到）；
3. 两侧按结构名取交集，逐个做**双向差集**，两类差异分别给不同文案：
   - 契约有、TS 无 → 「后端返回了但前端类型没写，取字段只能靠断言」
   - TS 有、契约无 → 「外部按契约写代码会漏字段，文档里也查不到」
4. 三条守卫，防止解析器静默退化（同 ADR 0149、0150 的守卫范式）：
   `MIN_SCHEMAS=100`（契约侧 schema 数）、`MIN_INTERFACES=80`（TS 侧 interface 数）、
   `MIN_COMMON=70`（同名结构数）。任一项跌破即失败，提示「解析器或文件结构变了」；
5. 只报不修。字段没有类型级校验（见「已知限制」），指到具体结构名与字段名即可人工判。

`PaymentDetail` 在前端**改为不继承 `ConsolePayment`**，显式声明 12 个字段（含 `merchantId`、
`refunds`，不含 `manualReview`）。已确认 `PaymentDetailView.vue` 不读 `manualReview`
（只有列表行 `PaymentListView.vue` 读，属 `ConsolePayment`，不受影响）。

CI 的 console job 末尾加一步「校验前端类型与控制台响应契约字段一致」，与 M94 / M99 那两步同型
（脚本在仓库根的 `scripts/`，需带 `working-directory: .`）。

## 关键取舍

1. **只比同名结构**（接口名 == schema 名）。名字不同的一律不比：契约 `Refund` ↔ 前端
   `ConsoleRefund`、契约 `Payment` ↔ 前端 `ConsolePayment` 这类改名，自动配对不可靠
   （编辑距离会误配 `Refund` / `RefundDetail`）。代价是这些结构的字段漂移仍靠人，
   但同名集合已覆盖 80 个结构 / 538 个字段，控制台响应主体在其中。
2. **只比字段名，不比类型与可空性**。`string` vs `number`、`nullable` 是否一致需要完整类型系统，
   脚本做不到也不该硬猜。字段存在性是最常见、最致命的漂移，先守住这一层。
3. **不做 `allOf` 展开**。契约里用 `allOf: [$ref]` 组合的 schema（如 `ConsolePayment` 的复用形态）
   展开需要 `$ref` 解析与环检测，收益低于复杂度；这类结构与同名 TS 接口的字段差异会表现为
   「TS 有、契约无」，需要时人工在 schema 里显式列出字段。
4. **只扫这两个文件**。控制台请求体类型（`*Request`）与服务端 view 也在集合里，一并受检；
   但 `app` 模块之外的前端（`yichen-pay-app` 的 Demo 页）与 SDK 的类型不在范围内。
5. **契约是唯一事实源**：发现差异先判断「后端到底返回什么」，后端返回就以契约 + 前端类型为准补齐，
   后端不返回就删类型。本轮 4 处契约补齐都核到了 `ConsoleViews` 的具体行号。

## 已知限制

1. 名字不同的结构（`Refund` ↔ `ConsoleRefund` 等）不受检，见取舍 1。
2. 字段类型、可空性、枚举取值不受检，见取舍 2。
3. `allOf` 组合与条件 schema 不展开，见取舍 3。
4. 行内 flow 写法（`name: {type: string}`）按近似规则提取，若契约改成多行 `properties` 嵌套
   （如 `items:` 下的对象字段），内层字段不纳入本层比对——内层结构应单独命名成 schema。
5. 前端 `extends Omit<X, 'y'>` 这类泛型父不被识别（父名会被当成 `Omit`），
   需要排除字段时请显式声明字段而不要用 `Omit`。

## 验证

- 首跑 `[FAIL]`，报 3 处真实缺陷；按后端事实补齐契约 4 处（`Invoice.kind`、
  `LedgerIntegrityFinding.redundantEntryNo` + `entryNos`、`PaymentDetail.refunds` + `merchantId`）
  并改造前端 `PaymentDetail` 后 `[OK]`：
  `同名结构：80 个（契约共 171 个 schema，types.ts 共 123 个 interface）` /
  `字段：契约侧 538 个、TS 侧 538 个（TS 含 extends 继承），逐个结构完全相等`。
- 反向验证四处全红，还原后全绿：
  1. 契约删 `Invoice.kind` → `Invoice：types.ts 有 kind，契约没有`；
  2. TS 删 `PaymentDetail.merchantId` → `PaymentDetail：契约有 merchantId，types.ts 没有`；
  3. `PaymentDetail` 恢复 `extends ConsolePayment` → `PaymentDetail：types.ts 有 manualReview，契约没有`；
  4. 把 `export interface` 全改成 `export type` → `types.ts 里只解析出 0 个 interface（预期 ≥ 80）`。
- 前端四项：`vitest run` 270 例通过、`lint` 无输出、`format:check` 全部符合、`build` 成功。
