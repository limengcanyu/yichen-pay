# ADR 0184：SDK 数据模型与契约 schema 必须双向一致

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M136
- 相关：ADR 0183（SDK 协议常量）、ADR 0151（控制台类型与响应契约）、ADR 0165（校验脚本的空真）

## 背景

ADR 0183 守住了 SDK 的**端点与协议字面量**，但没管**数据形状**。`yichen-pay-sdk` 的四个 record 是接入方
解析响应用的唯一模型，它们与契约 `components.schemas` 是两处独立手抄：

| SDK record | 契约 schema | 用途 |
|---|---|---|
| `CreatePaymentRequest`（5 组件） | `CreatePaymentRequest`（5 属性 / 4 必填） | 请求体 |
| `RefundRequest`（4 组件） | `RefundRequest`（4 属性 / 3 必填） | 请求体 |
| `IdResponse`（1 组件） | `IdResponse`（1 属性 / 1 必填） | 响应 |
| `PaymentDetail`（10 组件） | `PaymentDetail`（12 属性 / 11 必填） | 响应 |

`YichenPayClient` 的 `ObjectMapper` 显式 `.disable(FAIL_ON_UNKNOWN_PROPERTIES)`——这是对的取舍（服务端加字段
不该炸掉老客户端），代价是**字段改名或缺失完全静默**：`amountMinor` 被改成 `amount`，接入方拿到的
`long amountMinor` 就是 `0`，然后按 0 记账。请求方向反着：Spring 默认开 `FAIL_ON_UNKNOWN_PROPERTIES`，
SDK 多送一个契约没有的字段会被 400；少送 `idempotencyKey` 后端拿到 `null`，**幂等直接失效**、重试变成
重复下单。

实测三处真缺口，各自独立：

1. **契约 `PaymentDetail` 对开放 API 撒谎两个字段**。它被三个端点引用——`GET /api/payments/{orderNo}`、
   `POST /api/payments/{orderNo}/close`、`POST /api/console/payments/{orderNo}/close`——而这三处的真实返回
   都是 `PaymentApplicationService.PaymentDetail`（10 个字段）。契约却声明 `merchantId` 与 `refunds` 为
   required。接入方按契约写解析，这两个字段永远是 `null` / 空数组。
   根因是这两条从控制台的详情视图复制过来时没注意：`refunds` 的描述写着「详情页据此渲染退款表」，
   那是控制台的语义。
2. **契约 `ConsolePaymentDetail` 比实现多承诺一个字段**。它写成 `allOf(ConsolePayment + refunds)`，
   而 `ConsolePayment` 带 `manualReview`（人工结案标记，只在列表行上），实际返回的
   `ConsoleViews.PaymentDetailView` 没有这个字段。契约对控制台 `GET /api/console/payments/{orderNo}`
   承诺了一个永不返回的字段——前端拿 `manualReview` 只能是 `undefined`，而它恰好也没写这个字段，
   于是两边都没报错。
   （顺便记一处勘察教训：`allOf` 结构的 schema 用「看顶层 `properties`」的方式解析会得到 **0 个字段**，
   看上去像「空 schema」。本脚本因此显式拒绝组合结构而不是按空处理——见 R4。）
3. **前端 `PaymentDetail` interface 与契约 `PaymentDetail` 同名同字段集，纯属巧合**。
   `yichen-pay-console/src/api/types.ts` 的这个 interface 描述的是**控制台详情**（`ConsoleViews.PaymentDetailView`，
   12 字段），注释写「字段与契约 `PaymentDetail` 逐个对齐，由 `check_console_types_contract` 守住」。
   `check_console_types_contract` 按同名取交集比对，两边都是 12 个字段，所以它是绿的——
   但它比的是「控制台前端 ↔ 开放 API 的 schema」，语义完全错配。一旦有人真按契约给开放 API 补上那两个字段、
   或者控制台详情加一个字段，这个巧合就破裂，而没有任何人能说明它破在哪。

## 决策

**新增 `scripts/check_sdk_models.py`（第 29 个校验脚本）**，五段判定：

- **R1 字段名双向**：SDK record 的组件集合 == 契约 schema 的 `properties` 键集合。
  少一个＝SDK 静默丢数据（响应方向）/ 后端拿不到必填（请求方向）；多一个＝契约没声明，
  接入方按契约写解析拿不到，或请求方向多送被 400；
- **R2 必填性**：SDK 用基本类型（`long` / `int` / `boolean`）的字段必须出现在契约 `required` 里。
  反向（契约 required 而 SDK 用包装类型）刻意不做：`String` 在 Java 里本来就可空，从类型上判定不了，
  做了只会逼出一张豁免表；
