# ADR 0188：分页元素的类型三方守卫——PageResult 装的是什么，一直没人问

- 状态：已采纳
- 日期：2026-12-27
- 里程碑：M140
- 相关：ADR 0151（前端类型与响应契约字段双向一致）、ADR 0186（未配对结构的显式裁决）、
  ADR 0142 / 0147（前端调用路径必须命中契约）、ADR 0165（校验脚本的空真）

## 背景

ADR 0186 把「未配对结构」铺开时，`PageResult<T>` ↔ 12 个 `XxxPage` 进了 `ALIASES`，
按「一对多」逐字段比。但那条守卫比的是**容器**：`PageResult` 的四个字段 `items / total / page / size`
与 12 个 `*Page` 的同名字段是否相等。它从头到尾没有问过一件事——**容器里装的是什么**。

`PageResult<T>` 的 `items: T[]` 是泛型占位，实参不出现在 `types.ts` 里（那里只有
`export interface PageResult<T> { items: T[] … }`），而是写在 `console.ts` 的每个调用点上：

```ts
export async function listPayments(query: PaymentQuery): Promise<PageResult<ConsolePayment>> {
  const { data } = await http.get<PageResult<ConsolePayment>>('/payments', { params: query })
  return data
}
```

契约那一侧同一件事也是手写的，位置在 `components.schemas.PaymentPage`：

```yaml
PaymentPage:
  properties:
    items:
      type: array
      items:
        $ref: '#/components/schemas/ConsolePayment'
```

两处手抄，中间**没有任何守卫**。ADR 0186 的已知限制里那句「`PageResult.items` 的元素类型无人守」
是实话，本期把它填掉。

## 静默失效是双向的

**方向一：契约改元素，前端无感。** 把 `PaymentPage.items.items.$ref` 改成 `ConsoleRefund`，
`OpenApiContractTest` 不红——它反射控制器的路径与方法，校验 `$ref` 可解析，但不校验「这个列表
装的该是什么」。前端一行不用改，`tsc` 通过，`vitest` 全绿（单测 mock 掉 `http`，mock 数据自带
`ConsolePayment` 的字段）。线上表现：支付单列表每行所有字段 `undefined`，页面渲染成空行，金额列
显示「-」。

**方向二：前端改泛型，编译自洽。** 把 `listPayments` 的返回类型与 `http.get` 泛型一起改成
`PageResult<ConsoleRefund>`，`tsc` 会红——因为函数体内 `data` 的类型变了、返回值对不上。但只要
调用方一起改、或者干脆把 `http.get` 的泛型省掉，就一路绿：

```ts
const { data } = await http.get('/payments', { params: query })   // any
return data                                                       // any 赋值给 PageResult<X> 不报错
```

省略泛型时 axios 返回 `any`，`PageResult` 直接蒸发，`items` 变成 `any[]`，从此前端拿到什么、
干什么都不再有类型约束。这条比方向一更隐蔽：它不会报错，只是守卫悄悄失效。

## 决策

**一、把三方链条一次串起来，不新增第四个解析器。**

链条是四段，每段都已有现成的数据源，缺的只是把它们连起来：

1. 契约 `XxxPage` 的 `items.items.$ref` → 元素 schema 名
2. 契约 `paths` 里 `GET` 操作的 `200` 响应 `schema.$ref` → 该端点用哪个 `XxxPage`
3. 前端 `http.get<PageResult<X>>('/path')` → 该调用点声明装什么
4. 前端的 `/path` 拼上 `api/http.ts` 的 `baseURL` → 命中第 2 段的端点

要求：第 3 段的 `X` 与第 2 段端点所用 Page 的**第 1 段元素 schema** 配对。四段里任何一段断掉，
报出来的都是「前端这个列表装的东西和契约说的不一样」。

**二、别名仍用显式登记，不靠后缀猜。**

12 个 Page 里有 4 组名字不同，必须登记而非推断（ADR 0186 的教训：后缀相近的两个结构可能完全
无关）：

| 契约元素 schema | 前端类型 | 为什么不同名 |
|---|---|---|
| `ChannelStatementRow` | `ChannelStatement` | 契约行模型带 `Row`，前端去掉 |
| `PlanDetail` | `Plan` | 契约区分 `Plan` 与 `PlanDetail`，前端只有一个 |
| `Refund` | `ConsoleRefund` | 契约 `Refund` 同时给开放 API 与控制台用，前端命名带业务域前缀 |
| `BatchSummary` | `ReconBatch` | 契约叫「批次摘要」，前端叫「对账批次」 |

登记是双向的：表里的键必须真实出现在某个 Page 的元素位置上，值必须真实出现在某个调用点的泛型
里。多登记（僵尸别名）与少登记（该配没配）都报红。

**三、泛型必须显式写出，且与返回类型同一类型。**

所有返回 `Promise<PageResult<X>>` 的函数，其函数体内的 `http.get` 必须写成
`http.get<PageResult<X>>`，省略泛型或写成别的 `X'` 都报红。理由是上面「方向二」：省略泛型等于
把整条类型链在运行时抹成 `any`，而编译不报错。

