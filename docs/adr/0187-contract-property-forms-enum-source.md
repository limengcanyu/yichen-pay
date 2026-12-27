# ADR 0187：契约属性写法的两种形态——枚举溯源的 flow 盲区与解析器自证不漏

- 状态：已采纳
- 日期：2026-12-27
- 里程碑：M139
- 相关：ADR 0168（枚举必须溯源到取值域）、ADR 0165（校验脚本的空真）、ADR 0177（白名单不得是伪装的自定义）、ADR 0186（未配对结构的显式裁决）

## 背景

ADR 0168 的守卫要求「契约里每个非状态 `enum` 字段都写 `x-enum-source`，并与后端取值域相等」，
它靠 `parse_contract()` 按缩进切属性：

```python
PROP_KEY = re.compile(r"^        ([A-Za-z][A-Za-z0-9_]*):\s*$")
```

冒号后必须只有空白——**只认 block 写法的属性**。而契约里同一个结构可以写成两种等价 YAML：

```yaml
# block 写法
periodUnit:
  type: string
  enum: [DAY, MONTH]

# flow mapping 写法
periodUnit: {type: string, enum: [DAY, MONTH], description: 账期单位}
```

实测契约里有 214 处 flow mapping 写法的属性，其中 9 处带 `enum`：5 处 `status`（归 ADR 0156 的
`check_contract_enums`，那个脚本用全文正则扫 `enum: [...]`，与缩进无关，所以它看得见）、
**4 处 `periodUnit`**：

| 位置 | 写法 |
|---|---|
| `CreatePlanConsoleRequest.periodUnit` | `{type: string, enum: [DAY, MONTH], default: DAY, …}` |
| `CreatePlanRequest.periodUnit` | 同上 |
| `PlanDetail.periodUnit` | `{type: string, enum: [DAY, MONTH], description: 账期单位}` |
| `SubscriptionDetail.periodUnit` | `{type: string, enum: [DAY, MONTH], nullable: true, …}` |

这 4 处是**非状态**字段、取值域是后端的 `core.billing.PeriodUnit`（`DAY` / `MONTH`），本该由
ADR 0168 守，却因为写法不被识别而完全逃出管辖：既不要求 `x-enum-source`，也不参与值域比对。
脚本照旧输出「43 个非状态 enum 字段全部声明了取值域来源」。

### 不只是「漏」，是「污染邻居」

`parse_contract()` 的归属逻辑是：`enum` 值并入「当前属性」。flow 写法不更新当前属性，
于是它把值并进了**上一个** block 属性。用一个混写的最小 schema 实测（block 的 `kind` 后面接两个
flow 字段）：

```yaml
Demo:
  properties:
    kind:
      type: string
      enum: [A, B]
    periodUnit: {type: string, enum: [DAY, MONTH]}
    status: {type: string, enum: [ON, OFF]}
```

解析结果只有一条，且是错的：

```
Demo.kind  src=None  values=['A', 'B', 'DAY', 'MONTH', 'OFF', 'ON']
```

三个字段的真实值域被揉成了一条。后果比单纯漏检更糟：`Demo.kind` 会红——但红的是
「契约多 `DAY`、`MONTH`、`OFF`、`ON`」，把人指向一个根本没被写错的位置；而真正该被要求溯源的
两个 flow 字段从头到尾没出现过。

当前契约恰好没触发污染，是因为那 4 处 `periodUnit` 所在的 schema（`CreatePlanRequest`、
`PlanDetail`、`SubscriptionDetail` 的 `properties`）**整片都是 flow 写法**，进 schema 时
`prop` 为 `None`，`if not (schema and prop): continue` 直接把行丢掉——从「污染」退化成「静默丢弃」，
一样是无声的。

### 真实契约里就有污染，而且白名单照着假值域写

`InvoiceDetail.kind` 是活案例：

```yaml
        kind:
          type: string
          x-enum-source: contract
          enum: [PERIOD, PRORATION]
          description: "`PERIOD` 正常账期账单，`PRORATION` 升级补差账单（ADR 0052）"
        amountMinor: {type: integer, format: int64}
        currency: {type: string}
        status: {type: string, enum: [DRAFT, OPEN, PAID, VOID]}
```

`kind` 是 block 写法（两个真值），紧随其后的 `status` 是 flow 写法。flow 行不更新 `prop`，
于是 `DRAFT / OPEN / PAID / VOID` 被并进 `kind`，解析器看到的 `InvoiceDetail.kind` 是 **6 个值**。

