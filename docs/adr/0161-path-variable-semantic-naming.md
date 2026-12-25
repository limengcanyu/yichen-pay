# ADR 0161：路径变量按业务对象命名，`@PathVariable` 一律显式绑定

- 状态：已采纳
- 日期：2026-12-25
- 相关：ADR 0160（路径变量在契约与后端必须同名同序）、ADR 0147（前端「方法 + 路径」命中契约）、
  ADR 0159（GET query 参数三方一致）

## 背景

ADR 0160 把「路径变量在契约与后端同名同序」守住了，但它当时明确只做了一半：

> 不做路径变量的语义化重命名。把 `/api/payments/{id}` 改成 `{orderNo}`、`/api/refunds/{id}`
> 改成 `{refundNo}` 确实更有表达力，但它牵动 OpenAPI 契约、`@PathVariable` 变量名、前端调用点、
> e2e 脚本与 SDK 文档，属于独立一期（M113 候选）。

那一半留下了两个具体问题：

- **`{id}` 是没有信息量的名字。** 契约里 `{id}` 出现 30 次，覆盖支付单（`PO-…`）、退款单（`RE-…`）、
  订阅、账单、套餐、API Key、Webhook 投递、人工结案标记共十种完全不同的对象。读契约的人只能靠
  「这个路径前面是 `/payments`」反推。ADR 0160 的脚本对此无能为力：两边都叫 `id` 时它判定一致。
- **79 处 `@PathVariable` 全部是无参写法。** 绑定靠的是「Java 编译参数名 == 路径模板变量名」，
  而这条链路依赖 `maven.compiler.parameters=true` 这一个开关。谁把它关掉、或换一套不带 `-parameters`
  的增量编译，Spring 启动照旧成功，直到第一个请求打进来才抛
  `Name for argument of type [java.lang.String] not specified`。

## 决策

### 一、路径变量按业务对象命名，不改 URL 形状

只改模板里的变量名，路径段数与字面量一个不动。对 HTTP 客户端完全无形：`GET /api/payments/PO-x`
改前改后都是这条 URL。

| 路径前缀 | 变量 | 语义 |
|---|---|---|
| `/api/payments/…`、`/api/console/payments/…` | `{orderNo}` | 支付单号 `PO-…` |
| `/api/console/refunds/…` | `{refundNo}` | 退款单号 `RE-…` |
| `/api/invoices/…` | `{invoiceId}` | 账单 |
| `/api/subscriptions/…` | `{subscriptionId}` | 订阅 |
| `/api/plans/…` | `{planId}` | 套餐 |
| `/api/payment-methods/…` | `{paymentMethodId}` | 支付方式 |
| `/api/console/api-keys/…` | `{keyId}` | 商户 API Key |
| `/api/console/webhook/deliveries/…` | `{deliveryId}` | Outbox 投递 |
| `/api/console/manual-reviews/…` | `{reviewId}` | 人工结案标记 |

共 29 个方法、27 条路径。`components/parameters` 里两个复用定义同步改名：`PaymentId.name`
`id → orderNo`（7 处引用）、`RefundId.name` `id → refundNo`（3 处引用）。

### 二、`@PathVariable` 一律显式命名

79 处 `@PathVariable String x` 全部改成 `@PathVariable("x") String x`。

显式命名把「模板变量名」与「Java 参数名」解耦：绑定不再读编译期参数名元数据，`-parameters` 开关
变成可有可无。改名也从「两处必须同时改对」变成「一处改错，ADR 0160 的 R1 立即报红」——
脚本对显式命名取注解值比对模板，这条链路是编译期就能验的。

### 三、脚本新增 R4：`{id}` 不许回来

`scripts/check_path_variables.py` 增加一段：契约里任何路径变量的名字命中黑名单 `{id}` 即报红，
提示改用语义名。

这条守卫是本期决策的执行边界。ADR 0160 的 R2 只判「两边一致」——两边都写 `{id}` 它照样绿，
这正是 30 处 `{id}` 能长期存活的原因。没有 R4，下一个新端点会顺手写 `{id}`，一年后又回到原点。

## 关键取舍

- **不顺手改前端。** `yichen-pay-console/src/api/console.ts` 里的 `` `/payments/${encodeURIComponent(id)}` ``
  里的 `id` 是**前端函数的形参名**，不是路径模板变量，与契约变量名没有绑定关系。改它是纯噪音，
  改错还会被 `vue-tsc` 拦下。102 处控制台调用因此零改动，ADR 0147 的脚本照旧全绿（它把两侧都归一化成 `{}`）。
- **测试、e2e、SDK 零改动。** 它们拼的是 URL 字面量（`/api/payments/PO-x`），URL 形状没变。
  全量 `verify` 736 例一次通过。
- **`docs/api.md` 按契约原文对齐，不按前缀猜。** 顺带修掉 46 处文档与契约不符的写法
  （文档里写 `{id}`、契约里早已是 `{subscriptionId}` / `{invoiceId}` 等）。做法是把文档里的路径
  token 归一化后回查契约，命中唯一候选就替换成契约原文，而不是按前缀套模板。
- **响应体字段 `id` 不动。** `IdResponse.id`、`ManualReviewSummary.id()` 这类是 JSON 字段名与
  record 访问器，属于契约 `schemas`，与路径变量无关。

## 踩到的坑

`\bid\b` 在本仓库不够精确：`revoked.id()` 里的 `id` 前面是 `.`，正则仍然认为有词边界，
被误改成 `revoked.reviewId()`。改完编译立刻报「找不到符号 reviewId()」，一处即止。
这印证了「机械替换 + 立即编译」的组合比人工逐行看更可靠——但顺序必须是「先编译，再看脚本绿不绿」。

## 影响

- 契约 27 条路径、10 个 `in: path` 参数名、2 个 `components/parameters` 定义改名；`{id}` 清零。
- 后端 29 个方法的模板与参数名同步，79 个 `@PathVariable` 变显式命名。
- `docs/api.md` 46 处路径对齐契约。
- 校验脚本仍是十八条，`check_path_variables.py` 从三段变四段。
- 存量终态：后端 79 个方法 / 79 个 `@PathVariable` 与模板逐一对应；契约 79 个操作 / 79 个路径变量
  与后端同名同序、全部声明 `in: path`、无一叫 `id`。

## 已知限制

- **不判语义正确性。** 脚本只保证「叫 `orderNo` 的地方全叫 `orderNo`」，不保证传进来的真是订单号。
  要看真实取值只能看业务用例与测试。
- **黑名单只有 `{id}`。** `{no}`、`{key}` 这类同样含糊的名字没进黑名单——它们在本仓库没有存量，
  加进去只会制造噪音；真出现时人工评审拦。
- **前端形参名仍是 `id`。** 与契约变量名脱钩之后这是合法的，但如果将来想让前端读起来也带语义，
  那是纯前端重构，与本期无关。
- **`@PathVariable` 显式命名使注解变长。** 79 行注解各多出两个引号，代价换掉了一处隐式依赖。
