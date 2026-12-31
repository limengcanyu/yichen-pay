# API 参考

HTTP 契约以 [openapi.yaml](openapi.yaml) 为唯一事实来源（OpenAPI 3.0.3），可直接导入
Swagger Editor、Postman 或 Apifox 调试。

!!! warning "生产鉴权"
    未配置 `YICHEN_API_KEY` 时业务接口默认无认证，生产部署必须配置该密钥，并置于带限流与 TLS 的网关之后。
    配置后，支付、退款、对账与调试接口要求请求头 `X-API-Key`；渠道通知仍由适配器验签。
    调试端点 `/api/dev/**` 默认关闭，仅本地演示时通过 `YICHEN_DEV_ENDPOINTS_ENABLED=true` 开启。

## 端点

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/api/payments` | 创建支付单（按幂等键去重） |
| `GET` | `/api/payments/{orderNo}` | 查询支付单 |
| `POST` | `/api/payments/{orderNo}/refunds` | 发起全额或部分退款 |
| `POST` | `/api/payments/{orderNo}/close` | 关闭未支付的支付单（先渠道后本地，幂等） |
| `POST` | `/api/notifications/{provider}` | 接收渠道异步通知（适配器验签） |
| `POST` | `/api/reconciliation/batches?bizDate=YYYY-MM-DD` | 触发日终对账 |
| `GET` | `/api/reconciliation/batches/{batchId}` | 查询批次明细与差错工单 |
| `POST` | `/api/reconciliation/batches/{batchId}/rerun` | 重跑批次（补录流水后闭合差异） |
| `POST` | `/api/reconciliation/statements?provider=fake` | 导入渠道流水（按流水号幂等） |
| `POST` | `/api/reconciliation/tickets/{ticketId}/resolve` | 处理差错工单 |
| `POST` | `/api/dev/payments/{orderNo}/pay` | 模拟渠道支付成功（仅调试） |
| `POST` | `/api/subscriptions` | 创建订阅（创建即 `TRIALING`） |
| `GET` | `/api/subscriptions?customerId=...&limit=50` | 按客户查询订阅 |
| `GET` | `/api/subscriptions/{subscriptionId}` | 查询订阅 |
| `POST` | `/api/subscriptions/from-plan` | 按套餐编码建订阅（金额与账期由套餐推导） |
| `GET` | `/api/subscriptions/{subscriptionId}/plan-quote?planId=...` | 换套餐报价（升级补差 / 降级退款 / 期末生效） |
| `POST` | `/api/subscriptions/{subscriptionId}/plan` | 换套餐（试用期与升级立即生效，已付降级立即退款，其余期末生效） |
| `DELETE` | `/api/subscriptions/{subscriptionId}/plan-change` | 撤销待生效的换套餐（无登记 409） |
| `POST` | `/api/subscriptions/{subscriptionId}/activate` | 结束试用，进入 `ACTIVE` |
| `POST` | `/api/subscriptions/{subscriptionId}/cancel` | 取消订阅（`ACTIVE` 登记为到期取消） |
| `POST` | `/api/subscriptions/{subscriptionId}/invoices` | 按当前账期出账（同账期幂等） |
| `GET` | `/api/subscriptions/{subscriptionId}/invoices?limit=50&kind=PERIOD` | 查询订阅账单，可按类型过滤（ADR 0055） |
| `GET` | `/api/invoices/{invoiceId}` | 查询账单 |
| `POST` | `/api/invoices/{invoiceId}/payments` | 为账单创建支付单（在途单复用，返回 201 + `{id}`） |
| `POST` | `/api/plans` | 创建套餐（同商户 `code` 唯一，重复 409） |
| `GET` | `/api/plans?limit=50` | 套餐列表（商户密钥只返回本商户） |
| `GET` | `/api/plans/{planId}` | 查询套餐（含当前在售价目版本） |
| `POST` | `/api/plans/{planId}/prices` | 改价（退役旧版本 + 新版本生效，不动存量订阅） |
| `GET` | `/api/plans/{planId}/prices?limit=50` | 价目历史（版本号倒序） |
| `POST` | `/api/subscriptions/{subscriptionId}/payment-methods` | 绑定支付方式（自动替换旧方法） |
| `GET` | `/api/subscriptions/{subscriptionId}/payment-methods?limit=50` | 查询支付方式（脱敏，不含 token） |
| `DELETE` | `/api/payment-methods/{paymentMethodId}` | 解绑支付方式（幂等，204） |
| `GET` | `/api/console/plans?status=&merchantId=` | 控制台查套餐分页（按登录商户切片） |
| `POST` | `/api/console/plans` | 控制台创建套餐（归属取登录商户，管理员可指定，写审计 `PLAN_CREATE`） |
| `POST` | `/api/console/plans/{planId}/archive` | 控制台归档套餐（已归档再归档 400，写审计 `PLAN_ARCHIVE`） |
| `GET` | `/api/console/plans/{planId}/prices` | 控制台查套餐价目历史（版本倒序） |
| `POST` | `/api/console/plans/{planId}/prices` | 控制台改价（退役旧版本、插新版本，写 `PLAN_REPRICE`） |
| `GET` | `/api/console/plans/{planId}/price-migrations` | 控制台查迁移批次历史（版本倒序，`limit` 默认 20） |
| `POST` | `/api/console/plans/{planId}/price-migrations` | 控制台迁移存量订阅到新价目（分批、幂等，写 `PLAN_PRICE_MIGRATE`） |
| `GET` | `/api/console/billing/subscriptions/{subscriptionId}` | 订阅详情（支付方式脱敏 + 账单统计 + 最近账单与尝试） |
| `GET` | `/api/console/billing/invoices/{invoiceId}` | 账单详情（来源订阅摘要 + 全部扣款尝试） |
| `GET` | `/api/console/billing/invoices/summary?subscriptionId=&merchantId=&kind=` | 账单金额概览（总计 + 按状态、按类型分桶） |
| `GET` | `/api/console/billing/charge-attempts?status=&invoiceId=` | 控制台查扣款尝试（按登录商户切片，商户只读） |
| `GET` | `/api/console/billing/charge-attempts/summary` | 扣款停滞概览（按待收账单去重，按原因分桶，五个原因固定返回） |
| `GET` | `/api/console/billing/ledger-integrity?limit=` | 账本一致性巡检（凭证缺失/不平/金额不符，仅平台管理员） |
| `GET` | `/api/console/overview` | 运营总览（今日支付/退款、对账积压、账本巡检、Webhook 积压、扣款停滞、三类悬置，七区块一次返回） |
| `GET` | `/api/console/stats/daily?from=&to=&merchantId=` | 支付与退款按日趋势（空日补 0，日界同对账时区） |
| `POST` | `/api/console/payments/{orderNo}/close` | 控制台关单（商户自助，写审计 `PAYMENT_CLOSE`） |
| `GET` | `/api/console/payments?from=&to=` | 支付列表按业务日区间收窄（含端点，与状态/订单号可组合） |
| `GET` | `/api/console/refunds?from=&to=` | 退款列表按退款日区间收窄（与 paymentId、状态可组合） |
| `POST` | `/api/console/refunds/{refundNo}/replay` | 手动重放卡在处理中的退款（按退款单号幂等，商户自助，写审计 `REFUND_REPLAY`；等锁超过上限回 409） |
| `POST` | `/api/console/payments/{orderNo}/manual-review` | 给悬置支付单盖「已核对」（不动单据状态，商户自助，写 `MANUAL_REVIEW_MARK`） |
| `POST` | `/api/console/refunds/{refundNo}/manual-review` | 给卡在处理中的退款盖「已核对」（同上，写 `MANUAL_REVIEW_MARK`） |
| `POST` | `/api/console/manual-reviews/{reviewId}/revoke` | 撤销一条结案标记（留痕不删行，写 `MANUAL_REVIEW_REVOKE`） |
| `POST` | `/api/console/manual-reviews/{reviewId}/ledger-entry` | 为「线下已结」的结案补一张凭证 `JE-MANUAL-<单号>`（无请求体，仅平台管理员，写 `MANUAL_ENTRY_POST`；等锁超过上限回 409） |
| `POST` | `/api/console/ledger/entries/{entryNo}/reverse` | 红冲一张人工补账凭证：写 `JE-REVERSAL-<原凭证号>`（body 只有原因，仅平台管理员，写 `MANUAL_ENTRY_REVERSE`；等锁超过上限回 409） |
| `GET` | `/api/console/ledger/entries?entryNos=A,B` | 批量取凭证明细，供巡检行展开下钻（逗号分隔、去重后 1–50 张，未知号安静跳过；仅平台管理员，只读不写审计；`entryNos` 必须整体 URL 编码，`#` 是补账重补序号） |
| `GET` | `/api/console/manual-reviews?targetType=&status=&conclusion=&from=&to=&unbooked=` | 人工结案台账：按结案记录分页，一行带出单据当前状态、撤销信息、`stopsRetry` 与 `hasLedgerEntry`（`status` 指结案是否生效，不是单据状态；`unbooked=true` 只看线下已了结但账上无凭证） |
| `GET` | `/api/console/manual-reviews/summary` | 台账汇总：生效 / 已撤销 / 生效且仍悬置 / 生效且已收敛 / 已了结但账上无凭证 |
| `GET` | `/api/console/reconciliation/daily?from=&to=` | 对账差异按日趋势（按业务日归日，零差异批次也出现） |
| `GET` | `/api/console/reconciliation/batches?bizDate=&provider=` | 批次按单个业务日 / 渠道收窄（趋势柱下钻、定位单渠道批次） |
| `GET` | `/api/console/reconciliation/tickets?status=&diffType=` | 差异工单跨批次分页（待处理优先） |
| `POST` | `/api/console/reconciliation/tickets/resolve` | 批量处理差异工单（三段结果，备注必填，仅平台管理员，写审计 `RECON_TICKET_RESOLVE`） |
| `GET` | `/api/console/reconciliation/tickets/aging` | 工单账龄四档积压（四档固定全量返回，商户切片） |
| `GET` | `/api/console/reconciliation/tickets/{ticketId}` | 工单详情：工单本体 + 批次摘要 + 处置时间线 + 本地单据回指 |
| `POST` | `/api/console/reconciliation/batches/{batchId}/rerun` | 重跑批次并返回重跑前后差异对比（仅平台管理员，写审计 `RECON_BATCH_RERUN`） |
| `GET` | `/api/console/reconciliation/rerun-logs?bizDate=&limit=` | 该业务日的重跑历史（只存计数，倒序，仅平台管理员） |
| `POST` | `/api/console/billing/charge-attempts/{paymentOrderId}/retry` | 手动重扣失败的尝试（仅平台管理员，写审计 `CHARGE_RETRY`） |
| `POST` | `/api/console/billing/charge-attempts/{paymentOrderId}/recover` | 手动回查结果未知的扣款单（只读查渠道，商户自助，写审计 `CHARGE_RECOVER`） |