**四、自证计数（ADR 0165 同族）。**

- 契约里 `components.schemas` 下名字以 `Page` 结尾的 schema 必须 ≥ 12，且每个都必须真正抽到
  `items` 元素 `$ref`；抽不到报红并打行号。
- 前端 `http.get<PageResult<…>>` 的调用点必须 ≥ 12。
- 两侧都扫到 0 条时不许报 OK。

根因同 ADR 0187：解析器不认识某种写法时会静默跳过，只看「有没有报错」无法区分「全都对」与
「一个都没看见」。

**五、Page 块里 `$ref` 只能有一处，且必须指向真实存在的 schema。**

Page schema 只有 `items / total / page / size` 四个字段，唯一的 `$ref` 就是元素类型。同块出现
两处 `$ref` 说明结构变了（比如将来加了 `hasNext: {$ref: …}`），脚本不能猜哪一处是元素，直接红，
要求显式裁决。

元素 schema 名必须真实存在于 `components.schemas`。这一条与 `OpenApiContractTest` 的
`$ref` 可解析校验重叠，但保留：那个测试校验的是「文档整体合法」，它给的失败信息是一行
`attribute … is not of type object` 或一条解析异常，指不到「这个分页列表装错了东西」；
本脚本的报错要能直接说清 `GhostPage` 的元素 `GhostRow` 不存在。两处都对同一件事报错不是冗余，
是让失败信息落在正确的位置上（ADR 0187 的教训反过来用一次）。

**六、脚本落在 `scripts/check_page_items_contract.py`，接进 CI 的 console job。**

上面一~五是它的判据段，自证计数与退出码沿用 ADR 0165。脚本名此前只写在它自己的 docstring 里，
本节补上：ADR 0209 要求每个校验脚本的引入 ADR 正文必须点名它，否则「这个文件为什么存在」只能靠
读它自己的 docstring。

## 取舍

**不引 `openapi-typescript` 从契约生成前端类型。** 那会一次性消灭这一整类洞，代价是把 123 个
`interface` 从手抄变成生成，而 ADR 0151 / 0185 / 0186 建立的字段级守卫守的**正是手抄一致性**——
生成之后它们全部失效，等于用「消灭被检查对象」来解决问题。本期只补链条上缺的那一环。

**不校验「元素 schema 与后端 Java 视图同名 / 同形」。** 后端一侧由 `check_console_view_shapes.py`
（ADR 0185）的 `VIEW_FOR_SCHEMA` 登记表守，`check_sdk_models`（ADR 0184）守 SDK。本期只做
「契约 ↔ 前端」，链条两端各自已有守卫，不在中间再开一条重复的。

**不检查「契约里有 Page 但前端没用到」。** 开放 API 的分页接口（`GET /api/payments` 等）控制台
不调，天然不配对。只做单向：前端调用了的必须对得上。

**不把 4 组别名统一改名。** 改名要动 `types.ts`、`console.ts`、组件与 spec 四处，收益只是
「看起来一致」；登记一行就能被反证，成本差一个数量级。

## 已知限制

1. 只认 `http.get<PageResult<X>>` 这一种调用形态。若将来有人写成
   `http.get<{ items: X[]; total: number }>` 内联结构，脚本看不见——但那时契约侧 `*Page` 的数量
   不变，前端调用点计数会偏少，第 4 条自证计数会报红而不是假绿。
2. 只覆盖控制台前端（`yichen-pay-console`）。SDK 的分页模型由 `check_sdk_models` 守。
3. 不校验元素 schema 与前端类型**字段级**是否一致——那是 ADR 0151 / 0186 的活儿，本期只判
   「装的是不是同一个东西」。
4. `http.get` 之外的数据获取方式（如将来引入 `useQuery` 包装层）不在识别范围内，同样由自证计数
   兜底。

## 反向验证

八段，全部打在真实的判定分支上，每段独立：

| 段 | 动作 | 期望 |
|---|---|---|
| R1 | `PaymentPage.items.items.$ref` 改成 `ConsoleRefund` | 红：「`/payments` 前端装 ConsolePayment，契约元素是 ConsoleRefund」 |
| R2 | `listPayments` 返回类型与 `http.get` 泛型同改成 `PageResult<ConsoleRefund>` | 红：同上，方向反过来 |
| R3 | 删 `PaymentPage` 的 `items.items` 内层 | 红：「Page 抽不到元素类型」 |
| R4 | `PaymentPage.items.items.$ref` 指向不存在的 schema | 红：「元素 schema 不存在」 |
| R5 | `PlanPage.items.items.$ref` 改成 `SubscriptionPage`（别名表里没有这条） | 红：别名不足 |
| R6 | `listPayments` 的 `http.get` 省略泛型 | 红：「泛型丢失，退化成 any」 |
| R7 | 契约新增 `GhostPage`（元素指向不存在的 schema） | 红：自证计数 + 元素不存在 |
| R8 | 不动任何文件 | 绿：12 个 Page、12 个调用点、4 条别名全部配上 |

R8 是回归段（`want_red=False`），其余七段要求红。
