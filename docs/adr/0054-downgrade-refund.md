# 0054 降级立即生效并按剩余时间退差价

- 状态：已采纳
- 日期：2026-12-20
- 关联：ADR 0012（退款两阶段）、ADR 0051（换套餐）、ADR 0052（升级补差）、ADR 0053（撤销待生效）

## 背景

ADR 0052 只解决了升级（收钱），降级仍然登记到下一账期生效、不退差价：客户付了 199 元用了一周就想降到
99 元，得再等三周，且当期多付的钱没有出口。补齐降级的能力，订阅变更才算形成闭环：
升级补差（收）、降级退差（退）、撤销待生效（不动钱）。

降级涉及**资金流出**，比补差风险高：要动退款单、渠道部分退款、账本冲回，还要回答「账单还没付怎么办」。

## 决策

### 1. 只有「当前账期账单已支付」才立即降级并退款

`ACTIVE` 降级按当前账期账单（`kind=PERIOD` 且 `periodStart = currentPeriodStart`）的状态分流：

- 账单 `PAID` 且带 `paymentOrderId` → **立即降级 + 按剩余时间退差价**；
- 账单 `OPEN` / `DRAFT` / 不存在 → 沿用 ADR 0051，登记到下一账期生效，**不产生退款**。

理由：未支付的账单不该产生资金流。要「立即降级又少收钱」只能改已出账单金额（或作废重开），
那会推翻 ADR 0042 / 0052 反复确认的「不重开账单」结论，留给后续单独决策。

### 2. 退款金额按秒折算两侧后相减

`BillingProration.downgradeRefund(oldAmount, newAmount, periodStart, periodEnd, now)`：

```
退款 = remaining(旧价) - remaining(新价)     （clamp 到 >= 0）
```

与升级补差共用同一套折算，保证「升级再降级」在同一时刻的金额能对回去。结果小于 1 分时为 0：
退 0 元仍照常降级，只是不建退款单。

### 3. 复用既有退款两阶段，不新建退款通道

调用 `PaymentApplicationService.refund(RefundCommand(merchantId, paymentOrderId, amount, idempotencyKey, reason))`：

- 幂等键 `PLAN-<账单号>-<目标价目ID>`：同一账单同一目标套餐重复调用返回同一退款单；
- 走「事务内落 `REFUNDING`/`PROCESSING` → 事务外调渠道 → 事务内回写结果、账本与 Outbox」的既有链路，
  账本按 ADR 0012 冲回，Webhook 发 `refund.succeeded` / `refund.failed`；
- 退款金额超过支付单可退余额（该账单曾被部分退款）→ 前置校验失败 409，不做部分退。

### 4. 先落订阅降级，再发起退款；退款失败不回滚套餐

事务边界：订阅降级在事务内提交，退款作为独立两阶段流程随后发起。渠道确定性失败时退款单为 `FAILED`，
订阅**保持已降级**——自动回滚会让「钱已退、套餐没降」或「套餐回滚、退款重放」两类错配更难收敛。
失败暴露给运营：`refund.failed` 事件、`yichen.refunds` 指标、退款单列表可见，人工重试或补退。

### 5. 报价区分「立即退款」与「下一账期」

`PlanChangeQuote.effective` 增加 `NOW_REFUND`，并新增 `refundAmountMinor`（降级且可退时 > 0）：

- 升级（已付）：`NOW` + `prorationAmountMinor`；
- 降级（已付）：`NOW_REFUND` + `refundAmountMinor`；
- 降级（未付）与等价：`NEXT_PERIOD`，两个金额都为 0。

报价与执行共用同一段判断与折算，前端直接展示「立即生效，退 ¥X」。

### 6. 退款后订阅金额与价目同步替换

新增 `Subscription.downgradePlanNow(planCode, amount, planPriceId, now)`：仅 `ACTIVE`，要求
`amount < 当前金额`，替换 `planCode` / 金额 / 价目、清空待生效登记、`updatedAt = now`。
与 `upgradePlanNow` 对称，不复用 `schedulePlanChange`（那条路不动当前账期）。

## 不做

- **未支付账单的立即降级**：需要改已出账单金额或作废重开，另开 ADR。
- **按整月/按天退款**：只保留按秒一种口径。
- **退款失败自动回滚套餐**：见决策 4。
- **差额抵扣下一张账单**：需要账单间余额结转，属于账务增强，本期不做。

## 后果

- 客户降级后立刻少付，同时收到一笔部分退款，账本冲回，Webhook 通知；
- 降级请求可能因历史部分退款导致「可退余额不足」而 409，需要在文案里说明；
- 控制台换套餐对话框需要区分三种提示：补差 / 退款 / 下一账期生效；
- `BillingProration` 单元测试补齐降级边界（退款为 0、新价等于旧价、非 `ACTIVE`）。