## 订阅与账单

- 账期 `[periodStart, periodEnd)` 与 `trialEnd` 由调用方显式给定，服务端不做自然月推算
- 按套餐建订阅（`POST /api/subscriptions/from-plan`）时由套餐推导：金额抄**当前在售价目**作为快照，
  账期按套餐的 `periodUnit` / `periodLength` 推进（`MONTH` 按自然月并在月末钳制，锚定日取 `startAt` 的日号），
试用期从当前时间起算 `trialDays` 天；只有 `ACTIVE` 套餐可用，
  已归档返回 409，`startAt` 省略为当前时间；订阅同时记下价目来源 `plan_price_id`（ADR 0043 / 0046）
- 改价（`POST /api/plans/{planId}/prices`）在一个事务里退役旧价目、插入新版本并同步套餐投影：金额与币种
  校验失败、新价与当前价相同、套餐已归档均 409，金额非正数 400；**续费出账仍按订阅金额快照**，
  改价只影响之后新建的订阅，`effectiveFrom` 仅作记录（ADR 0046）
- 创建订阅即 `TRIALING`；激活是显式动作，不因 `trialEnd` 到点自动触发
- 出账按 `(subscriptionId, periodStart)` 幂等，重复调用返回既有账单号；`dueAt` 省略时为账期结束 + 7 天
- 账单收款：`POST /api/invoices/{invoiceId}/payments` 校验账单为 `OPEN`，已有在途支付单（`CREATED` / `PAYING`）
  时直接返回该单号，不重复下单；账单非 `OPEN` 返回 409，账单不存在返回 404
- 支付成功回调在同一事务内把账单置 `PAID` 并回写支付单号；重复通知幂等，退款不回退账单状态
- 账单逾期：`InvoiceOverdueJob` 扫描 `OPEN` 且 `due_at <= now` 的账单，把对应 `ACTIVE` 订阅置
  `PAST_DUE`，不改账单状态（仍可收款），可重复执行
- 支付方式只接受渠道签发的 token，平台不存卡号、CVV、完整 PAN；查询接口只返回 `provider` /
  `brand` / `last4` / `expMonth` / `expYear` / `status`，永不返回 token
- 绑定即替换：同一订阅只保留一个 `ACTIVE` 支付方式，绑定新方法会在同一事务内吊销旧方法；
  解绑为 `ACTIVE → REVOKED`，重复解绑幂等
- 商户隔离：订阅归属商户（ADR 0037），账单、支付方式与扣款单沿订阅继承。携带**商户密钥**调用
  `/api/subscriptions**`、`/api/invoices**`、`/api/payment-methods**` 时只能访问本商户资源，
  跨商户与资源不存在同样返回 404；平台全局密钥与未配置密钥的开放模式不受限（ADR 0038）。
  同一口径适用于整条开放 API——`/api/payments**` 的建单、查询、退款、关单与 `/api/plans**`
  也一样：商户密钥只看本商户，平台密钥不受限（ADR 0197）。对账与调试接口仍只允许平台密钥
- 自动扣款：`SubscriptionChargeJob` 扫描 `OPEN` 且 `due_at <= now + lead` 的账单，用订阅的 `ACTIVE`
  支付方式免密扣款，幂等键 `PAY-<账单号>-A<n>`；失败按 `charge.retry-delays-days` 阶梯重试，
  耗尽把 `ACTIVE` 订阅转 `PAST_DUE`
- 手动重扣：控制台对一条 `FAILED` 尝试重扣一次，要求账单仍 `OPEN`、订阅未 `CANCELED`、有有效支付方式，
  幂等键 `PAY-<账单号>-M<n>`；不重置阶梯，重扣失败后自动任务的序号自然 +1
- 账单作废：`POST /api/console/billing/invoices/{invoiceId}/void` 带 `{"reason": "..."}`（去首尾空白后 1–200 字），
  账单转 `VOID` 并写入 `voidReason`。账单存在在途支付单（`CREATED` / `PAYING`）返回 409，已支付或已作废
  返回 400 —— 回调回写对非 `OPEN` 账单静默跳过，先作废再扣款会让资金与应收脱钩。作废只作用于账单，
  不动订阅与账本，作废后该账单退出逾期与扣款扫描（ADR 0042）
- 订阅暂停（ADR 0057）：控制台 `POST /api/console/billing/subscriptions/{subscriptionId}/pause|resume` 暂停与恢复。
  只有未登记到期取消的 `ACTIVE` 订阅能暂停（`TRIALING` 与到期取消中返回 400），暂停后状态为 `PAUSED`、
  记 `paused_at`，账期冻结、不再自动出账，**也不发起扣款**（ADR 0058 修订了 ADR 0057 的「已出账单照常收」）。
  恢复只接受 `PAUSED`，当前账期按 `max(0, now - paused_at)` 整体平移，不重开当期、不折算、不补出暂停期间账单；
  `PAST_DUE → ACTIVE` 是扣款成功路径，走不了 `resume`。暂停中手动出账返回 400。开放 API 不提供暂停，
  这是运营动作。计费任务只扫 `ACTIVE`、逾期任务只处理 `ACTIVE`、宽限期任务只扫 `PAST_DUE`，三者不动
- 暂停冻结扣款（ADR 0058）：`findOpenDueBefore` 的 join 排除 `PAUSED` 与 `CANCELED`（不能收窄成
  `ACTIVE`，会掐掉 `PAST_DUE` 换卡后扣款恢复的路径），暂停订阅的未付账单不再占用扣款扫描批位；
  `SubscriptionChargeJob` 在阶梯判断之前再判一次 `PAUSED` 作并发兜底，返回跳过。
  暂停期间不产生失败尝试，因此**不消耗扣款阶梯**；恢复后账单 `due_at` 已过期，下一轮自然重拾，
  幂等键序号接着走（`PAY-<账单号>-A<n>`）；暂停前已耗尽阶梯的账单，恢复后首轮转 `PAST_DUE`——
  暂停不豁免欠费。人工重扣在 `PAUSED` 时返回 409「订阅已暂停，恢复后才能重扣」，不能绕过冻结
- 暂停可见性（ADR 0059）：扣款尝试行新增 `subscriptionStatus`（复用已有的 `JOIN subscription`，零额外查询）。
  控制台在订阅号后显示状态，`PAUSED` 行标「暂停冻结」并把「重扣」换成「暂停中」——后端 409 仍保留，
  前端隐藏只是少一次白跑；订阅详情在 `PAUSED` 时提示「恢复前不会发起扣款」。
  账单投影（`Invoice`，与开放 API 共用）不加订阅状态，需要时看账单详情的来源订阅
- 扣款停滞原因（ADR 0060）：扣款尝试行新增 `stallReason`，由 `ChargeStallReasonResolver` 按固定优先级折叠
  `PAUSED` > `IN_FLIGHT` > `NO_PAYMENT_METHOD` > `EXHAUSTED` > `RETRY_WAIT`，后者要求失败次数已超过
  `yichen.billing.charge.retry-delays-days` 的档位数；`null` 表示账单已收口或从未失败。
  阶梯长度与扣款任务共用 `parseStages`，解析只有一份。扣款尝试列表与订阅/账单详情的尝试链共用同一组
  select 列（`CHARGE_ATTEMPT_COLUMNS`），新增投影字段不会再漏改详情链
- 归因到动作（ADR 0061，纯前端）：扣款尝试的操作列按 `stallReason` 给一个主按钮——`PAUSED` 给
  「恢复订阅」（复用 `POST .../subscriptions/{subscriptionId}/resume`，商户自助，只影响账期）、`NO_PAYMENT_METHOD` 给
  「去绑卡」（跳订阅详情并带 `?rebind=1` 自动打开换卡对话框，token 仍人工输入）、`EXHAUSTED` 保留「重扣」；
  `RETRY_WAIT` / `IN_FLIGHT` 只给灰字提示，不提供绕过任务节奏的入口。开放 API 无变化
