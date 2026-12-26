# ADR 0186：未配对结构的显式裁决——一对多别名与豁免清单

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M138
- 相关：ADR 0151（控制台类型与响应契约）、ADR 0185（退款形状三方一致）、ADR 0152（请求体三方一致）、ADR 0159（query 三方一致）、ADR 0165（校验脚本的空真）

## 背景

ADR 0151 建立了「同名结构逐字段双向比」，ADR 0185 补上了显式别名机制，把 `ConsoleRefund`
救了回来。但两者合起来仍有一个结构性问题：**不配对就等于不守，而且没有任何声音**。

实测：契约 172 个「schema」、`types.ts` 123 个 interface，同名 80、别名 1，剩下的
91 与 42 个落在无人区。它们当中有：

- 真的同一份结构只是名字不同——`SettlementView` ↔ `Settlement`、`PlanDetail` ↔ `Plan`、
  `InvoiceDetailView` ↔ `InvoiceOverview`、`PageResult<T>` ↔ 12 个 `XxxPage`……这些**本该被守**，
  却因为命名约定不统一而从未比过；
- 天然不该配的——错误体、单值 schema、请求体（已由 ADR 0152 逐键守）、query 条件（已由 ADR 0159 守）；
- 以及**看起来不该配、其实是缺口**的，比如本轮挖出的两处。

三种东西混在一个「没人管」的黑箱里，等于把 ADR 0151 的洞留了一半没堵。

同一轮还查出解析器自己在骗人：`spec_schemas()` 的实现是「全文件找 4 空格缩进的键」，
于是 `paths` 下的 `get` / `post` / `put` / `delete`（同是 4 空格）与
`components.securitySchemes` / `parameters` / `responses` 里的定义
（`ApiKeyAuth`、`ConsoleSession`、`CsrfHeader`、`PaymentId`、`RefundId`、`BadRequest`、
`Conflict`、`Forbidden`、`NotFound`、`Unauthorized`）全被当成 schema 统计了进去。
「契约共 172 个 schema」这个数字一直虚高 15，而「未配对算术」也跟着虚高。

## 决策

**一、解析器只认 `components.schemas`。** 顶层键（`openapi` / `paths` / `components` / …）重置状态，
`components` 下的二级键（`schemas` / `parameters` / `responses` / `securitySchemes`）决定是否收集。
修正后契约 schema 数 172 → **157**，与真实结构对得上。

**二、别名支持一对多。** `ALIASES` 的值可以是单个 schema 名，也可以是 schema 名元组：

```python
"PageResult": ("AuditLogPage", "ChannelStatementPage", ..., "WebhookDeliveryPage")
```

前端只有泛型 `PageResult<T> = {items, total, page, size}`，契约每个列表各写一个 `XxxPage`。
一对多登记要求**每个** schema 的字段集与 interface 相等——少登记一个 page，那个 page 立刻变成
未配对而报红；某个 page 多一个字段，也在那一对上报红。这比「12 个 page 各自豁免」强得多。

**三、未配对必须显式裁决。** 新增两张表：

- `UNPAIRED_SCHEMAS`：契约 schema 名 → 不配对的理由；
- `UNPAIRED_TS`：TS interface 名 → 不配对的理由。

双向校验：未配对的集合必须**恰好**等于豁免表的键集合。少登记一条即红（「你新加了一个结构，
要么配对要么说明为什么不用配」）；多登记一条也红（「这个已经不缺了，删掉豁免」——僵尸豁免会
盖住真实缺失，同 ADR 0178 的僵尸白名单、ADR 0182 的僵尸白名单）。

本次铺开的结果：别名 1 → **28 组 / 39 对**，豁免 **38 + 15**，参与比对的字段从 550 + 550
涨到 **833 + 833**。

## 挖出的两处真缺口

配对一铺开，契约立刻红了。两处都是**契约漏抄，后端与前端是对的**：

1. **`InvoiceDetailView` 漏 `kind`。** 后端 `ConsoleViews.InvoiceDetailView` 有 19 个组件，
   契约只写 18。`Invoice.kind` 在聚合里是 `Objects.requireNonNull(kind, "账单类型不能为空")`，
   即永远非空；前端 `InvoiceOverview.kind: string` 也非可选。契约既没写字段也没写必填——
   外部按契约写的调用方永远拿不到「这是按期账单还是升级补差账单」（ADR 0052 的资金流就靠它区分）。
   修法：补 `kind` 进 properties 并加入 `required`，取 `x-enum-source: enum:InvoiceKind`
   与 `enum: [PERIOD, PRORATION]`（与契约里另外三处 invoice schema 的写法一致，ADR 0168）。

