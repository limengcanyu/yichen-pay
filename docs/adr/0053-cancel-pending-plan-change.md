# 0053 撤销待生效的换套餐登记

- 状态：已采纳
- 日期：2026-12-20
- 关联：ADR 0051（换套餐）、ADR 0052（升级立即补差）

## 背景

ADR 0051 让 `ACTIVE` 订阅的换套餐先登记为「待生效」（`pending_plan_code` / `pending_amount_minor` /
`pending_plan_price_id`），到当前账期结束后由计费任务切换。登记之后客户常常反悔：销售报错套餐、
客户临时改预算、内部审批没通过。

领域方法 `Subscription.cancelPendingPlanChange(now)` 在 ADR 0051 就写好了（清空三个待生效字段、
不动账期与状态），但一直没有任何入口能用：既没有用例方法，也没有 REST 与按钮。结果是客户一旦登记，
只能等到期末自动切换后再反向换回来，白白多出一个账期的错价。

## 决策

### 1. 只撤销「待生效」，不撤销「已生效」

撤销的对象是尚未生效的登记，语义是「这件事没发生过」：订阅的 `planCode` / 金额 / 价目本来就是旧值，
清空 pending 后不需要任何补偿，也不产生账单、退款或账本分录。已生效的换套餐（试用期立即切换、
升级立即补差）不适用撤销，要改只能再发起一次换套餐。

### 2. 没有待生效登记时返回 409

`cancelPendingPlanChange` 在无登记时是幂等的空操作，但 REST 层不做静默成功：没有登记就说明客户端
拿到的状态已经过期（或点错了按钮），返回 409 `PlanChangeRejectedException` 让前端刷新，
而不是假装撤销成功。状态不允许（`PAST_DUE` / `CANCELED`）同样按 409 —— 这些状态本来就不会有 pending。

### 3. 用例层做商户归属校验，越权统一 404

`cancelPendingPlanChange(subscriptionId, scopeMerchantId)` 复用 `requireSubscription`：订阅不存在与
跨商户访问都返回 404，与换套餐、查详情保持一致，不泄露订阅归属。

### 4. 两个入口同源，控制台留痕

- 开放 API：`DELETE /api/subscriptions/{id}/plan-change`（幂等语义由 409 边界保证，不做重试友好）；
- 控制台：`DELETE /api/console/billing/subscriptions/{subscriptionId}/plan-change`，写审计
  `SUBSCRIPTION_PLAN_CHANGE_CANCEL`，detail 记录被撤销的套餐编码与金额（不含任何密钥或支付信息）。

控制台安全配置里这个 `DELETE` 必须与取消订阅、结束试用、换套餐同组声明为 `authenticated()`，
并排在 `/api/console/billing/**` 的 `PLATFORM_ADMIN` 之前，否则商户用户会被 403。

### 5. 前端只在真的有待生效登记时给按钮

订阅详情的「待生效」行加「撤销」按钮，仅当 `pendingPlanCode` 非空时展示，走 `ElMessageBox.confirm`
二次确认，成功后重新拉详情（待生效行消失、账单与操作按钮不变）。列表页不提供入口，避免误触。

## 不做

- **撤销已生效的换套餐**：需要反向换套餐 + 退款/补差，走 ADR 0051 / 0052 的正常路径，不做隐式回滚。
- **撤销后自动重算账单**：登记阶段没有产生账单，无需重算。
- **批量撤销**：单订阅粒度足够，批量属于运营后台范畴。

## 后果

- 客户可以在期末前任意撤销，计费任务按原套餐推进账期与出账；
- `pending_plan_code` 为空时撤销返回 409，前端需要把它当「状态已变化」处理而不是错误弹窗；
- 审计多一种动作 `SUBSCRIPTION_PLAN_CHANGE_CANCEL`。