后果是一整条错误链：`REASONS` 里那条理由写的是「详情页的 `kind` 是『账单类型 + 状态』合并展示
口径（`PERIOD` / `PRORATION` / `DRAFT` / `OPEN` / `PAID` / `VOID`），不是单一取值域」——**这条
人话是照着污染后的假值域写的**，而契约里 `kind` 从来只有两个值（描述自己也写着 ADR 0052 的
两类账单）。R5「`contract` 只能用给取值不属于任何已知域的字段」本该在这里报出「它其实就等于
状态域 `InvoiceKind`、白名单只是借口」，但假值域是六值、与任何域都不等，于是 R5 沉默。

修完解析器后 `kind` 恢复两值，正好等于状态域 `InvoiceKind`，R5 立刻报红——守卫没坏，
是被上游喂了假数据。

### 同族脚本为何不受影响

`check_contract_required` / `check_ts_enum_contract` / `check_console_types_contract` 用的
`FIELD_8 = ^ {8}(name):` **不要求冒号后是行尾**，所以 flow 属性对它们是可见的。本轮只有
`check_enum_sources` 一个脚本要求行尾，也就只有它一个瞎。

## 决策

**一、属性边界按「名字 + 冒号」切，再按冒号后的内容判定形态。** block（冒号后为空）与
flow mapping（冒号后是 `{`）都是属性边界，两种形态下的 `enum` 都归该属性。`items` 同样处理
（`items: {…}` 里的 `enum` 归该属性的 `items`）。flow mapping 若未在本行闭合（不以 `}` 结尾），
直接报红——当前契约没有这种形态，但不允许它悄悄溜过。

**二、解析器必须自证不漏（ADR 0165 同族）。** 统计契约里所有「属性级 YAML `enum` 关键字行」
（缩进 ≥ 8、`enum:` 后为空或 `[`），与解析器实际归属到某个属性的行数比对；不相等即红，
并打印未被归属的行号。这条是根因级的：本期踩到的不是「解析器切错某个字段」，而是
**解析器只认识一种写法、不认识时静默跳过**。只补分支不加自证，下次出现第三种写法（跨行 flow、
`enum: []` 空数组）时仍然无声。

**三、4 处 `periodUnit` 保留 flow 写法，`x-enum-source` 写在 flow mapping 内部。**
刻意不改回 block 写法：改回就等于把本轮刚修的代码路径重新弃用，将来再有人写 flow 又静默失效。
保留 flow 是对解析器的活体检验，也让「两种写法同等对待」这件事在仓库里有真实样本。

代价是溯源字段的落点变了——`x-enum-source` 是属性 schema 的扩展字段，在 flow 写法下**只能**
写在 `{…}` 里：

```yaml
periodUnit: {type: string, enum: [DAY, MONTH], default: DAY, description: 账期单位，省略按 DAY, x-enum-source: enum:PeriodUnit}
```

第一版把它写成 `properties` 下的兄弟键（`periodUnit` 一行、`x-enum-source` 一行），
`OpenApiContractTest.specIsValid` 立刻报四处
「attribute components.schemas.X.properties is not of type `object`」——那等于在 `properties`
里新声明了一个名为 `x-enum-source` 的属性，其值是字符串。这是本轮唯一一次守卫抓到自己的错，
也正好说明为什么「枚举溯源脚本绿了」不等于「契约是合法的」。解析器相应支持从 flow 行内取
溯源（`SRC_IN_FLOW`）。

**四、防空真下限随之上调。** 解析到的非状态 enum 字段数下限 `MIN_FIELDS` 30 → 47
（原 43 处 + 本轮 4 处），新分支若失效立刻撞下限。

**五、顺手修掉污染暴露出来的那一处白名单。** `InvoiceDetail.kind` 的来源从 `contract` 改成
`enum:InvoiceKind`（与同语义的 `Invoice.kind`、`InvoiceDetailView.kind` 一致），删掉 `REASONS`
里那条按假值域写的理由，`MIN_CONTRACT` 3 → 2。这一条不是「顺手」，而是本轮修复自证的证据：
如果解析器改对了而这里没红，说明 R5 本身就是摆设。

## 挖出的取舍

