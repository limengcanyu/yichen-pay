# 0057 订阅暂停与恢复：冻结账期、恢复顺延

- 状态：已采纳
- 日期：2026-12-20
- 关联：ADR 0031（计费任务）、ADR 0032（账单逾期）、ADR 0039（逾期收口）、
  ADR 0050（试用到期收口）、ADR 0051（换套餐）

## 背景

订阅目前只有 `TRIALING` / `ACTIVE` / `PAST_DUE` / `CANCELED` 四态，想「停一段时间再续」只能取消再重建：
订阅号变了、历史账单断了、支付方式要重绑、控制台里的客户视图也断了。现实里这个动作很常见
（季节性停业、纠纷冻结、客户要求延后一个月）。要补这个动作，必须回答四件事：

1. 暂停是不是新状态，允许从哪些状态进入、能退到哪里；
2. 暂停期间账期与出账怎么办，已出的账单收不收；
3. 恢复时账期从哪算——重开当期，还是按暂停时长顺延；
4. 暂停起点存哪。

## 决策

### 1. 新增 `PAUSED` 状态，只与 `ACTIVE` 互通

状态机白名单加两条：`ACTIVE → PAUSED`、`PAUSED → ACTIVE`；`PAUSED → CANCELED` 保留
（暂停中直接取消是终态，符合既有 `cancel` 的分支：非 `ACTIVE` 一律立即取消）。
`TRIALING` 不允许暂停——试用期暂停没有商业意义，还会让试用到期任务（ADR 0050）无从判断。
已登记到期取消（`cancelAtPeriodEnd = true`）的 `ACTIVE` 也不允许暂停，否则「到期取消」和
「暂停顺延」两个时间点会互相打架；先撤销取消再暂停。

### 2. 暂停只冻结未来出账，已出账单照常收

> **已被 ADR 0058 修订**：已出账单在暂停期间也不再发起扣款，改为「不扣、不消耗阶梯、不转逾期」，
> 恢复后按剩余阶梯继续。下面保留原始论证，便于回溯当时的取舍。

三个后台任务都按状态过滤，`PAUSED` 天然被跳过，**任务代码零改动**：

- `SubscriptionBillingJob` 只扫 `ACTIVE`（账期推进 + 出账）；
- `InvoiceOverdueJob` 只把 `ACTIVE` 置 `PAST_DUE`；
- `PastDueClosureJob` 只扫 `PAST_DUE`；
- `SubscriptionChargeJob` 扫的是 `OPEN` 账单，与订阅状态无关——**暂停前已出的账单继续自动扣款**。
  钱对应的是已经提供过的服务，暂停不该成为拖欠的理由；要退这笔钱走既有退款/作废流程（ADR 0042/0054）。

手动出账在 `PAUSED` 下拒绝：`issueInvoice` 用例先校验状态，非 `TRIALING` / `ACTIVE` 抛
`IllegalStateTransitionException` → 400，避免运营在冻结期凭空造出一期应收。

### 3. 恢复按暂停时长顺延账期，不重开当期、不折算、不退款

`resume(now)` 计算 `shift = max(0, now - pausedAt)`，把 `currentPeriodStart` 与 `currentPeriodEnd`
整体平移到 `+shift`，清空 `pausedAt`，状态回到 `ACTIVE`。语义是「这段服务时间被冻结，不算消费」：

- 暂停发生在账期中间时，剩余账期原样保留（不是重开一整期，也不按天折算金额）；
- 暂停很久导致顺延后 `currentPeriodEnd` 仍在未来，计费任务等到那个时间点才推进；
- 试用期不可暂停，所以不涉及「试用期被顺延」。

账期规则（`BillingPeriod` 与锚定日）不动：顺延只平移时间点，下一次推进仍按原单位与锚定日算。

### 4. 暂停起点落在新列 `paused_at`

`subscription.paused_at`（V25，可空 `timestamptz`），恢复后置空；V26 重建 `ck_subscription_status`，
把 `PAUSED` 加进 V14 的四态白名单。不复用 `updated_at`：

- `updated_at` 会被换套餐、换卡、价目迁移以外的写操作刷新，作为暂停起点会算错顺延时长；
- ADR 0039 敢用 `updated_at` 表示「进入逾期时间」，前提是 `PAST_DUE` 期间没有任何写入方，
  `PAUSED` 不满足这个前提（暂停中仍可换卡、可取消）。

`Subscription.restore` 加 19 参主实现（`pausedAt` 追加在末尾），旧重载保持委托，与 ADR 0052/0051 的模式一致。

### 5. 控制台两个端点 + 审计；前端只做列表动作与状态展示

`POST /api/console/billing/subscriptions/{id}/pause|resume`，复用 `requireSubscription` 做存在性与
商户归属校验（越权与不存在统一 404），写审计 `SUBSCRIPTION_PAUSE` / `SUBSCRIPTION_RESUME`；
`ConsoleSecurityConfig` 把这两个 POST 并入既有那组 `authenticated()`，并排在
`/api/console/billing/**` 的 `PLATFORM_ADMIN` 之前。开放 API 不提供暂停（这是运营动作，
不是客户自助动作，避免误触）。前端订阅列表操作列加「暂停」（仅 `ACTIVE` 且未登记到期取消）与
「恢复」（仅 `PAUSED`），订阅详情展示「暂停于」。

## 不做

- **暂停时按剩余时间退款或抵扣**：涉及退款与重新出账，与 ADR 0054 的降级退款边界重叠，另开。
- **暂停期间免收已出账单**：见决策 2。
- **定时暂停 / 自动恢复**：需要新增调度与「计划暂停时间」字段，本期只做人工动作。
- **暂停时长统计与计费豁免报表**：属报表需求。

## 后果

- 客户可以「冻结再续」，订阅号、账单链、支付方式都保留；
- 三个计费任务与扣款任务零改动，风险集中在状态机与账期平移两处，测试覆盖这两点；
- 暂停中换卡仍可行（`PaymentMethodApplicationService` 不校验订阅状态），但换套餐被
  `requirePlanForChange` 的状态校验挡住（只允许 `TRIALING` / `ACTIVE`）。