- 扣款未知单的手动回查（ADR 0116）：`POST /api/console/billing/charge-attempts/{paymentOrderId}/recover`
  复用 `PaymentApplicationService.recoverUnknownCharge`——按原单号只读查渠道，查到成功才补账本与出账事件，
  **绝不重新发起扣款**，返回 `outcome`（`SUCCEEDED` / `FAILED` / `STILL_UNKNOWN` / `SKIPPED` / `UNRESOLVABLE`）
  与回查后的状态。普通支付单与越权单号统一 404（投影走 `JOIN invoice`，天然不含普通支付），
  对商户开放（不动钱），写审计 `CHARGE_RECOVER`。它与「重扣」权限不同是刻意的：重扣会真实扣钱，仍只给平台管理员
- 停滞概览（ADR 0062）：`GET /api/console/billing/charge-attempts/summary` 只统计待支付且有扣款尝试的账单，
  **一张账单只落一个桶**（同一账单的多条失败单不会把「耗尽」放大数倍），按 `stallReason` 返回各原因的账单数
  与金额合计；五个原因固定全量返回、顺序固定，`null` 归因的账单不计入。原因折叠复用
  `ChargeStallReasonResolver`，SQL 只取五个标量；按登录商户切片，只读不写审计
- 运营总览（ADR 0077 / 0115）：`GET /api/console/overview` 一次返回七个区块——今日支付/退款（笔数、成功、失败、
  成功金额）、对账积压（待处理工单数与最老等待秒数）、账本巡检（扫描条数与差异条数）、Webhook 积压
  （待投递与死信）、扣款停滞（与扣款尝试页同一口径）、三类悬置（`parked`：普通支付超窗口、扣款未知超窗口、
  退款超处理超时，三个数不合并）。「今日」是按 `yichen.reconciliation.zone` 的本地日算的
  半开区间 `[今日 00:00, 明日 00:00)`，支付按 `payment_order.created_at`、退款按 `refund_order.created_at`，
  **金额只累加成功单据**；`oldestOpenSeconds` 无待处理时为 `null`；`ledger.findings` 与扫描条数同为 0 表示
  「最近没有可巡检的单据」而不是「一切正常」。七个区块**全部复用各列表页已有的只读投影**，概览不定义第二套
  统计口径；只读不写审计，商户用户按本商户切片。控制台默认首页改为 `/overview`
- 人工介入的效果回看（ADR 0118）：总览多了 `manualActions`，由审计表统计三类动作——`PAYMENT_RECOVER`、
  `CHARGE_RECOVER`、`REFUND_REPLAY`，每类给三个数：`attempts`（审计条数，同一张单点三次算三条）、
  `orders`（按单号去重的张数）、`stillStuck`（其中当前仍在悬置状态的张数）。窗口取
  `yichen.console.overview.manual-action-window-hours`（默认 24，`<= 0` 时三项全 0）。
  「仍未收敛」按**当前状态**判定（支付与扣款单 `PAYING`、退款单 `PROCESSING`），不叠时间阈值——
  那层阈值是「自动机制该不该接手」的界限，这里问的是「动过之后有没有走出去」，所以会掺入刚点完、
  渠道还没回话的单，这是当下快照的固有代价。商户切片沿**单据归属**而不是 `audit_log.merchant_id`
  （管理员操作时后者是空串），平台代商户动过的手在商户视角里也可见
- 悬置单的人工结案（ADR 0119）：`POST /api/console/payments/{orderNo}/manual-review` 与
  `POST /api/console/refunds/{refundNo}/manual-review` 给单据盖一条结案标记，**不改单据状态**——支付单仍
  `PAYING`、退款单仍 `PROCESSING`。这不是保守而是必须：把支付单置失败会释放账单在途名额、把退款单置失败会释放
  支付单的退款额度，两者都会让「本地结论」与渠道事实脱节（ADR 0035 / 0117）。结案只是运营视角的收口记号，
  撤销零成本。前置条件是单据仍在对应跑道的未完成状态，否则 409；重复结案同样 409（`uk_manual_review_active`
  部分唯一索引兜底）。结论四值 `CHANNEL_CONFIRMED` / `CHANNEL_ABSENT` / `MANUAL_SETTLED` / `OTHER`，备注
  0–512 字；撤销原因必填 1–512 字，撤销只写 `revoked_at` / `revoked_by` / `revoke_reason` 三列。商户可给本商户
  的单结案（不动钱），越权与不存在统一 404。结案标记随支付行、退款行、扣款尝试行一起返回（`manualReview`），
  悬置摘要与总览另给「未结案/已结案」两个数，见下条
- 人工结案台账（ADR 0120）：`GET /api/console/manual-reviews` 按**结案记录**组织而不是按单据，
  一行 = 一条记录 + 单据的当前状态（`orderStatus`、`stillStuck`、`amountMinor`、`merchantId`）。
  `stillStuck` 由服务端按状态算（支付 `PAYING`、退款 `PROCESSING`）——「什么算还没完成」是领域知识，
  不让前端各自解释。过滤 `status` 专指结案还有没有效（`ACTIVE` / `REVOKED`），与单据状态无关；给其他值按不筛
  处理，避免前端拼错整页 400。汇总给四个数（`GET .../summary`）：`active` / `revoked` /
  `activeStuck`（生效但单据仍未收敛）/ `activeSettled`（生效且已走出未完成状态）。后两个数是
  「结案有没有用」：`activeStuck` 高说明渠道确实没结果，该去推对账侧平账；`activeSettled` 高说明结案按得太早。
  单据行缺失时后几个字段为空但行照常返回（历史视图不因清理而报错）；只读不写审计，撤销复用 M77 的端点。
  每行另给 `stopsRetry`：这条结案是否让单据退出了后台自动重放，见下条
- 线下已了结的账本留痕核对（ADR 0122）：M49 账本巡检只扫**成功**单据（支付 `SUCCEEDED` /
  `PARTIALLY_REFUNDED` / `REFUNDED`、退款 `SUCCEEDED`），而 M77 结案的单恰恰都停在 `PAYING` /
  `PROCESSING`——巡检天然看不见。M79 之后这批单退出全部自动重放，于是「人说资金已在系统外处理完、
  账上一个分录都没有」可以完全静默。现在台账多给两样：每行 `hasLedgerEntry`（支付查
  `JE-PAY-<单号>`、退款查 `JE-REFUND-<单号>`，前缀引用记账端常量、与巡检同源），过滤
  `unbooked=true` 只列缺口行，汇总多一格 `settledUnbooked`。**只核对 `MANUAL_SETTLED`**：
  它是四个结论里唯一声称资金动过的，`CHANNEL_ABSENT` 天然无凭证（算进来就是天天报警），
  `CHANNEL_CONFIRMED` / `OTHER` 不是终局、收敛靠回写。接口只回答「有没有」，不生成调整凭证——
  补账是人的决定，自动平账等于把一句备注写进账本。
- 线下已结的补账凭证（ADR 0123）：M80 只让缺口**可见**，撤销结案又语义反了（运营明明处理过），于是
  补账只能直接写库、绕过所有校验。`POST /api/console/manual-reviews/{reviewId}/ledger-entry` 给出口，
  但约束收紧到不能再紧：只接受 `MANUAL_SETTLED`；**金额、科目、方向全部照抄单据、请求体无参数**
  （支付记借 `1101` / 贷 `2201`，退款相反，与自动记账同一套规则，规则集中在 `PaymentPosting`）；
  凭证号 `JE-MANUAL-<单号>`，与 `JE-PAY-` / `JE-REFUND-` 分开前缀，事后能看出是人补的还是渠道回调写的；
  该单在任何前缀下已有凭证则 409（渠道后来回调成功已写 `JE-PAY-`，再补就是重复记账）。
  仅平台管理员——补账动账本，比结案（商户自助）严一档。补账后 `hasLedgerEntry` 转 true、
  `settledUnbooked` 减一，「未入账」标记自然消失。
- 补账凭证的红冲（ADR 0124）：M81 的已知限制是「补错了不能撤」，唯一办法是进库删凭证——绕过校验、
  绕过审计，账面余额还会凭空变化。`POST /api/console/ledger/entries/{entryNo}/reverse` 给标准答案：
  原凭证**不删不改**，追加一张 `JE-REVERSAL-<原凭证号>`，分录条数、科目、金额照抄后
  `借 ↔ 贷` 互换，净额归零。只有 `JE-MANUAL-` 前缀能被红冲——自动凭证记的是**渠道事实**，
  人红冲它等于把「钱到底动了没有」从账上抹掉；自动凭证错了走业务路径（退款、重放、状态机）。
  一张只能冲一次（凭证号由原凭证号确定，第二次写会被主键静默吞掉，所以先查后写直接 409）。
  **红冲之后缺口重新出现、允许重新补账**（ADR 0128 反转了 ADR 0124 第 3 条）：`hasLedgerEntry` 转 false、
  `settledUnbooked` 加一，补账入口放行并写 `JE-MANUAL-<单号>#2`（再冲再补则 `#3`，序号在业务单行锁内推
  max+1）。原先「红冲后仍算已入账」是为了绕开一个死路——凭证号由前缀 + 单号唯一确定、原凭证不删，
  重补会被 `ON CONFLICT DO NOTHING` 静默吞掉；序号化之后这条路不存在，且 `post` 后会回查凭证是否存在，
  撞号直接 409。台账的 `ledgerEntryNo` 指向该单最新一张凭证（可能带 `#n`），`entryReversed` 表示这张
  已被红冲。仅平台管理员，原因必填 1–200 字（超长 400 不截断）。
