# ADR 0117：退款卡单的手动重放

## 状态

已采纳（M75）

## 背景

M74 补齐了扣款未知单的手动回查（ADR 0116），三条悬置跑道里只剩退款侧没有人工动作：

| 跑道 | 自动机制 | 控制台动作 |
|---|---|---|
| 普通支付悬置 | `PaymentRecoverJob` 每小时回查 | 「立即回查」（ADR 0113） |
| 扣款未知悬置 | `ChargeUnknownResolveJob` 每 10 分钟 | 「立即回查」（ADR 0116） |
| 退款卡单 | `RefundRecoveryScheduler` 每分钟重放 | M75 之前无 |

退款单只有 `PROCESSING` 一种未完成状态（`REFUNDING` 不落库）。退款走两阶段：阶段一在事务内落
`PROCESSING` 并提交，事务外才调渠道，阶段二回写结果、账本与 Outbox。进程在两次提交之间挂掉，或渠道
返回含糊结果，退款单就停在 `PROCESSING`，只能等 `RefundRecoveryScheduler` 下一轮。

平台的自动化本身是可靠的（每分钟一轮），所以这不是「卡了没人管」，而是「运营现在就想确认一下」。
与 M74 的差别在于：这里的动作**会写**——真调一次 `gateway.refund`。

## 决策

### 1. 端点挂在退款单上，新增 `replayRefund` 而不复用 `recoverStaleRefunds`

`POST /api/console/refunds/{refundId}/replay`。

不能复用 `recoverStaleRefunds()`：它按 `processingTimeoutSeconds` 过滤扫描结果（只捞「安静够久」的单），
手动重放的语义恰恰是「不等超时，现在就试一次」。所以 `PaymentApplicationService` 新增
`replayRefund(refundId, scopeMerchantId)`，内部与补偿任务共用同一段执行路径：按原退款单号构造
`RefundRequest` → `gateway.refund` → `completeRefund`。

### 2. 会写钱，但仍然对商户开放

这是与「重扣」的关键区别。扣款重放被限制在 `PLATFORM_ADMIN`（ADR 0034），因为它会**再扣一次钱**；
退款重放不会——渠道按退款单号幂等（Stripe `Idempotency-Key`、假渠道按 `refundNo` 去重），重放只可能
让「渠道已退的钱」被本地记上，不存在退两次。加上后台补偿任务本来每分钟就在做同一件事，把它藏起来
只延长故障时间。因此按 `authenticated()` 放行，越权由用例层按 404 拒绝（ADR 0038 / 0041 的同一标准）。

### 3. 复用既有两阶段的幂等守卫，不新增状态判断分支

`doCompleteRefund` 开头就有守卫：`refund.status() != PROCESSING` 直接返回。所以：

- 重复点「立即重放」→ 第二次拿到 `SKIPPED`，不会二次记账、不会多一张凭证；
- 手动重放与补偿任务撞车 → 谁先拿到守卫谁生效，另一个空转。

控制台只把 outcome 翻成人话，不复制这套判定。

### 4. 四种 outcome

`RefundReplayOutcome`：`SUCCEEDED` / `FAILED` / `STILL_PROCESSING` / `SKIPPED`。

- `SKIPPED`——单据已不在 `PROCESSING`（终态），本次什么都没做；
- `STILL_PROCESSING`——渠道抛可重试异常，单保持 `PROCESSING`，等下一轮；
- `SUCCEEDED` / `FAILED`——`completeRefund` 回写后的结果。

`STILL_PROCESSING` 必须与 `FAILED` 分开：前者是「渠道还没给话」，后者是「渠道明确拒绝，退款单已终态、
支付单的退款额度已释放」。把两者混成「失败」会让运营以为可以换个方式再退。

### 5. 审计 `REFUND_REPLAY`，指标 `yichen.refund.manual_replay{outcome}`

审计 action 与开放 API 的 `REFUND_CREATE`、补偿任务的日志分开，事后能回答「这张单是谁手动催的」。
指标按 outcome 打标签，用于判断「手动重放是不是真在解决问题」——若 `STILL_PROCESSING` 长期占多数，
说明渠道本身不稳，该去查渠道而不是催按钮。

### 6. 前端只给 `PROCESSING` 行按钮

退款列表现有列是「退款单号 / 状态 / 退款金额 / 支付单号 / 商户订单号 / 创建时间 / 渠道退款号 / 失败原因」，
没有操作列。新增最后一列，只对 `PROCESSING` 行渲染「立即重放」，其余行留空——终态单点了只会拿到
`SKIPPED`，纯噪音。按钮带二次确认，文案写明「按原退款单号调渠道，渠道幂等不会重复退款」。

### 7. 不做批量重放、不做自动「立刻重试」

批量重放等于把补偿任务的节奏打乱成全量扫描，且这类单通常个位数。要与不要，等有明确运营诉求再谈。

## 后果

- `PaymentApplicationService` 加 `replayRefund` 与新枚举 `RefundReplayOutcome`；实现复用
  `gateway.refund` + `completeRefund`，不改领域模型。
- `PayMetrics` 加 `refundManualReplay(outcome)` 计数器。
- `ConsoleViews` 加 `RefundReplayResult(refundId, outcome, status)`。
- `ConsolePaymentQueryController` 加一个 POST：先 `findRefundDetail` 做存在性与归属校验（否则 404），
  重放后再取一次状态回给前端。
- `ConsoleSecurityConfig` 把该 POST 并入「商户自助」那组 `authenticated()`。`/api/console/**` 的兜底
  本来也是 `authenticated()`，显式声明是为了锁住语义、防止将来 `refunds/**` 被收严时误伤。
- 前端 `RefundListView` 加操作列，`api/console.ts` 加 `replayRefund`，`types.ts` 加 `RefundReplayResult`。
- 无迁移、无新表。

## 已知限制

- 手动重放不区分「卡了多久」：一张刚进入 `PROCESSING` 几秒的单也能被点，此时渠道那边可能还在处理，
  结果多为 `STILL_PROCESSING`。这是刻意的——运营点按钮的动机就是「不想等」。
- 重放不加跨进程锁：两个运营同时点，会各发一次 `gateway.refund`，靠渠道幂等兜底。本地只会记一次账
  （`doCompleteRefund` 守卫），但渠道侧会多一次调用。
- 退款重放只重放「已落库的退款单」，不能修复「阶段一没提交就崩了」的单——那种单在本地根本不存在，
  归渠道账单对账（ADR 0010 的 `CHANNEL_ONLY`）。

## 验证

- `ConsoleRefundReplayIntegrationTest`：`PROCESSING` 单重放成功 → 退款单 `SUCCEEDED`、支付单
  `PARTIALLY_REFUNDED` 且 `refunded_minor` 记上、凭证一张、审计留痕；重复重放 → `SKIPPED` 且凭证仍一张；
  他商户退款单 → 404 且那张单仍 `PROCESSING`、无审计；不存在 → 404；未登录 → 401。
- `RefundListView.spec.ts`：`PROCESSING` 行有「立即重放」并按 outcome 提示；终态行无按钮。
- 假渠道造不出「渠道可重试异常」，`STILL_PROCESSING` 分支由代码审查与日志覆盖，不写自动化用例。
