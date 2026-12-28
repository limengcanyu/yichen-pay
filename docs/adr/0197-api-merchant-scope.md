# ADR 0197：开放 API 的商户范围必须统一经 ApiMerchantScope，平台密钥不得被误限成默认商户

- 状态：已采纳
- 日期：2026-12-28
- 里程碑：M149
- 相关：ADR 0038（订阅子树的商户级隔离）、ADR 0037（订阅的商户归属）、
  ADR 0043（套餐主数据）、ADR 0196（控制台读接口按租户切片）、ADR 0165（校验脚本的空真）

## 背景

开放 API 也有一道租户防线，但它藏在一个三行的工具类里：

```java
static String of(Boolean merchantKey, String merchantId) {
    return Boolean.TRUE.equals(merchantKey) ? merchantId : null;
}
```

`ApiKeyFilter` 对**平台全局密钥也会写入 `MERCHANT_ATTRIBUTE`**（默认商户 `MRC-DEFAULT`），只有
商户密钥才额外写 `MERCHANT_KEY_ATTRIBUTE=true`。因此「属性是否为空」判不出该不该限制，必须看
`MERCHANT_KEY_ATTRIBUTE`——这就是 ADR 0038 立下的口径：**平台密钥不受限，商户密钥只看本商户**。

控制器里于是有了两种写法，长得几乎一样，语义差一整档：

| 写法 | 平台密钥 | 商户密钥 | 后果 |
|---|---|---|---|
| `ApiMerchantScope.of(merchantKey, merchantId)` | `null`（不限） | 本商户 | 正确 |
| 直接传 `merchantId` | 默认商户（被限） | 本商户 | **平台密钥反而比商户密钥看得更少** |

实测（M149 之前）：

| 端点族 | 写法 | 端点 |
|---|---|---|
| `/api/subscriptions`（11 个） | `ApiMerchantScope.of` | 正确 |
| `/api/invoices`（2 个）、`/api/payment-methods`（1 个）、`/api/plans` 的 4 个读 | `ApiMerchantScope.of` | 正确 |
| **`/api/payments`（4 个：建单、查询、退款、关单）** | **直接传 `merchantId`** | **平台密钥被限成默认商户** |
| `/api/subscriptions` 建单、`/api/plans` 建套餐 | 直接传 `merchantId` | 归属被钉到默认商户 |

`queryPayment(merchantId, orderNo)` 的语义是「跨商户按不存在处理」，所以**平台密钥查别家商户的
支付单会拿到 404**，退款与关单同理。这不是权限收紧了，是权限反转：超级密钥做不到的事，商户密钥
反而做得到。而且它是静默的——404 看起来就是「这单不存在」，日志里没有任何异常，构建全绿，
`OpenApiContractTest` 只比路径与方法，`MerchantApiKeyIntegrationTest` 只测商户密钥自己的单。

写入口的两处（建单、建套餐）行为上是等价的：`createPayment` / `createSubscription` / `createPlan`
都把 `null` 解释成「归入默认商户」，所以改成 `ApiMerchantScope.of` 传 `null` 落到的还是默认商户。
等价但口径不一，正是复制粘贴传播下一处读接口漏切的温床。

## 决策

**一、新增第 40 个校验脚本 `scripts/check_api_merchant_scope.py`，六段判定。**

- **R1 前缀诚实**：从 `ApiKeyFilter.MERCHANT_ALLOWED_PREFIXES` 解析商户可调前缀清单，清单非空，
  且每个前缀必须命中至少一个真实端点——拼错前缀或删掉端点后留下死前缀都红。
- **R2 范围覆盖**：落在这些前缀下的每个端点，方法体必须至少出现一次 `ApiMerchantScope.of(`。
- **R3 禁止裸用**：把方法体里的 `ApiMerchantScope.of(...)` 实参区间剔掉后，不得再出现 `merchantId`
  标识符——裸用就是把「是不是商户密钥」这个判断绕过去了。白名单只放行确实需要具体商户的场景，
  且每条必须写理由、必须命中真实端点。
- **R4 实参口径**：`ApiMerchantScope.of(` 的两个实参必须依次是 `merchantKey`、`merchantId`，
  传反了（`of(merchantId, merchantKey)`）会把商户密钥判成平台、把平台判成商户，编译一样通过。
- **R5 白名单诚实**：白名单条目必须命中真实端点，理由不短于 8 字，批注文字另写一句解释；僵尸条目报错。
- **R6 自证计数**（ADR 0165）：商户可调端点 ≥ 16、前缀 ≥ 4、`ApiMerchantScope.of` 调用总数 ≥ 16、
  `ApiMerchantScope` 类里 `static String of(` 恰好一个；任何一侧退化成 0 都不许报 OK。