- 红冲与回调排队（ADR 0133）：红冲在同一事务内先锁业务单行（补账与渠道回调争的是同一行），再锁凭证行，
  然后才判「是否已冲过」并落凭证。少了这一步，回调可能在红冲未提交时读到「人工凭证仍生效」而跳过
  `JE-PAY-`，红冲随后提交，账上归零而钱已到、这次回调也不会再来。凭证行锁专治孤儿凭证（`subject_no`
  指向已不存在的单据，锁不到业务单行）上的并发红冲：没有它，第二次只会被主键静默吞掉还回 200。
  契约与前端无变化，唯一可观察到的差别是并发点两次红冲时第二次回 409。
- 人工入口等锁有上限（ADR 0134）：补账与红冲在加锁前执行语句级 `SET LOCAL lock_timeout`
  （`yichen.console.ledger.lock-timeout-ms`，默认 3000ms，`<=0` 关闭）。超过上限回 409
  「该单据正被另一个操作占用（补账 / 红冲 / 渠道回调），请稍后重试」，**不会自动重试**——
  要不要再点由人决定。回调路径不加这个上限，它的等待语义由渠道超时决定。
- 同一上限覆盖退款卡单重放（ADR 0135）：退款结果回写要先锁退款单行，这一步现在也有上限
  （`yichen.refund.lock-timeout-ms`，默认 3000ms）。补偿任务遇到被占的单**跳过并继续下一张**，
  下一轮自然重试——原来这里是无限等，一张被别人占住的单能让整轮调度挂住、下一轮不开始。
  手动重放遇到被占直接回 409。判据：上限加在「谁在等」这一侧，本地定时器与人工点击都没有上游
  超时兜底，外部渠道回调有（渠道自己会重试），所以只有回调不加。
- 等锁超时有计数（ADR 0136）：上面三处上限都从 `StatementLockTimeout.translate` 过，命中
  `55P03` / `40P01` 时累加计数器 `yichen.lock.timeouts`，标签 `zone`（`api` / `console` / `recovery`，
  按驱动方分——补偿在等和人在等要分开看）与 `target`（`payment` / `refund` / `unknown`，红冲只知道单号、
  按「支付单 → 退款单」试时类型未知不猜）。`/actuator/prometheus` 侧是 `yichen_lock_timeouts_total`。
  告警 `YichenLockTimeouts`：`increase(yichen_lock_timeouts_total[10m]) > 20` 持续 5 分钟。没有这个数，
  「补偿任务每轮都在跳过同一张单」只能靠人事后 grep 日志才不会漏。

- 凭证按业务单号归集（ADR 0128）：`journal_entry` 新增 `subject_no`（V36 回填 + 部分索引），
  支付 / 退款 / 人工及其红冲四类凭证都写。此前「这张凭证属于哪张单」靠 `LIKE` 拼前缀与 `substring`
  反解凭证号，人工凭证一旦出现 `#2` 就全部失效（净额甚至会把 `PO-X#2` 当单号去 join 而静默漏算）。
  巡检的凭证候选集合与商户净额改按主题单号取家族，人工链用 `#` 作边界匹配序号族，
  `PO-1` 不会误命中 `PO-10`。
- 结算凭证也纳入 `subject_no`（ADR 0132）：`SettlementPosting` 出账（`JE-SETTLE-`）与冲红
  （`JE-UNSETTLE-`）写批次号，V37 回填存量空值行。这一列的语义是「凭证归属的单据号」，不再限于
  业务单：按单取家族对结算批次同样可用，孤儿扫描的结算两支改成与人工补账支同构的「列优先、剥号兜底」。
  单据类型仍由凭证号前缀判断，不加 `subject_type`。`settlement_batch.journal_entry_no` 继续是
  「这笔出账写了哪张凭证」的事实来源，两套口径并存。
- 自动记账避让已生效的补账凭证（ADR 0126）：M81 只堵住「先回调、后补账」一个方向（已有凭证则 409），
  反方向——先补账、渠道后回调成功——`applyNotification` / `doCompleteRefund` 的成功分支无条件写
  `JE-PAY-` / `JE-REFUND-`，同一笔钱在 `1101 / 2201` 上各记两次（账上 200、商户待结算翻倍）。
  现在两条成功分支记账前先问一次「账上这块钱还在不在」：`JE-MANUAL-<单号>` 存在**且未被红冲**
  才跳过自动记账，并计 `yichen_ledger_posting_skipped_total{reason="manual_entry"}`。
  被跳过的只有记账一行——状态推进、Outbox、账单回写、订阅恢复照常，渠道回调送达的是资金事实，
  与「这张凭证写过没有」是两件事。已红冲的单**不避让**：人工那张已被冲成 0，自动凭证正好把账补回来，
  判的是净额而不是凭证存在，与巡检（ADR 0125）同一口径。
- 终局结案退出自动重放（ADR 0121）：结案原先只是记号，四条自动重放/回查的候选 SQL 只认单据状态，
  于是人标完 `CHANNEL_ABSENT` / `MANUAL_SETTLED` 后 Job 仍会把同一张单拾起来——白折腾渠道，更糟的是
  `MANUAL_SETTLED` 会被用原单号再发一次扣款/退款（幂等键有 24 小时窗口，窗口外就是一次真实请求）。
  现在四条候选（退款卡单 `findStaleProcessing`、扣款未知窗口内 `findUnknownCharges` 与窗口外
  `findParkedUnknownCharges`、普通支付悬置 `findRecoverablePayments`）各加一个
  `NOT EXISTS (... revoked_at IS NULL AND conclusion IN ('CHANNEL_ABSENT','MANUAL_SETTLED'))`。
  **按结论分级，不落列**：`CHANNEL_CONFIRMED` 与 `OTHER` 保留重放（幂等，能让本地收敛）；
  **撤销即恢复**（`revoked_at` 非空，条件不成立，该单自然回到候选集），不需要补偿任务。
  积压计数（`countUnknownChargesBefore` / `countByStatus`）刻意不加这个过滤——它们度量「还有多少单在等」，
  结案一变就掉会让看板误以为悬置真的少了。前端台账结论列给「已停自动重放 / 参与自动重放」徽标，
  结案对话框逐个结论写明后果
- 客观量与动作量分开（ADR 0119）：三个悬置 Gauge 都保留了原来的客观量（`yichen_payments_recover_parked`、
  `yichen_billing_charge_unknown_parked`、`yichen_refund_processing_oldest_seconds`），另增
  `yichen_payments_recover_unreviewed`、`yichen_billing_charge_unknown_unreviewed`、
  `yichen_refund_processing_unreviewed` / `.unreviewed.oldest.seconds`——**告警切到 unreviewed 系列**，
  客观量留给面板与趋势。悬置摘要 `GET /api/console/payments/stalled/summary` 的 `parked` 仍是客观量，
  新增 `unreviewed`；总览 `parked` 每类给出 `reviewed*`，界面用它做减法显示「还要人管几张」
- 账本一致性巡检（ADR 0063、ADR 0125）：`GET /api/console/billing/ledger-integrity` 取最近 `limit` 条
  （默认 200、上限 1000，支付链与退款链各算）成功的支付单与退款单，按凭证号规则取值并左连
  `journal_entry` / `journal_line`，比对**净借方**与单据金额。凭证候选是一个集合而不是单个凭证号：
  `JE-PAY-<单号>` / `JE-REFUND-<单号>`（自动记账）、`JE-MANUAL-<单号>`（人工补账，ADR 0123）以及它们的
  `JE-REVERSAL-` 红冲凭证（ADR 0124）；净借方 = 本位凭证借方合计 − 红冲凭证借方合计。报四类单据侧差异：
  `MISSING_ENTRY`（一条凭证都没有）、`UNBALANCED_ENTRY`（借贷总额不等）、`REVERSED_ENTRY`（有红冲且净额为 0，
  账上这笔钱已被冲回）、`AMOUNT_MISMATCH`（净借方 ≠ 单据金额），判定顺序固定为缺失 → 不平 → 已红冲 → 金额不符：
  红冲后借贷仍相等、净额为 0，若不先判红冲就会落成「记错数」，把处置从「重新补账」误导成「改数」。
  支付链覆盖 `SUCCEEDED`、`PARTIALLY_REFUNDED`、`REFUNDED` 三个状态（退过款的单最容易被人工动过）。
  `checkedPayments` / `checkedRefunds` 是扫描条数而非差异数；七类分桶固定全量返回（`REVERSED_ENTRY` 与
  `DUPLICATE_ENTRY` 依次追加在末尾，不改动前五项顺序）。除「重复入账」可一键红冲外不提供写操作，
  且刻意只给平台管理员
- 孤儿凭证扫描覆盖人工补账与红冲（ADR 0129）：`ORPHAN_ENTRY` 是反向扫描——从 `journal_entry` 出发，
  `LEFT JOIN` 业务表，单据不存在即「钱记了、单没了」。共六支：支付、退款、结算出账、结算冲红，
  以及人工补账（`JE-MANUAL-`）与业务红冲（`JE-REVERSAL-`）。人工补账支的单号取 `subject_no`
  而不是用 `substring` 剥凭证号——重新补账的 `#n` 后缀会剥出 `PO-1#2` 这种假单号，join 必然落空；
  并按 `subject_no` 归集，同一单的多张补账凭证只报一行、借方合计求和。红冲支只判「原凭证在不在」，
  不继承原凭证的孤儿判定（原凭证若是孤儿，前几支已报过，再报一次是同一件事两行）。
