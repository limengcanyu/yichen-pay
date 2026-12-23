# ADR 0112：普通支付单悬置的渠道回查收口

## 状态

已采纳（M71-1）

## 背景

ADR 0035 / 0036 给「扣款结果未知」建立了自动收口：重放原幂等键，或超过窗口后只读回查渠道。
但那套机制的扫描条件是 `invoice_id IS NOT NULL`——它服务的是订阅自动扣款，因为只有那条路径上
存在 `payment_method_id` 与幂等键，重放才是安全的。

普通支付（商户通过开放 API 创建、自带收银台）被明确排除在外。这些单停在 `PAYING` 之后没有任何
自动机制去看它们：

- 渠道已受理、用户也付了款，但出站 webhook 丢了（重试耗尽、端点短暂 5xx、验签密钥轮换）——
  本地永远 `PAYING`，账本上没有这笔钱，商户看不到入账，退款也无从发起。
- 渠道受理后连交易号都没回（`markPaying` 分支）——本地不知道渠道那边到底有没有这张单。

对账不是这个缺口的解。对账是按业务日批跑、按差异开工单，而工单的 `resolve` 只改工单状态，
**不会把支付单推进到终态**；运营处理完工单，支付单还是 `PAYING`。ADR 0036 之后，扣款单能自己
收敛，普通支付单不能，这个不对称本身就是个漏洞。

## 决策

### 1. 只回查，绝不重放

普通支付的渠道创建请求是 `CreateRequest(orderNo, amount, subject, null, null)`——**幂等键为空**
（`PaymentApplicationServiceImpl#createOnChannel`）。重放 `create` 就是向渠道二次下单，
用户可能被扣两次。这不是「理论上」的风险：Stripe 的 `POST /v1/payment_intents` 不带
`Idempotency-Key` 时每次都是新意图。

所以本任务只调用 `PaymentGateway#queryCharge(orderNo)`：纯只读，渠道不支持时返回空——
语义是「仍未知」，不是失败（ADR 0036 已定下这个约定）。

### 2. 与扣款收口互斥，两个任务不抢单

扫描条件带上 `invoice_id IS NULL` 且 `status = 'PAYING'`，与 `ChargeUnknownResolveJob` 的
`invoice_id IS NOT NULL` 严格互补。同一张单只会被其中一个任务看到，不存在两个定时任务同时
对一张单发起写操作的情况——虽然 `applyNotification` 本身有乐观锁兜底，但让两套节奏互相踩是
没必要的复杂度。

### 3. 安静足够久才查，且有窗口上限

两个时间边界，语义与 ADR 0035 不同：

- `after-hours`（默认 24 小时）：单至少安静这么久才进候选。用户付款是分钟级的事，回查一张
  刚创建 10 分钟的 `PAYING` 单只会打扰正常流程，也让渠道侧无谓多一次查询。
- `window-days`（默认 7 天）：超过这个窗口的单不再自动回查，只计入 Gauge。原因不是幂等键
  过期（本任务不重放），而是**查询成本**：渠道查询接口有速率配额，一张三个月前渠道自己都查不到
  的单如果每轮都被翻出来查一次，会把配额耗在永远不会有答案的单上。

超过窗口的单由 Gauge `yichen.payments.recover.parked` 与 WARN 日志暴露，交人工在渠道后台核对。

### 4. 复用扣款收口的回写路径

拿到渠道结果后不做第二套逻辑：成功的走 `applyNotification`（账本凭证 + Outbox 事件 +
`yichen.payments` 指标），拒付的走 `markFailed`。这条路径本来就被渠道 webhook 使用，
对 `invoice_id` 为空的单是安全的——`applyNotification` 里账单回写是按
`paymentOrders.findInvoiceId(orderNo)` 判空跳过的，普通支付单从来不进那段。

也就是说本任务要让 `PaymentApplicationService#recoverUnknownCharge` 对普通支付单可用。
它现在只检查 `status == PAYING`，没有 invoice 前置条件，可以直接复用；不需要新增领域方法。

### 5. 独立调度器与独立开关

不挂到 `SubscriptionBillingScheduler` 上。那个调度器由 `yichen.billing.scheduler-enabled` 总开关
控制，而支付悬置收口与订阅计费没有业务关系——把计费关掉不该连带关掉支付侧的兜底。

新开关 `yichen.payment.recover.enabled` 默认 `false`，与仓库里其他定时任务一致（生产显式开启）。
cron 默认 `0 20 */2 * * ?`（每两小时第 20 分）。之所以不是每 10 分钟：候选阈值是 24 小时，
查得更频只是重复查同一批单。

### 6. 指标按「动作结果」分，不按「单的来源」分

- `yichen.payments.recover.succeeded`：回查确认为成功的单数——这个数字大于 0 就意味着 webhook
  正在丢，是告警信号。
- `yichen.payments.recover.failed`：回查确认为失败的单数（用户在渠道侧放弃、意图过期），
  这类单自动收敛可以省掉人工关单。
- `yichen.payments.recover.still_unknown`：渠道查不到记录或仍在 `processing`，下一轮再看。
- `yichen.payments.recover.failures`：调用渠道抛异常的单数，单笔失败不中断整批。
- `yichen.payments.recover.parked`（Gauge）：超过窗口仍悬置的单数。

不复用 `yichen.billing.charge.unknown.*`：两组指标混在一起后，看板上就分不清「订阅扣款未知」
和「普通支付丢失」——前者是自动扣款链路的正常抖动，后者是 webhook 投递出了问题，处置动作完全不同。

### 7. 不回写 `updated_at`

`updated_at` 是「安静了多久」的判据。如果回查后为了「标记查过了」而 touch 一次，这张单会永远
停留在窗口下界附近，每轮都被选中——反而失去节流作用。仍未知的单保持原 `updated_at`，
靠 `window-days` 自然退出候选集。

## 后果

- 新增一个只读仓储查询与一个计数查询（`payment_order` 已有 `(status, updated_at)` 可用索引，
  实际数据量下顺序扫也够）；无迁移、无新表。
- 新增两个类（`PaymentRecoverJob`、`PaymentRecoverScheduler`），`PaymentApplicationService`
  零改动。
- 默认关闭，升级后行为不变；开启后每两小时最多回查 20 张 24 小时未动的普通 `PAYING` 单。
- 跨实例重复回查是无害的：`queryCharge` 只读，写入靠 `applyNotification` 的乐观锁收敛。

## 已知限制

- 只处理 `provider` 非空的单。渠道都没受理的单（`CREATED`、无 `provider`）不在范围内——
  那是下单失败，钱没动，应该由调用方重新下单或人工关单。
- 24 小时阈值覆盖不了「webhook 延迟 3 小时才到」这类正常晚到；晚到的回调会先把单收口，
  回查只是兜底，二者幂等。
- 没有「回查次数」记录。渠道长期返回 `processing` 的单会在窗口内每轮被查一次，直到窗口耗尽；
  这是 `batch-size` 能兜住的量级，不值得为此加一张表。

## 验证

- `PaymentRecoverJobIntegrationTest`：候选筛选（24 小时内不动、有 invoice、`provider` 为空
  三类都不入选）；回查成功把单收口为 `SUCCEEDED` 并写账本；回查失败收口为 `FAILED`；
  渠道查不到时保持 `PAYING` 且不 touch `updated_at`；超窗口只计入 parked 计数。
- 单元层面沿用 `ChargeUnknownResolveJob` 的 Tally 结构，异常边界只计数不中断。