**二、三处控制器改走同一条口径。**

| 文件 | 改动 | 行为变化 |
|---|---|---|
| `PaymentController`（建单/查询/退款/关单） | 补 `MERCHANT_KEY_ATTRIBUTE` 参数，四处改 `ApiMerchantScope.of(merchantKey, merchantId)` | **平台密钥不再被限成默认商户**（读、退款、关单跨商户可用）；商户密钥行为不变 |
| `SubscriptionController#create` | 同上 | 无（`null` 落默认商户 == 原来传默认商户） |
| `PlanController#create` | 同上 | 无（`resolveMerchantId(null)` 落默认商户） |

**三、`ApiMerchantScope.of` 加一道硬约束：商户密钥但商户为空时抛 `IllegalStateException`，不静默放开。**

商户密钥下 `MERCHANT_ATTRIBUTE` 与 `MERCHANT_KEY_ATTRIBUTE` 是 `ApiKeyFilter` 同一个分支一起写入的，
理论上不会只写其中一个。但这个类是整个开放 API 租户口径的唯一入口，一旦哪天有人改成「先写 key 标记、
后写商户」，`of` 会返回 `null`——权限从「本商户」扩到「全平台」，且没有任何日志。宁可 500 也不静默放宽。

## 取舍

- **不在控制器里做「商户是否存在」的校验**。范围参数只表达「要不要限制」，归属校验在用例层
  （`BillingMerchantScope.requireOwned`、`queryPayment` 的跨商户 404），两边职责不混。
- **不要求用注解替代显式调用**（如 `@MerchantScoped`）。注解会把范围变成「声明」，实参仍可能传错，
  与 ADR 0196 的取舍同型：判调用比判声明可靠。
- **不改 `MERCHANT_ALLOWED_PREFIXES` 的成员**。`/api/payments` 为什么在清单里是 M9 的决定（商户自助建单），
  这一期只修「进了清单却没按商户切」，不动清单本身。
- **不把 `/api/notifications`、`/api/reconciliation`、`/api/dev` 纳入规范**。它们只对平台密钥开放
  （前缀不在清单里），商户密钥在 `ApiKeyFilter` 就被 403，不存在范围判断。

## 已知限制

- R3 判的是「方法体里还有没有裸 `merchantId`」，判不了「`ApiMerchantScope.of(...)` 的返回值被丢掉」
  再拿别的变量去查库。运行时由 `ApiMerchantScopeIntegrationTest` 覆盖（平台密钥跨商户读、商户密钥越权 404）。
- R2 只认 `ApiMerchantScope.of(` 这一种写法，将来若引入批量解析（一个请求带多个商户范围）需要放宽。
- 商户密钥可调的写入口「归属是否落对」仍由各功能的集成测试守（例如 `PlanIntegrationTest` 的越权用例），
  本脚本只保证范围参数经过同一条口径。
- 前缀清单是静态解析（`List.of("/api/payments", ...)` 字面量）；改成读配置后脚本需要跟着改。

## 反向验证

`/tmp/m149_rev.py` 逐段 mutate 后跑脚本，跑完恢复；八段全部按预期红，基线绿：

| 段 | mutate | 期望 |
|---|---|---|
| 基线 | 不动 | 绿（24 个商户可调端点 / 5 个前缀 / 24 处 `of`） |
| R1 | 前缀里把 `/api/payments` 写成 `/api/payment` | 红：前缀命中不到端点 |
| R2 | 删掉 `InvoiceController#get` 的 `ApiMerchantScope.of(...)`，改传 `merchantId` | 红：R2 该端点没有范围解析 + R3 裸用 |
| R3 | `PaymentController#close` 改回直接传 `merchantId` | 红：R3 裸用 `merchantId` |
| R4 | `of(merchantKey, merchantId)` 改成 `of(merchantId, merchantKey)` | 红：实参顺序反了 |
| R5 | 白名单塞一条不存在的端点 + 一条空理由 | 红：命中不到 / 没写理由 |
| R6a | `MIN_ENDPOINTS` 抬到 500 | 红：只解析到 24 个 |
| R6b | 在 `ApiMerchantScope` 里再加一个 `static String of2(` | 红：`of` 不唯一 |

另有一层运行时证据：把 `PaymentController#get` 改回直接传 `merchantId`，
`ApiMerchantScopeIntegrationTest` 的第一例（平台密钥读别家商户的支付单）会红——静态守卫与运行时
断言分别覆盖「有没有写」与「写了是否生效」。