- 重复入账识别（ADR 0130）：同一单上自动凭证（`JE-PAY-` / `JE-REFUND-`）与人工补账凭证（`JE-MANUAL-`）
  **各记了一次全额**时报 `DUPLICATE_ENTRY`（净借方是应记金额的 2 倍）。判据严格到「两条链各自恰好等于
  单据金额」：任一侧不等额说明是补多/补少，仍归 `AMOUNT_MISMATCH`。判定顺序插在「已红冲」之后、
  「金额不符」之前——净额是 2 倍，先比金额就永远落不到重复上，处置动作也会从「红冲多余的」误导向「改数」。
  多出来的固定是人工那张：自动凭证记的是渠道回调的事实，人工补账是在「这笔钱没有自动记账」的错误前提下
  补的。finding 的 `redundantEntryNo` 只在重复入账时非空，界面上据此给一键红冲（复用
  `POST /api/console/ledger/entries/{entryNo}/reverse`，原因必填）；红冲后净额归位，下次巡检不再报
- 孤儿凭证扫描里的 `orderType` 因此多了 `MANUAL` 与 `REVERSAL` 两个值，差异类型仍是 `ORPHAN_ENTRY`；
  孤儿行 `expectedAmountMinor` 为 0（单据不存在）、`actualAmountMinor` 是借方合计，`merchantId` 为 `null`，
  界面上只给文本不给跳转链接。`checkedEntries` 是孤儿扫描看过的凭证条数，含新增两支
- 商户待结算净额同样认人工凭证与红冲（ADR 0125）：`2201` 分录按「支付 / 退款 / 出账 / 冲红 / 人工补账 /
  人工红冲」六类归档后取有符号金额求和，人工凭证的归属靠 join 业务表命中判断（不看单号前缀），
  红冲靠借贷方向自然相抵。漏掉人工凭证会让商户净额比账本少一笔
- 退款单详情（ADR 0065）：`GET /api/console/refunds/{refundNo}` 返回退款本体、来源支付单摘要（金额、累计退款、
  可退余额、状态、渠道与渠道交易号）与凭证摘要（凭证号 `JE-REFUND-<退款单号>`、发生时间、借贷合计）。
  退款单没有 `merchant_id`，商户归属沿 `payment_order_id` 继承，越权与不存在统一 404；
  `ledger` 为 `null` 只表示「未入账」——只有退款成功才记账，处理中与失败本来就没有凭证，
  该不该有凭证由账本一致性巡检统一判定，详情不做判定。凭证号前缀与记账端共用
  `PaymentPosting` 的常量，巡检 SQL 改用参数绑定同一个前缀
- 退款卡单的手动重放（ADR 0117）：`POST /api/console/refunds/{refundNo}/replay`。退款走两阶段，阶段一落
  `PROCESSING` 就提交，卡在这一状态只能等 `RefundRecoveryJob` 每分钟重放；这个端点让运营现在就能催一次。
  与补偿任务共用执行路径（按原退款单号构造 `RefundRequest` → 渠道 → `completeRefund`），**按退款单号幂等，
  不会退两次钱**，所以对商户开放，越权与不存在统一 404（先按 `findRefundDetail` 查单）。`outcome` 四态：
  `SUCCEEDED` / `FAILED`（渠道明确拒绝，退款单已终态、支付单退款额度已释放） / `STILL_PROCESSING`
  （渠道抛可重试异常，单保持处理中，等下一轮） / `SKIPPED`（单已不是处理中，什么都没做）。
  `STILL_PROCESSING` 与 `FAILED` 必须分开：前者是渠道还没给话，后者不能再换个方式退。
  重复点击靠 `doCompleteRefund` 的终态守卫收敛，不会多记账、不多出凭证；写审计 `REFUND_REPLAY`，
  指标 `yichen.refund.manual_replay{outcome}`（`STILL_PROCESSING` 长期占多数说明渠道本身不稳）
- 支付详情带退款记录（ADR 0066）：`GET /api/console/payments/{orderNo}` 在原有支付本体字段之外追加
  `refunds`，是**向后兼容的扩展**（契约里 `ConsolePaymentDetail` = `ConsolePayment` + `refunds`）。
  只返回本支付单的退款，按创建时间倒序，最多 200 条；无退款时是空数组而不是 `null`。
  退款行与退款列表共用同一份 SQL 投影，加字段不会只改一处。空态分两种：累计退款为 0 是「还没退过款」，
  累计退款大于 0 却没有行只可能是被上限截断，页面提示去退款列表——把截断读成没退过会把资金状态看反
- 退款列表按支付单收窄（ADR 0067）：`GET /api/console/refunds?paymentId=PO-…`，`paymentId` 与 `status`
  是可组合的等值条件；其他商户的支付单命中返回空列表而不是 404（列表语义下「没有」与「不是你的」
  同一件事，结果不泄露存在性）。控制台据此把支付详情的「在退款列表中查看」做成稳定回程：
  列表页以标签形式锁定「仅看支付单」，关闭标签时清参数并 `replace` 掉 URL 上的 `paymentId`
- 按日趋势（ADR 0068）：`GET /api/console/stats/daily?from=&to=` 按业务日返回五个标量——支付成功
  （`SUCCEEDED` / `PARTIALLY_REFUNDED` / `REFUNDED` 三个状态都算实收）的笔数与金额、支付失败笔数、
  退款成功的笔数与金额。日界用 `(created_at AT TIME ZONE :zone)::date`，`zone` 复用
  `yichen.reconciliation.zone`（默认 `Asia/Shanghai`）——**刻意与日终对账同一口径**，否则同一笔支付在
  对账页和统计页会落到不同日期。支付与退款各自按日聚合后在**一条 SQL** 里 `FULL OUTER JOIN`，
  不用两条查询在 Java 里 merge（避免两次快照与漏填标量）。服务端按 `from..to` 逐日补 0、区间连续：
  空日是有信息量的，连续两天零支付和完全没有这两天不是一回事。默认近 7 天（`to` 为服务端时区今天），
  上限 92 天，`from` 晚于 `to` 或超上限返回 400。只给原始计数、不预先算比率（成功率的分母口径留在展示层），
  多币种按最小单位直接相加不折算。商户切片沿用 `tenantScope`：商户用户强制本商户、传别人的 `merchantId`
  无效，管理员默认全平台可收窄
- 差异工单独立列表（ADR 0072）：`GET /api/console/reconciliation/tickets` 跨批次列工单，`OPEN` 优先排序再按
  创建时间倒序——列表的用途是「还没结的差异」，不是按时间浏览；`status` 与 `diffType` 是等值过滤，
  `total` 跟着过滤走，未知取值返回 0 条而不是报错或回退全量。行内一次 join 带出业务日、渠道、单号与
  两侧金额/状态，本地侧为空表示渠道独有（不能当 0）。商户视角按 `recon_item.merchant_id` 切片，
  渠道独有且匹配不上本地单的无主流水只对平台可见。**这条推翻了 ADR 0071 的「不做工单独立页」**：
  趋势把差异条数摆到首屏后，运营的下一步就是「这条谁在处理」，而按批次组织等于用「哪天跑的」
  去找「哪条没结」。控制台页面是 `/reconciliation/tickets`，逐条处理仍在批次详情里
- 差异工单批量处理（ADR 0073）：`POST /api/console/reconciliation/tickets/resolve`，body 是
  `{ticketIds, remark}`，ids 去重后 1..200，`remark` trim 后 1..200 字——**批量必留依据**（单条端点
  仍允许空备注，既有行为不动）。逐条独立、**不加事务**：部分成功比整批回滚有用，运营不会因为一条撞
  并发就重来一遍。返回三段 id 列表 `{resolved, skipped, missing}`：`skipped` 是本来就已处理的
  （幂等不是失败），`missing` 不存在（同 ADR 0038 不区分越权与不存在）；返回 id 而不是计数，前端要按
  结果勾掉成功的。审计按工单逐条写 `RECON_TICKET_RESOLVE`（target 是工单号，detail 前缀 `batch:`）——
  汇总一条会让 N 张工单只有一条可查。**权限必须显式并列声明**：`tickets/*/resolve` 是精确路径，
  不覆盖 `tickets/resolve`，漏了就落到 `authenticated()`，商户能关掉任意工单（本阶段一并修掉）。
  控制台只在工单页做「勾选当前页 + 批量处理」，已处理行不可勾选
- 工单账龄与积压（ADR 0074）：`GET /api/console/reconciliation/tickets/aging` 给待处理工单的四档账龄
  （`LT_1D` / `D1_3` / `D3_7` / `GT_7`）、每档条数与金额合计，外加待处理总数与最老等待秒数。
  **四档固定全量返回、0 也在**（同 ADR 0062）：缺一块分不清「没有」和「没查」；`oldestOpenSeconds`
  无待处理时为 `null` 而不是 0——`0` 会被读成「刚有一张」。账龄基准取注入的 `Clock` 而不是 SQL 的
  `now()`：测试要能构造「压了 10 天」的数据并精确断言每一档。金额口径 `COALESCE(local, channel, 0)`：
  本地侧优先（我们的账），本地没有这一笔（渠道独有）才用渠道侧；**两侧不相加**，金额不一致本质是同一笔
  钱的两条记录，相加会算两遍。只统计 `OPEN`（已处理工单的账龄没有运营含义），商户切片沿用
  `recon_item.merchant_id`，无主工单只对平台可见。控制台工单页顶部一行五块（待处理 + 四档），
  账龄不受列表筛选影响——它是全部待处理的快照，按状态筛出来的是子集