- **R3 类型映射**：契约 `type`/`format` ↔ Java 类型，映射表固定为
  `string`→`String`、`string[date-time]`→`Instant`、`integer[int64]`→`long`、`integer[int32]`→`int`、
  `boolean`→`boolean`、`array`→`List<…>`、`$ref` 到 `type: string` 的 schema（枚举）→`String`。
  **遇到映射表里没有的组合直接报红，不静默跳过**——静默跳过的类型守卫等于没写；
- **R4 两侧都必须真实抽到**：schema 找不到、record 一个组件都解析不出，都按「解析口径失效」报红（ADR 0165）；
- **R5 登记表 ↔ 目录双向**：`SCHEMA_FOR_CLASS` 登记 SDK 类名到契约 schema 名的映射，
  `yichen-pay-sdk/.../model/` 下的每个 record 都必须登记，登记表里也不许有目录里不存在的类。

结构守卫：schema 数不低于 4、四组字段总数不低于 18（现状 20）。

**同一期修正契约**——守卫一建就红，且这三处是同一个缺陷的不同侧面，分开做没有意义：

- 新建 `OpenPaymentDetail`（10 个字段，= 开放 API 与实现真实返回的形状）；
- `GET /api/payments/{orderNo}`、`POST /api/payments/{orderNo}/close`、
  `POST /api/console/payments/{orderNo}/close` 三处改引用 `OpenPaymentDetail`；
- 删除 `ConsolePaymentDetail`（它比实现多承诺 `manualReview`），控制台 `GET /api/console/payments/{orderNo}`
  改引用 `PaymentDetail`（12 字段）。于是 `PaymentDetail` 名副其实属于控制台，前端那个 interface 的对齐
  从**巧合变成真的**，注释也不必改。ADR 0066 里「返回体从 `ConsolePayment` 扩成 `ConsolePaymentDetail`」
  的那个 schema 自此由 `PaymentDetail` 承担：它同样含 `refunds`、同样不改 `ConsolePayment` 的既有字段，
  只是不再声称含 `manualReview`。

结果：`OpenPaymentDetail` ↔ `PaymentApplicationService.PaymentDetail` ↔ SDK `PaymentDetail` 三方 10 个字段一致；
`PaymentDetail` ↔ `ConsoleViews.PaymentDetailView` ↔ 前端 interface 三方 12 个字段一致。

## 取舍

**为什么不给开放 API 补上 `merchantId` 与 `refunds`。** 那是对接方确实想要的信息，但要动
`PaymentApplicationService.PaymentDetail`（新增按支付单查退款单）、以及它的全部构造点与断言。
那是「新增能力」，不是「修正谎言」；本期先把契约说成实话，补字段另开一期——到那时守卫会逼着契约、
实现、SDK 三处一起改，这正是它存在的意义。

**为什么 R2 只做单向。** 见上：`String` 可为 `null` 无法从类型判定；而 `long` 之类的静默 0 是真会算错钱的。

**为什么不比嵌套数组元素。** 契约 `PaymentDetail.refunds.items` 是 `Refund` schema，前端对应
`ConsoleRefund`，两者字段是否一致归 ADR 0151 那条线的下一期；本期只判一级字段名与类型。

**为什么用显式登记表而不是按类名找 schema。** SDK 的类名是给接入方看的，不一定等于契约里的 schema 名
（本期 `PaymentDetail` → `OpenPaymentDetail` 就是实例）。让映射显式写出来，读的人一眼知道谁对谁；
R5 再保证没有漏登记的类，避免「新增模型不登记就没人守」。

## 已知限制

1. 不比字段顺序（Jackson 按名绑定，顺序无意义）；
2. 不比 javadoc/description 的语义，只比名、必填性与类型；
3. 不比请求体的校验注解（`@NotNull` / `@Size`）与契约 `minLength` 等约束；
4. `SCHEMA_FOR_CLASS` 只覆盖 `model/` 目录下的 record，`YichenPayException` 这类非 DTO 不在范围内。

## 反向验证

七段，每段改一处、确认红且文案指向该处，恢复后回绿：

1. SDK `PaymentDetail` 删 `refundedMinor` → R1 少字段；
2. 契约 `OpenPaymentDetail` 加一个 `merchantId` → R1 多字段；
3. SDK `IdResponse` 的 `id` 改成 `paymentId` → R1 双向各报一条；
4. 契约把 `CreatePaymentRequest.amountMinor` 从 `required` 移除 → R2 基本类型未必填；
5. 契约把 `RefundRequest.amountMinor` 的 `type` 改成 `string` → R3 类型不匹配；
6. 契约删掉 `OpenPaymentDetail` → R4 schema 找不到（不是「一致」）；
7. SDK 新增一个未登记的 record（`RefundDetail`）→ R5 漏登记。