**不做「只允许一种写法」的统一工作。** 把 214 处 flow 属性全改成 block 是另一件事：214 处改动
纯属格式、进 diff 会把真正的语义变化埋掉，而且 YAML 的两种写法都是合法的，规范没有理由禁止。
守卫的职责是「两种都看懂」，不是「逼所有人只写一种」。

**不做通用的 YAML 解析。** 引入 `pyyaml` 会一次性消灭这个洞，但脚本现在的定位是「零依赖、
能被 CI 与本地一把跑」，且按行解析能报出**精确行号**（`check_contract_enums` 的失败信息就是
「第 N 行」）。本轮只把手写解析器补到能自证不漏，不换解析方式。

**只补 `enum` 的两种写法，不补 `x-enum-source` 的兄弟键写法。** 溯源在 flow 写法下必须内嵌，
写成 `properties` 的兄弟键是**非法契约**（会变成一个名为 `x-enum-source` 的属性），这条由
`OpenApiContractTest.specIsValid` 守，本脚本不再重复判——两处守同一件事会让人以为换个脚本
就能绕过。本脚本负责的是「溯源有没有、对不对」，契约合法不合法归契约校验。

## 已知限制

- 只管 `components.schemas` 之下的属性级 `enum`。`paths` 下 query 参数的内联 schema 也带
  `enum`（本轮勘察数出 14 处：`status` / `kind` / `targetType` / `conclusion` / `diffType`），
  它们归 `check_contract_enums` 的全文正则与 `check_contract_query_params` 守。这条是**踩出来的**：
  第一版自证计数没界定辖区，直接报了 14 条「归属不到任何属性」。
- 不支持跨行 flow mapping（`{` 与 `}` 不在同一行）。当前 0 处，撞上会由决策一显式报红，不会静默。
- 不认 `enum: []` 空数组：它会计入「含 enum 的行」但解析不出值，于是撞自证计数报红。
  空枚举在契约里没有意义，报红是要人去改成真枚举或删掉。
- schema 自身是枚举（`components.schemas.PaymentStatus`、`RefundStatus`，缩进 6）不归本脚本，
  由 `check_contract_enums` 守。
- 不校验 `x-enum-source` 挂在没有 `enum` 的属性上（僵尸溯源声明）。失败模式是无害的
  （多要求一次比对），留给后续期。

## 反向验证

八段，全部打在真实的判定分支上，每段独立：

| 段 | 动作 | 期望 |
|---|---|---|
| R1 | 删 `PlanDetail.periodUnit` 的 `x-enum-source` | 红：「声明了 enum 却没写 x-enum-source」——证明 flow 属性已被看见 |
| R2 | `PlanDetail.periodUnit` 的 enum 改成 `[DAY]` | 红：「只开放了 PeriodUnit 的一部分，缺 MONTH」 |
| R3 | `CreatePlanConsoleRequest.periodUnit` 的 enum 加 `WEEK` | 红：「契约多 WEEK（后端不会产出）」 |
| R4 | `CreatePlanConsoleRequest` 新增一个 flow 属性带 enum 不写 source | 红：新字段不能溜 |
| R5 | 混写 schema（block 的 `kind` + 两个 flow）单独喂给解析器 | 绿，且三条各自独立、值域不串——污染不再复现 |
| R6 | 把某处 `enum: [DAY, MONTH]` 改成 `enum: DAY`（keyword 在但解析不出） | 红：自证计数报「1 行 enum 未归属到任何属性」 |
| R7 | 把某处 flow mapping 拆成两行（`{type: string,` 换行） | 红：「flow mapping 跨行」 |
| R8 | `SubscriptionDetail.periodUnit` 的来源改成 `enum:NoSuchEnum` | 红：「在后端找不到同名枚举或常量类」 |

R5 是回归段（`want_red=False`），其余七段要求红。

另外不是反向验证、但同样算证据的两条：

1. 解析器改对的瞬间，`InvoiceDetail.kind` 自动被 R5 判成「其实有单一来源」。这证明 R5 一直
   有效，之前的沉默是上游假值域造成的。
2. 第一版把 `x-enum-source` 写成 `properties` 的兄弟键时，八段反向验证全绿、`check_enum_sources`
   全绿，红的是 `OpenApiContractTest.specIsValid`（4 处 `properties is not of type object`）。
   这条教训写进 ADR 是因为它戳破了一个直觉：**「枚举溯源脚本绿了」不等于「契约合法」**，
   两个守卫守的是两件事，缺一个就会把坏契约送进库。