- 工单回指本地单据（ADR 0076）：详情多一个 `localOrder`（`kind` / `orderNo` / `status` / `createdAt`），
  把「发现差异 → 看本地单 → 定位根因」连起来。`recon_item.biz_no` 就是本地单的渠道号字段
  （`payment_order.channel_trade_no` / `refund_order.channel_refund_no`），所以反查是精确的；但这两个列
  有索引**无唯一约束**，反查必须同时带 `provider`（取批次）与商户切片，命中多条取最新一条——只按单号查
  会给出别的商户/别的渠道的单。`localOrder` 为 `null` 表示本地没有这张单（`CHANNEL_ONLY` 天生如此），
  不是错误，详情页显示「无本地单（渠道独有）」而不给一个点了 404 的链接。退款单没有 `provider` /
  `merchant_id`，都从所属支付单 join，不冗余。只回最小字段，不复刻单据详情
- 工单详情与处置时间线（ADR 0075）：`GET /api/console/reconciliation/tickets/{ticketId}` 一次返回
  `ticket`（与列表同一投影）、`batch`（**原始批次行**，不按商户重算）与 `timeline`。时间线直接读
  `audit_log`（`target_type='RECON_TICKET'`、`target_id=<工单号>`），**不新建工单流水表**——审计已经是状态
  变更的唯一留痕点，再写一张两处不一致时没人知道信哪条；按时间**正序**（审计页是倒序），没有处理记录给
  `[]`。审计页没有 target 过滤维度，这个端点替它承担「按工单追溯」。商户用户越权与不存在**统一 404**
  （403 等于承认工单号存在），无主工单只对平台可见。只读不写审计；**详情页不放处理按钮**——处理仍在
  批次详情（单条）与工单列表（批量），放第四个入口等于给「不清楚上下文就点掉」开门。
  前端工单列表加「工单号」列点进 `/reconciliation/tickets/:ticketId`
- 重跑前后的差异对比（ADR 0079）：控制台 `POST /api/console/reconciliation/batches/{batchId}/rerun` 的响应
  从「新批次摘要」变成 `{batch, comparison}`。`comparison` 给出 `closed`（旧有差异、重跑后对平或该项已不在
  本次范围）/ `opened`（重跑后才出现的差异）/ `changed`（仍是差异但类型变了）/ `unchangedCount`，两条恒等式
  必须成立：`closed + changed + unchangedCount = previousDiffCount`、`opened + changed + unchangedCount =
  diffCount`。`closed` 里 `toDiffType` 为 `null` 表示旧差异项在新批次里根本不存在（本地单被删等），不能读成
  「已修好」。明细每组最多 200 条、超出时 `truncated=true` 但计数仍是真实值。**开放 API 的
  `POST /api/reconciliation/batches/{batchId}/rerun` 仍返回 `BatchSummary`**，SDK 不受影响；控制台的对比结果
  与四组计数同时写进审计 `RECON_BATCH_RERUN` 的 detail
- 重跑历史（ADR 0080）：`recon_rerun_log` 只增不改，每次重跑在同一事务里写一条，记
  `previousBatchId` / `newBatchId` / 四组计数 / `truncated` / `operator` / `createdAt`。**两个批次号故意不加
  外键**：旧批次在本次重跑里被删、新批次下次重跑也会被删，加了外键要么删除失败、要么日志被级联清掉；它们
  可能指向已不存在的批次，这是设计前提。**只存计数不存明细**——要看具体哪几张，去当时的批次明细与工单。
  查询按业务日而不是按批次：`GET /api/console/reconciliation/rerun-logs?bizDate=YYYY-MM-DD`（`limit` 默认 20、
  上限 200）倒序返回，运营复盘看的是「这天重跑了几次、每次收敛多少」。操作人由调用方传入：控制台取登录
  用户名，开放 API 触发的重跑统一记 `api`（`rerunBatch(String)` 变成 default 方法委托）。端点归平台管理员，
  批次详情页底部「重跑记录」小节只对管理员显示，读失败静默退化为空表
- 工单处置留痕（ADR 0081）：`recon_diff_ticket` 加 `resolved_by` / `resolved_at`，与 `updated_at` **解耦**——
  `updated_at` 是「这行最后被改」（补写备注也会推后它，ADR 0039 在订阅上踩过一次），拿它当处置时间会把
  「补了一句话」读成「刚处理完」。写入只发生在 `resolveTicket` 的 `OPEN → RESOLVED` 那一次
  （SQL 带 `WHERE status = 'OPEN'`，重复处理不改写留痕），操作人由调用方传入：控制台取登录用户名、开放 API
  记 `api`，取不到存 `NULL` 而不是字符串 `unknown`（`NULL` 能表达「不知道」，`unknown` 会变成一个假用户）。
  迁移从 `audit_log`（`target_type='RECON_TICKET' AND action='RECON_TICKET_RESOLVE'`，取最早一条）回填历史
  处理人，`resolved_at` 用 `updated_at` 近似——审计可能已被保留期任务清掉（ADR 0026），回填不到就保持 `NULL`，
  前端显示「历史工单」。列表新增 `resolvedBy` **精确等值**筛选（不做 LIKE：`zhang` 不该命中 `zhangwei`），
  不提供处理人下拉候选接口（候选要从审计里猜，不如让运营直接填）；状态机、时间线、单条备注语义都不动
- 批次按渠道筛选（ADR 0082）：`GET /api/console/reconciliation/batches` 新增 `provider` **等值**筛选，
  与 `bizDate` 相乘——批次的唯一键就是 `(biz_date, provider)`，两个条件一起才钉死单批，否则同一天各渠道的
  批次在列表里混排。**未知渠道返回 0 条而不是 400**：渠道是数据不是枚举（适配器可插拔），维护白名单会让
  刚接入的渠道「筛不出还报错」。条件写法沿用 `(CAST(:provider AS text) IS NULL OR provider = :provider)`，
  不在 text block 后面拼 `WHERE`（ADR 0071 的坑）；商户视角 `COUNT` 与明细两条 SQL 同步加条件，否则分页会错位。
  不新增索引：`uk_recon_batch (biz_date, provider)` 的前缀在带 `bizDate` 时已可用，`provider` 基数极低。
  前端筛选条常驻一个渠道输入框（不做候选下拉端点，同 ADR 0081），`provider` 与 `bizDate` 一起写进地址栏，
  换渠道重置到第 1 页
- 对账趋势下钻（ADR 0071）：`GET /api/console/reconciliation/batches` 新增可选 `bizDate`，**精确到单个
  业务日而不是区间**——对账的钻取单位就是「这一天这批」，区间语义只留在趋势端点。条件写成
  `(CAST(:bizDate AS date) IS NULL OR biz_date = CAST(:bizDate AS date))` 而不是拼 `WHERE`：text block
  拼接少一个空格就会变成 `FROM recon_batchWHERE`，而这类错误只在**空条件**时才暴露（与 AGENTS 里
  `:merchantIdGROUP` 同类）。前端对账页顶部加趋势区（四类差异堆叠柱 + 批次数 + 未处理工单红点），
  点有批次的那天锁定该业务日、列表上出现可关闭的日期标签；`batches === 0` 的柱不可点，点进去空列表
  比点不动更容易被当成页面坏了
- 对账差异按日趋势（ADR 0070）：`GET /api/console/reconciliation/daily` 每天给出批次数、五种差异
  各自的条数与当前仍 `OPEN` 的工单数。**按 `recon_batch.biz_date` 归日而不是创建时间**——批次能被重跑，
  重跑会换创建时间但换不了业务日，按创建时间归日会让「重跑一次」把历史某天的差异搬到今天。
  以批次为主表左连明细，**零差异的批次也出现**：那天跑了对账一条不差，与那天没跑对账是两件事，
  缺了前者会让运营以为调度挂了。明细与工单分别按日聚合再左连接，三表一次连会按工单数放大明细计数。
  `openTickets` 是**当前快照**，历史日后来处理掉的工单不再计入，处置过程看审计日志。
  商户视角的 `batches` 只数「包含本商户明细的批次」，且用内连接——左连接会让没本商户明细的批次
  也冒出一行 0，等于告诉商户「平台那天还跑了别的」。区间语义与支付趋势一致（空日补 0、默认 7 天、
  上限 92 天、`from > to` 400）
- 列表日期区间与趋势下钻（ADR 0069）：`GET /api/console/payments` 与 `/refunds` 新增可选的 `from` / `to`
  （`YYYY-MM-DD`，**都含端点**），与 `status`、`merchantOrderNo`、`paymentId` 是可组合条件而不是互斥模式。
  条件写成 `created_at >= :fromTs AND created_at < :toTs`，边界由 `yichen.reconciliation.zone` 换算，
  **与按日趋势同一口径**——图上数出「那天 3 笔实收」，点进来必须正好 3 条；两端都给且 `from > to` 返回 400，
  校验收敛到 `ConsoleSupport.requireOrderedDays`，趋势端点也改用它。允许只给一端（只限下限或只限上限）；
  列表**不设跨度上限**（分页已限返回量，限制跨度反而挡住按月翻查）。退款按退款自身的创建日归日，
  不跟着支付日。控制台把区间读成锁定标签（单日只显示一天），关闭时只清日期这一项并保留 `paymentId` 等
  其它锁定；趋势柱本身是入口：点实收柱进当天支付列表、点退款柱进当天退款列表，没有数据的那天不可点