2. **`SubscriptionDetailView` 漏账期快照与待生效变更六个字段。** 后端 record 有 24 个组件、
   契约 18。缺的是 `periodUnit` / `periodLength` / `periodAnchorDay`（ADR 0049 账期精确化）
   与 `pendingPlanCode` / `pendingAmountMinor` / `pendingEffectiveAt`（ADR 0051 待生效换套餐）。
   前端 `SubscriptionOverview` 24 个字段全在，只有契约没写——于是「控制台详情页展示待生效变更、
   外部接入方按契约完全看不到这回事」。修法：六个字段按契约里 `SubscriptionDetail`（同类快照）
   的写法补进 properties，**都不进 `required`**（后端全是 `Integer` / `Long` / 可空引用类型，
   存量为空）。

## 取舍

**为什么不按「字段集相等」自动配对。** 本轮正是靠字段集相等找出了 39 对候选，但自动配对会误报：
`ConsoleDailyStats` 与 `ConsoleReconciliationDaily` 的字段名**完全相同**（`from` / `to` / `days`），
区别只在 `days.items` 的类型；字段集相等的还有若干「形状巧合相同但语义不同」的可能。
所以脚本只做**已登记项的校验**，配对本身就是人工判断——登记表里每条都写了理由。

**为什么不给请求体也建一套字段比对。** 请求体已经有 ADR 0152 的四层比对（前端发出的键 ↔
契约 `requestBody` ↔ 后端 `@RequestBody` record ↔ 形态）。本轮用探针逐条实测过这个结论：
给 9 个 `*Input` interface 各加一个 `__probe` 字段，`check_console_request_fields` **9 次全红**
且文案指向具体端点；给 6 个 `*Query` 各加探针，`check_contract_query_params` **6 次全红**。
所以豁免不是推断，是有证据的。重复登记只会多一遍同样的判定，不增加覆盖。

**为什么豁免表按两侧分开。** schema 与 interface 不是一一对应的一一语义：一个 TS interface 可以
对多个 schema（`PageResult`），一个 schema 也可能只在前端内部被内联使用（`PaymentBrief`）。
放在一张表里会让「哪一侧缺」难以表达。

## 已知限制

1. 配对仍是人工判断：自动化只能发现「登记错了」（反证）与「新增了没登记」（未配对即红），
   不能发现「该配却写进了豁免」——那要看豁免理由是否站得住，评审仍有一份责任，只是现在
   这份责任落在**逐条理由**上，而不是「谁都没看」。
2. 只比字段名集合，不比类型、不比 `nullable`、不比嵌套形状（那是 `check_console_view_shapes`
   与 `check_sdk_models` 的事，各自覆盖自己的子系统）。
3. `PageResult` 的 `items` 元素类型不在判定范围内（契约每个 page 的 `items.items.$ref` 应当
   指向对应行 schema，这条目前无人守）。

## 反向验证

八段，每段改一处、确认红且文案指向该处，恢复后回绿：

1. 契约 `components.schemas` 新增一个 `SanityProbe` → 「既没有配对也没有豁免」；
2. `types.ts` 新增一个 `SanityProbe` interface → 同上（TS 侧）；
3. 豁免表写进一个已配对的 schema（`Refund`）→ 「已经不缺了，删掉这条豁免」；
4. `PageResult` 的一对多里删掉 `PaymentPage` → `PaymentPage` 变未配对而报红；
5. 契约 `PaymentPage` 加一个字段 → `PageResult（契约 PaymentPage）` 字段不一致；
6. 别名把 `RefundOverview` 指向 `Refund`（已被 `ConsoleRefund` 占用）→ 「被两个配对同时登记」；
7. 契约 `SubscriptionDetailView` 删 `periodUnit` → 该对报「契约有 / types.ts 没有」反向差异；
8. 契约 `InvoiceDetailView` 删 `kind` → 同上。

另加一条假阳性回归：在 `components.responses` 下新增一个定义，必须仍然绿（不计入 schema 数）。
