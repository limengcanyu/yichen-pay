# ADR 0116：扣款未知单的手动回查

## 状态

已采纳（M74）

## 背景

三条悬置跑道到 M73 已经能在一屏看见，但**处置手段的完整度不对等**：

| 跑道 | 自动机制 | 控制台动作 |
|---|---|---|
| 普通支付悬置 | `PaymentRecoverJob` 每小时回查 | 「立即回查」（ADR 0113，只读、不动钱、对商户开放） |
| 扣款未知悬置 | `ChargeUnknownResolveJob` 每 10 分钟 | **只有「重扣」，且仅平台管理员** |
| 退款卡单 | `RefundRecoveryJob` 每分钟 | 无 |

扣款未知单是最需要人工介入的一类——账单还没收钱、客户可能已经被扣了、账上没记。运营在扣款尝试页
看到一张 `PAYING` 的行，唯一的按钮是「重扣」，而重扣在结果未知时是**禁止的**（会二次扣款，ADR 0035 明确
不做盲判）。于是运营手里没有任何安全动作，只能等自动任务下一轮跑到。

而安全动作其实已经存在：`PaymentApplicationService.recoverUnknownCharge`，M32-2/M71-2 已交付，
语义是「按原单号只读查渠道，查到才回写，查不到如实说仍未知」。它现在只挂在普通支付上。

## 决策

### 1. 端点挂在扣款尝试上，复用 `recoverUnknownCharge`

`POST /api/console/billing/charge-attempts/{paymentOrderId}/recover`。用例层零改动，直接复用
`recoverUnknownCharge`——它内部已经区分「查到成功 / 查到失败 / 仍未知 / 不是 PAYING / 缺支付方式」，
控制台不复制这套判定。

### 2. 存在性校验借用扣款尝试投影，普通支付单天然 404

普通支付单和扣款单同住 `payment_order` 表，直接放行会让一次误点用扣款路径去动普通支付单
（两者对「超窗口」的时间口径不同）。这里不新增 `invoice_id` 判空分支——新增的
`findChargeAttempt(paymentOrderId, scope)` 与列表共用同一份投影（`JOIN invoice` + `JOIN subscription`），
普通支付单本来就不在集合里，自然落到 404。

顺带的好处是**不泄露「这张支付单存在、只是不是扣款单」**：与越权 404 走同一个出口，探测面更小。

### 3. 对商户开放，不动钱

与「立即回查」同档（ADR 0113 决策 6）：只读查渠道、绝不发起扣款、不改账单在途名额，最坏结果是
多花一次渠道查询配额。商户自助修自己的单，符合「商户能不能自己把问题解决」的既有取向
（ADR 0038 / 0041 的同一标准）。越权一律 404——先按 `tenantScope` 查单，查不到就是不存在。

反例是「重扣」：它会真实扣钱，所以仍然只给 `PLATFORM_ADMIN`。两个按钮在同一个操作列、权限不同，
是刻意的。

### 4. 审计 `CHARGE_RECOVER`，与 `PAYMENT_RECOVER` 分开

两个动作走的代码相同，但单据类型不同、事后追溯时归属不同页面。合并成一个 action 会让「哪些支付悬置
被人查过」这件事从审计里消失。detail 记 outcome 与结果状态，和 ADR 0113 的格式一致。

### 5. 前端只在 `PAYING` 行给按钮

其余状态给「立即回查」没有意义（`SKIPPED` 会立刻返回，纯噪音）。`PAYING` 行同时保留「扣款在途」灰字
说明——那句话解释的是「为什么自动任务还没动」，按钮解决的是「我现在想确认一下」。

结果按 outcome 分别提示：`SUCCEEDED` / `FAILED` 刷新列表并提示结论；`STILL_UNKNOWN` 提示「渠道仍无定论」；
`SKIPPED` 提示「单据状态已变，刷新看看」；`UNRESOLVABLE` 提示缺支付方式，指向「去绑卡」。

### 6. 不做批量回查

与 ADR 0113 同一理由：批量按账单打渠道查询会打光配额，且这类单通常个位数。要批量等有明确运营诉求再谈。

## 后果

- `ConsoleViews` 加 `ChargeRecoverResult(paymentOrderId, outcome, status)`。
- `ConsoleBillingController` 加一个 POST，注入 `PaymentApplicationService`（已有的话复用）。
- `ConsoleSecurityConfig` 把该 POST 并入「商户自助、不扣钱」那组 `authenticated()`。
- 前端 `ChargeAttemptView` 加按钮与结果提示，`api/console.ts` 加 `recoverChargeAttempt`。
- 无迁移、无新表、无新指标。

## 已知限制

- 手工把普通支付单的号打到扣款回查端点会得到 404（不是 409）：投影本身就是扣款尝试集合，
  集合外的一律「不存在」。代价是排查误调用时看不到「它其实是支付单」这层提示，只能靠日志里的单号去查。
- 回查只确认条款状态，不改账单在途名额；`SUCCEEDED` 之后账单变 `PAID` 是 `applyNotification` 的既有行为。
- 退款卡单仍无手动动作：退款重放由补偿任务每分钟跑，人工介入的收益低于扣款侧（退款不涉及「客户已被扣钱
  而账面没记」）。留待有具体诉求时再补。

## 验证

- `ConsoleChargeRecoverIntegrationTest`：查到成功 → 账单 `PAID` 且审计留痕；仍未知 → 单保持 `PAYING`；
  普通支付单 → 409；他商户扣款单 → 404；未登录 → 401。
- `ChargeAttemptView.spec.ts`：`PAYING` 行有「立即回查」，点击调接口并按 outcome 提示；
  `FAILED` 行不给该按钮。