- 控制台写操作：`POST /api/console/billing/subscriptions/{subscriptionId}/cancel|activate|invoices` 分别取消订阅、
  结束试用与按当前账期手动出账，三者都只要求登录、商户用户只能操作本商户订阅（越权与不存在统一 404），
  且都不扣款。取消语义完全交给聚合：`ACTIVE` 只登记到期取消（订阅仍 `ACTIVE`、`cancelAtPeriodEnd=true`），
  `TRIALING` 与 `PAST_DUE` 立即转 `CANCELED`；对非试用订阅调 `activate` 是非法迁移，返回 400。
  同一账期重复出账返回既有账单，不产生第二张，两个请求各记一条审计（ADR 0041）
- 控制台列表：`GET /api/console/billing/subscriptions` 与 `GET /api/console/billing/invoices` 只读返回
  订阅与账单分页，商户用户只能看到本商户数据，平台管理员默认全平台、可传 `merchantId` 收窄
  （ADR 0040）。账单的商户与客户沿 `subscription_id` 继承，`invoice` 表不冗余这两列
- 控制台详情：`GET /api/console/billing/subscriptions/{subscriptionId}` 一次返回订阅本体、当前支付方式（脱敏，
  不含 token）、账单统计（总数 / 待支付 / 已支付 / 已作废 / 失败扣款数）与最近 5 张账单、最近 5 次扣款尝试；
  `GET /api/console/billing/invoices/{invoiceId}` 返回账单本体（含 `issuedAt` / `paidAt` / `voidReason` /
  `paymentOrderId`）、来源订阅摘要与该账单**全部**扣款尝试（按时间正序、带尝试序号）。两个接口都按登录
  商户切片，越权与不存在统一 404，只读不写审计；需要全量片段时用列表接口带 `subscriptionId` /
  `invoiceId` 过滤（ADR 0045）
- 控制台套餐：`GET /api/console/plans` 分页只读投影（商户用户只能看本商户，管理员可传 `merchantId` 收窄），
  `POST /api/console/plans` 创建时归属取登录商户、管理员可在 body 指定、不指定落默认商户
  （指定了商户就必须存在：未知商户返回 404 且 `{"message":"商户不存在: MRC-xxx"}`，不再落到外键违约的 500；
  `merchantId` 前后空格会被归一化，判存在与写库用同一个值，ADR 0193），
  `POST /api/console/plans/{planId}/archive` 归档后该套餐不能再建新订阅（返回 409），已归档再归档
  是非法迁移（400）；创建与归档分别写审计 `PLAN_CREATE` / `PLAN_ARCHIVE`；
  `GET /api/console/plans/{planId}/prices` 查价目历史（版本倒序），`POST /api/console/plans/{planId}/prices`
  改价：同事务退役在售价、插入新版本、同步套餐投影并写审计 `PLAN_REPRICE`，已归档 / 币种变更 / 与现价
  相同均 409，越权与不存在统一 404；控制台不做套餐本体编辑（改名、改账期），改价只影响之后新建的订阅
  （ADR 0044 / 0046）
- 控制台换卡（ADR 0048）：`POST /api/console/billing/subscriptions/{subscriptionId}/payment-method`，
  body `{provider, token, brand?, last4, expMonth, expYear}`，与开放 API 的绑定请求一致。绑定新方法时
  同一事务内吊销旧的 `ACTIVE`（绑定即替换），`provider` 必须是已注册渠道（404 之外唯一的前置校验，
  不合法返回 400）；响应为脱敏 `SubscriptionPaymentMethod`，**永不返回 token**；写审计
  `PAYMENT_METHOD_BIND`（detail 只记渠道与 `brand **** last4`）。控制台不提供解绑，解绑仍走开放 API
  `DELETE /api/payment-methods/{paymentMethodId}`；商户用户只能给本商户订阅换卡，越权与不存在统一 404
- 控制台换套餐（ADR 0051）：`POST /api/console/billing/subscriptions/{subscriptionId}/plan`，body
  `{planId}`。与开放 API 同一用例：`TRIALING` 立即替换 `planCode` / 金额 / 价目并清空待生效登记，
  试用到期按新金额出账；`ACTIVE` 只登记待生效（`pendingPlanCode` / `pendingAmountMinor` /
  `pendingEffectiveAt`），到当前账期结束后由计费任务切换并按新金额出账，**不折算、不退款、不重开账单**；
  `PAST_DUE` / `CANCELED`、归档套餐、缺在售价目、币种不一致、与当前套餐等价均 409。目标金额取套餐
  在售价目快照；目标套餐必须与订阅同商户，商户用户越权与不存在统一 404；写审计
- 撤销待生效（ADR 0053）：`DELETE /api/subscriptions/{subscriptionId}/plan-change` 与控制台
  `DELETE /api/console/billing/subscriptions/{subscriptionId}/plan-change` 清空
  `pendingPlanCode` / `pendingAmountMinor` / `pendingEffectiveAt`，套餐、金额、账期都不变，不产生账单与退款；
  没有待生效登记（或状态不允许）返回 409，让前端把它当「状态已变化」处理；控制台写审计
  `SUBSCRIPTION_PLAN_CHANGE_CANCEL`
- 换套餐报价（ADR 0052）：`GET /api/subscriptions/{subscriptionId}/plan-quote?planId=...` 与控制台
  `GET /api/console/billing/subscriptions/{subscriptionId}/plan-quote?planId=...` 共用同一段按秒折算，
  返回 `effective`（`NOW` / `NOW_REFUND` / `NEXT_PERIOD`）、`currentAmountMinor`、`newAmountMinor`、
  `prorationAmountMinor`、`refundAmountMinor`、`currency`、`effectiveAt`；新价更高返回 `NOW` 与补差，
  降级且当期账单已支付返回 `NOW_REFUND` 与应退金额，降级但账单未支付与等价返回 `NEXT_PERIOD` 且两个金额都为 0。升级执行时按同一金额生成独立补差账单（`kind=PRORATION`，账期
  `[变更时刻, 当前账期结束)`，`dueAt` 为变更时刻交给自动扣款），补差为 0 时不落账单但套餐照常切换；
  `GET /api/subscriptions/{subscriptionId}/invoices` 与控制台账单列表、详情均带 `kind` 区分正常账期账单与补差账单
  `SUBSCRIPTION_PLAN_CHANGE`
- 账单按类型过滤（ADR 0055）：开放 API `GET /api/subscriptions/{subscriptionId}/invoices?kind=PERIOD|PRORATION`
  与控制台 `GET /api/console/billing/invoices?kind=` 都支持可选 `kind`，不传即不过滤；过滤在查询层
  （端口 `InvoiceRepository.findBySubscriptionId(subscriptionId, kind, limit)`，JDBC 下推到 SQL），
  不是前端过滤，`limit` 在过滤之后生效；非法枚举值由框架转 400。控制台账单页新增「类型」列与筛选。
- 账单金额概览（ADR 0056）：`GET /api/console/billing/invoices/summary` 一次返回
  `{totalCount, totalAmountMinor, byStatus[], byKind[]}`，每条命中账单按 `status` 与 `invoice_kind`
  各归一个桶（桶内为数量与金额合计）。服务端一条 `GROUP BY` 聚合，不是把当页金额相加；金额为最小货币
  单位的原始求和，作废账单计入总计并单独成桶，不做净额抵扣与币种换算；筛选只收 `subscriptionId` /
  `merchantId` / `kind`（`status` 是分桶维度，不作为参数），商户用户强制本商户。控制台账单页顶部按
  全部/待支付/已支付/补差四块展示，随筛选刷新。
- 降级退款（ADR 0054）：`ACTIVE` 降级时先按当前账期取 `kind=PERIOD` 且 `periodStart` 等于
  `currentPeriodStart` 的账单。账单 `PAID` 且带支付单才立即降级并退差价：退款金额为
  `剩余(旧价) - 剩余(新价)`（按秒折算，小于 1 分不建退款单），走既有两阶段退款，幂等键
  `PLAN-<账单号>-<目标价目ID>`，账本冲回并发送 `refund.succeeded` / `refund.failed`；账单不重开、
  金额与状态都不变。可退余额不足（该账单曾被部分退款）返回 409 且订阅不动；未支付（`OPEN` / `DRAFT` /
  不存在）沿用 ADR 0051 登记到下一账期。退款在订阅降级提交后发起，渠道确定性失败时退款单落 `FAILED`、
  订阅保持已降级，由退款单列表与指标暴露给运营。
- 存量订阅迁移（ADR 0047）：`POST /api/console/plans/{planId}/price-migrations`，body
  `{fromPriceId, toPriceId, limit?}`。只改订阅的金额快照与 `plan_price_id`，不动账期、不动已出账单、
  不按天折算，也不刷新 `updated_at`（逾期宽限期起点）；只迁 `TRIALING` / `ACTIVE`，来源为空但金额等于
  来源价目的老订阅一并迁移，金额被人工改过的不动；返回 `{migrated, skipped, remaining}`，`remaining`
  为 0 表示迁完，重复调用幂等；来源仍在售 / 目标不是在售价 / 同价 / 已归档套餐均 409。
  `GET /api/console/plans/{planId}/price-migrations?limit=20` 返回该套餐的迁移批次历史（倒序，带来源与
  目标版本号、迁移数与跳过数），只读不写审计，越权与不存在统一 404
