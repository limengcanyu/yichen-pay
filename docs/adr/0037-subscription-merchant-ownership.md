# 0037 订阅与账单的商户归属（M33-1）

## 背景

M30 落订阅与账单时为控制范围，订阅「暂不挂商户」，`chargeInvoice` 里商户被写死成
`yichen.console.default-merchant-id`（默认 `MRC-DEFAULT`）。后果是：

- 商户用自己的 API Key 登录控制台，「扣款尝试」页永远看不到自己的订阅扣款；单都记在默认商户名下
- 账本凭证的商户维度（`2201 商户待结算`）对订阅收入失真，日终对账按商户切片时这一块被算到默认商户
- 订阅、账单、支付方式、扣款单之间已经靠外键串起来，唯独缺「这条链属于哪个商户」这一环

M8-M11 已经把支付、对账、Webhook 都做成了商户维度，订阅是最后一块没接上的。

## 决策

给订阅加商户归属，并让下游单据**继承**这个归属，而不是各自再带一份商户参数。

### 1. 归属落在订阅上，下游继承

`subscription.merchant_id`（Flyway `V18`，`NOT NULL DEFAULT 'MRC-DEFAULT'`，FK→`merchant`），
账单与支付方式通过 `subscription_id` 自然继承，`payment_order.merchant_id` 在扣款时从订阅读出来写入。

不在 `Subscription` 聚合里加字段：商户归属与 `PaymentOrder.payment_method_id`（ADR 0035）同类，
是「这条记录属于谁」的持久化事实，不是聚合需要维持的不变量。仓储层承担：
`SubscriptionRepository.insert(subscription, merchantId)` 与 `findMerchantId(subscriptionId)`，
原 `insert(subscription)` 变为默认方法、传默认商户，历史调用点不动。

### 2. 商户从鉴权上下文来，不从请求体来

创建订阅的接口不接受请求体里的 `merchantId`：

- 商户 API Key 调用：`ApiKeyFilter` 已把密钥所属商户写入 `yichen.merchantId` 请求属性，
  `SubscriptionController` 用 `@RequestAttribute` 取出来交给服务层
- 平台全局密钥或无鉴权（本地）：属性为空，回落默认商户

这样不存在「A 商户在请求体里写 B 商户号」的越权面。平台管理员代客创建、跨商户查询属于
M33-2 的范围，需要单独的权限判断，不在这里顺手做。

### 3. 扣款单继承订阅的商户

`chargeInvoice` 不再用 `defaultMerchantId`，改为：

```
invoice → subscription_id → subscription.merchant_id → payment_order.merchant_id
```

取不到（历史数据缺失）时回落默认商户并记 WARN。控制台「扣款尝试」页本来按登录商户切片
（M31-3 的 `listChargeAttempts` 过滤 `payment_order.merchant_id`），扣款单一挂对商户，
商户登录即可见，不用改查询。

手动重扣（M31-3）走同一条 `chargeInvoice`，商户自动继承，无需额外参数。

## 不做的事

- 不改 `Subscription` 聚合与状态机：`merchant_id` 不参与任何业务判断
- 不在创建订阅接口加 `merchantId` 入参：见第 2 条
- 不做订阅/账单的商户级列表与越权防护：那是 M33-2，需要同时处理控制台视图与 404 语义
- 不回填历史订阅的商户：全部默认 `MRC-DEFAULT`，与历史扣款单一致，不制造假归属

## 后果

- 商户维度账务与对账对订阅收入成立：凭证、扣款单、控制台视图三处口径一致
- 新增一列与一个索引（`(merchant_id, created_at DESC)`），订阅表数据量小，迁移无压力
- 订阅仍只有平台密钥能改状态（激活/取消），商户只能看自己的扣款与账单，权限收敛留在 M33-2 一并设计
