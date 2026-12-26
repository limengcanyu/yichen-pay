# ADR 0185：退款形状三方一致——别名配对与后端视图登记表

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M137
- 相关：ADR 0151（控制台类型与响应契约）、ADR 0184（SDK 模型与契约）、ADR 0165（校验脚本的空真）

## 背景

退款这条链上，同一份结构有三处独立手抄：

| 位置 | 形态 |
|---|---|
| 契约 `components.schemas.Refund` | 12 个属性、8 个必填，被 `RefundPage.items` 与 `PaymentDetail.refunds` 两处引用 |
| 后端 `ConsoleViews.RefundRow` | 12 个组件，控制台退款表每一行的真实来源 |
| 前端 `types.ts` 的 `ConsoleRefund` | 12 个字段，`PaymentDetail.refunds` 与退款列表页消费 |

三处都有守卫吗？没有。

- `check_console_types_contract`（ADR 0151）按**同名**取交集比对，`ConsoleRefund` 与
  `Refund` 名字不同，直接落在交集之外。ADR 0151 当时把这件事写成取舍：
  「名字不同时无法可靠自动配对，硬配会误报；命名约定由评审守住」。
- **评审守不住。** 这就是活证据：`ConsoleRefund` 是控制台退款表的每一行，字段错了页面直接空白，
  而它从 M103 落地至今没有任何脚本比对过一次。
- 后端 `ConsoleViews.RefundRow` 这一侧从来没有人守：`OpenApiContractTest` 只反射控制器的路径与方法
  （ADR 0142 / 0147），不看返回值里的字段。
- M136 的 SDK 守卫只覆盖 4 个 SDK record，退款视图不在其中。

静默后果分两个方向：后端把 `failureReason` 改名而契约没改 → 按契约写代码的调用方拿不到这个字段，
控制台那一列空白；契约改了而后端没改 → 契约承诺一个永不返回的字段。两边都全绿：
前端单测 mock 掉 `http` 且 mock 数据自带旧字段，`tsc` 只认自己写的类型。

## 决策

**一、给 ADR 0151 的守卫加显式别名配对。**

`check_console_types_contract.py` 引入 `ALIASES: dict[str, str]`（TS interface 名 → 契约 schema 名），
本期登记一条 `ConsoleRefund → Refund`。配对集合 = 同名 ∪ 别名，别名与同名一样逐字段双向比。

别名不是「猜」，是**登记**，因此可以上反证：

- 目标 schema 必须在契约里存在；
- 两侧名字必须不同（同名就该走同名配对，写进别名说明写错了地方）；
- 别名的 TS interface 必须存在（否则是过期登记）；
- 别名不得与同名配对撞车（`ConsoleRefund` 若哪天有了同名 schema，两条配对会互相打架）。

ADR 0151 那句「由评审守住」按实情改写：**名字不同就不守，想守就显式登记**。

**二、新增 `scripts/check_console_view_shapes.py`（第 30 个脚本）：后端视图 record ↔ 契约 schema。**

`VIEW_FOR_SCHEMA` 是登记表，本期只登记 `RefundRow → Refund`。四段判定：

- R1 字段名双向：record 组件集合 == schema properties 键集合。少一个＝契约承诺了不返回的字段；
  多一个＝后端返回了但文档查不到；
- R2 标量字段类型映射：`string`→`String`、`string[date-time]`→`Instant`、`integer[int64|int32]`→`long|int`、
  `boolean`→`boolean`、指向字符串枚举的 `$ref`→`String`。表外组合直接报红；
- R3 基本类型必须必填：record 用 `long`/`int`/`boolean` 的字段必须在 schema `required` 里，
  否则契约允许服务端不返回，前端拿到的就是 `undefined`；
- R4 两侧都必须真实抽到（record 解析不出组件、schema 找不到，都按解析口径失效报红，ADR 0165）。

## 取舍

**为什么用别名而不是给前端 interface 改名。** 改名要动 `types.ts`、`api/console.ts` 两处、
`PaymentDetailView.vue` 两处，再加组件与 spec，收益只是「名字更像契约」。别名是显式登记表里的一行，
可以反证、读的人一眼看到「这一对是人工确认过的」，还不碰运行代码。

**为什么后端视图只登记一组。** 全仓 `ConsoleViews` 与各控制器里有上百个 record，一次性铺开需要逐个
判断「这个 record 对应哪个 schema」——不少 schema 是列表页与详情页共用的投影，机械配对必然误报。
登记表是扩展点，一期先把退款的账平了：它是唯一一条同时被开放 API（`PaymentDetail.refunds`）、
控制台详情（`PaymentDetail.refunds`）与独立列表页（`RefundPage`）三处引用、且三方手抄的结构。

**为什么复合形状只判存在、不比类型。** `RefundRow.manualReview` 在契约里是
`allOf: [ManualReviewSummary] + nullable`，在 Java 里是 `ManualReviewSummary`。要逐层展开就得处理
`allOf`/`nullable`/循环引用，脚本会变成第二个契约解析器。`ManualReviewSummary` 自己的形状由
`check_console_types_contract` 的同名配对守着（契约与 TS 都有这个名字），在这里重复一遍没有增量。

**为什么不做「未配对清单」的全量整治。** 契约 172 个 schema、TS 123 个 interface，同名交集 80，
未配对的是 92 与 43。逐个登记理由会把一期撑爆，而且其中大半天然不需要配对（只有请求体才用的 schema、
错误体、纯枚举）。那是一件独立的事，且要先有判断标准（哪些 schema 是「响应结构」）。

## 已知限制

1. 别名是手工维护的：新增一对不同名的结构，不登记就仍然不守。这一点无法用脚本自动发现——
   能自动发现的只有「登记了但写错了」（四条反证已覆盖）；
2. `VIEW_FOR_SCHEMA` 只有一组，其余后端视图仍无守卫；
3. 不比 `nullable`（Java 引用类型本来可空，判定不了）、不比字段顺序、不比约束注解。

## 反向验证

六段，每段改一处、确认红且文案指向该处，恢复后回绿：

1. 后端 `RefundRow` 删 `failureReason` → R1（契约有、视图没有）；
2. 后端 `RefundRow` 加 `sanityProbe` → R1（视图有、契约没有）；
3. 后端把 `amountMinor` 的 `long` 改成 `String` → R2 类型不匹配；
4. 契约把 `amountMinor` 从 `Refund.required` 移除 → R3 基本类型未必填；
5. `ALIASES` 的目标改成不存在的 schema → 别名反证；
6. 前端 `ConsoleRefund` 加一个字段 → 别名配对真在比（跑的是 `check_console_types_contract`）。