- 逾期收口：`PastDueClosureJob` 把进入 `PAST_DUE` 超过 `yichen.billing.past-due.grace-days`（默认 7 天）
  的订阅转 `CANCELED`，账单**不作废**、仍为 `OPEN` 可人工收款；`grace-days <= 0` 只统计不取消。
  「进入逾期时间」取 `subscription.updated_at`（`PAST_DUE` 期间不写该行，扣款任务只返回 SKIPPED）。
  取消后该订阅的账单不再进入 `findOpenDueBefore` 扫描（`s.status <> 'CANCELED'`），避免僵尸账单占满
  `batch-size`；指标 `yichen.billing.past_due.scanned|canceled|skipped|failures`，Gauge
  `yichen.billing.past_due.due` 始终暴露待收口数量。cron `yichen.billing.past-due.cron` 默认 `04:30`

## 约定

- 金额一律为最小货币单位（分）的整数，字段名以 `Minor` 结尾
- 所有写操作必须携带幂等键，由数据库唯一索引兜底
- 状态只能按白名单迁移，非法迁移返回 `400`
- 错误响应统一为 `{"message": "..."}`

## 对账流水

对账以 `channel_statement` 中的渠道流水为准。真实账单或人工核对结果通过
`POST /api/reconciliation/statements?provider=fake` 导入，按 `(provider, kind, bizNo)` 幂等，
重复导入不会产生重复记录；缺省渠道取 `yichen.reconciliation.provider`。

补录或修正流水后，用 `POST /api/reconciliation/batches/{batchId}/rerun` 删除旧批次并对同一业务日复算，
差异工单随之闭合。该端点响应仍是批次摘要；控制台同名端点额外返回「重跑前后差异对比」（ADR 0079），
闭合、新开、类型变化与未变四组计数必须能对上重跑前后的两个差异总数。日终自动对账默认关闭，设置 `YICHEN_RECON_SCHEDULER_ENABLED=true` 后按
`YICHEN_RECON_CRON`（默认上海时区 01:30）对前一业务日执行。


## 错误码

错误响应统一为 `{"message": "..."}`；下表的示例文案取自代码里的真实字符串，客户端可以直接按前缀匹配。
对照关系由 `scripts/check_error_codes.py` 守着：表里每个码后端必须有出口、后端每个出口码表里必须有行、
每个示例文案必须真的会出现在响应里。

| HTTP | 含义 | 示例 |
|---|---|---|
| `400` | 参数非法、状态迁移不允许、超额退款、请求体不是合法 JSON、文本超过列宽、单批上限超出区间 | `{"message":"退款金额超过可退余额: 0"}` / `{"message":"请求体格式错误"}` / `{"message":"字段超出列宽: merchant.name 最多 128 字，实收 200 字"}` |
| `401` | 业务接口 API Key 缺失或已过期；Actuator 运维密钥错误；控制台未登录或会话过期；控制台登录密码错误 | `{"message":"API Key 缺失或无效"}` / `{"message":"用户名或密码错误"}` |
| `403` | 商户已停用、该 Key 无权访问此接口、控制台账号无权访问该页面 | `{"message":"商户已停用，API Key 暂不可用"}` / `{"message":"该 API Key 无权访问此接口"}` |
| `404` | 支付单、退款单、对账批次、工单、订阅、账单、套餐等对象不存在；越权访问同样返回 404，不区分「无权」与「不存在」；控制台按商户写的入口（建用户、签发密钥、停用/配额、Webhook、结算与月度出单、建套餐）统一以「商户不存在」返回 404（ADR 0193） | `{"message":"支付单不存在: PO-xxx"}` / `{"message":"商户不存在: MRC-xxx"}` |
| `409` | 并发冲突（乐观锁：支付单 / 退款单 / 支付方式 / 套餐 / 价目版本）、账单当前不可支付、账单作废被拒、结算单状态拒绝、关单被拒、扣款尝试不可重试、人工入口等锁超时 | `{"message":"支付单并发冲突，请重试: PO-xxx"}` / `{"message":"支付单已支付或退款中，不能关单，请走退款: PO-xxx"}` |
| `413` | 请求体超过配置上限 | `{"message":"请求体超过允许大小"}` |
| `429` | 业务接口超过来源 IP 或商户配额；控制台登录失败次数超限 | `{"message":"请求过于频繁，请稍后重试"}` / `{"message":"商户请求超出配额，请稍后重试"}` / `{"message":"登录失败次数过多，请稍后重试"}` |
| `502` | 渠道返回错误。响应文案固定脱敏，具体是哪个渠道、失败在哪一步只进日志，不回给调用方 | `{"message":"支付渠道暂时不可用，请稍后重试"}` |

## 限流与请求体

- 生产设置 `YICHEN_RATE_LIMIT_ENABLED=true` 开启业务接口限流，默认每来源 IP 120 次/分钟
- 单实例内存实现，多实例与代理后的全局限流由网关负责；渠道通知不在应用内限流
- 请求体默认最大 1 MiB，可用 `YICHEN_MAX_REQUEST_BODY_BYTES` 调整；chunked 请求同样受限
- 429 响应包含 `Retry-After`，限流拒绝数通过 `yichen_rate_limit_rejected_total` 暴露
- 可按商户维度设置配额：`YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE`（默认 0 关闭），
  仅约束商户密钥，平台全局密钥与控制台接口不受影响；拒绝数见 `yichen_merchant_rate_limit_rejected_total`
- 请求体文本有长度上限（ADR 0192）：上限就是建表列宽，契约里对应属性都声明了 `maxLength`，
  超限返回 400 且消息带列名与实收长度；上限由数据库 `VARCHAR(n)` 决定，各字段 64 / 128 / 255 / 512 字不等，
  以契约各字段的 `maxLength` 为准。不靠数据库拒绝——那样会变成 500，客户端只会当成故障重试
- 请求体里的单批上限（如价目迁移 `limit`）越界一律 400，不静默钳制；区间判定发生在查询之前

## 支付状态

`CREATED` → `PAYING` → `SUCCEEDED` / `FAILED` / `CLOSED`，退款期间经过 `REFUNDING`，
最终为 `PARTIALLY_REFUNDED` 或 `REFUNDED`。完整迁移规则见[状态机](state-machine.md)。

## 通知回调

回调报文由渠道适配器验签后解析：

- Stripe：校验 `Stripe-Signature` 的 HMAC 与时间戳窗口，超过容忍期拒绝
- fake：仅本地演示，报文格式 `orderNo=PO-xxx&status=SUCCEEDED`

重复通知幂等，只有 `PAYING` 状态的支付单会推进状态。

## 关单（ADR 0083）

`POST /api/payments/{orderNo}/close` 把放弃支付的单收敛到 `CLOSED`：

- 只处理 `CREATED` / `PAYING`；`FAILED` / `CLOSED` 幂等返回当前单；已支付或退款中返回 409，应走退款
- 顺序是**先渠道、后本地**：渠道取消成功才落本地 `CLOSED`；渠道拒绝取消返回 409，本地保持原状；
  渠道临时故障返回 502，可重试
- `CREATED` 且无渠道交易号时直接本地关闭，不调渠道
- 关单成功后迟到的成功通知**不会让单据复活**，只记 WARN 与 `yichen_payments_late_callbacks_total`；
  资金差异由对账 `CHANNEL_ONLY` 暴露，走工单处置
- 控制台入口 `POST /api/console/payments/{orderNo}/close`（ADR 0084）走同一用例，商户可关本商户的单，
  每次动作写审计 `PAYMENT_CLOSE`；支付列表只在 `CREATED` / `PAYING` 行显示「关单」

## 契约与前端调用的守卫（ADR 0142 / ADR 0147）

契约 `openapi.yaml` 与控制器映射由 `OpenApiContractTest` 双向守着：控制器加了接口不写契约会红，契约里
写了但控制器删了也会红。剩下的一跳是控制台前端——`console.ts` 里的路径是手写字面量，前端单测全部
mock 了 `http`，路径写错只会让线上页面 404、方法写错只会让线上页面 405。

CI 的 `console` 任务在 `npm run build` 之后跑一步：

```
python3 scripts/check_console_api_paths.py
```

脚本从 `src/api/http.ts` 的 `baseURL` 读前缀（不写死），扫 `src/api/*.ts` 里全部 `http.<verb>(...)`，
把 `${encodeURIComponent(id)}` 与契约里的 `{invoiceId}` 都归一化成 `{}`，要求「方法 + 路径」这个二元组
能在 `docs/openapi.yaml` 的 `paths` 下找到同名方法。当前 `[OK] 103 处控制台调用（DELETE/GET/POST/PUT）
全部命中契约：103 个「方法 + 路径」，覆盖 91 个路径 / 契约里控制台的 104 个操作，前缀 /api/console`。

- 只查「前端 → 契约」一个方向：契约里有 104 个控制台操作，不必都被前端用到（部分给运维脚本与开放 API）
- 先扫到再说合规：「一个都没扫到」「一个都没解析到」「有路径但一个方法都没解析到」直接 FAIL，
  防止正则被写坏后全量静默通过，也防止解析器的锅被报成前端方法不匹配
- 方法不匹配单独报：「路径存在，但契约里只声明了 GET」——同一路径 GET/POST 成对出现时（`/api/console/plans`、
  `.../plans/{planId}/prices`、`.../settlements`），把写当成读不是「换个接口」而是权限与审计都变
- 不查语义：调用改成另一个真实存在、方法也正确的接口仍会通过（存在性归脚本，选哪个接口归代码评审）
