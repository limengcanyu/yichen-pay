export interface ConsoleUser {
  id: string
  username: string
  role: 'PLATFORM_ADMIN' | 'MERCHANT_USER'
  merchantId?: string | null
  platformAdmin: boolean
}

export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export interface ConsolePayment {
  id: string
  merchantId: string
  merchantOrderNo: string
  amountMinor: number
  currency: string
  status: string
  provider?: string | null
  channelTradeNo?: string | null
  refundedMinor: number
  createdAt: string
  updatedAt: string
  manualReview?: ManualReviewSummary | null
}

/**
 * 悬置支付单摘要（ADR 0113）：`withinWindow` 是自动任务还会回查的，`parked` 已超窗口、只能人工核对。
 */
export interface StalledPaymentSummary {
  withinWindow: number
  parked: number
  /** 尚未人工结案的张数（ADR 0119）：告警与运营动作都看这个数。 */
  unreviewed: number
  afterHours: number
  windowDays: number
  stalledBefore: string
}

/** 手动回查结果（ADR 0113）：`outcome` 与后端任务同一套语义，`status` 为回查后的单状态。 */
export interface PaymentRecoverResult {
  orderNo: string
  outcome: string
  status: string
}

export interface ConsoleRefund {
  id: string
  paymentOrderId: string
  merchantId: string
  merchantOrderNo: string
  amountMinor: number
  currency: string
  status: string
  channelRefundNo?: string | null
  failureReason?: string | null
  createdAt: string
  updatedAt: string
  manualReview?: ManualReviewSummary | null
}

/**
 * 支付详情（ADR 0066）：列表行投影外加本单退款记录。
 *
 * <p>**不继承 `ConsolePayment`**：列表行带的 `manualReview`（人工结案标记，ADR 0119）不在详情响应里
 * （`ConsoleViews.PaymentDetailView` 没有该字段），继承会让类型说谎——取到的是 `undefined`
 * 而编译期看不出来。字段与契约 `PaymentDetail` 逐个对齐，由 `scripts/check_console_types_contract.py` 守住。</p>
 */
export interface PaymentDetail {
  id: string
  merchantId: string
  merchantOrderNo: string
  amountMinor: number
  currency: string
  status: string
  /** 实际受理渠道；创建后尚未路由时为 null（契约里是 required + nullable）。 */
  provider: string | null
  channelTradeNo?: string | null
  refundedMinor: number
  createdAt: string
  updatedAt: string
  refunds: ConsoleRefund[]
}

/** 关单返回的支付单详情（契约 `OpenPaymentDetail`）：不含商户号与退款列表。 */
export interface OpenPaymentDetail {
  id: string
  merchantOrderNo: string
  amountMinor: number
  currency: string
  status: string
  /** 实际受理渠道；创建后尚未路由时为 null（契约里是 required + nullable）。 */
  provider: string | null
  channelTradeNo?: string | null
  refundedMinor: number
  createdAt: string
  updatedAt: string
}

export interface Merchant {
  id: string
  code: string
  name: string
  status: string
  rateLimitPerMinute?: number | null
}

export interface MerchantApiKey {
  id: string
  merchantId: string
  name: string
  keyPrefix: string
  status: 'ACTIVE' | 'REVOKED'
  createdAt: string
  expiresAt?: string | null
  revokedAt?: string | null
}

export interface MerchantWebhookConfig {
  merchantId: string
  endpoint?: string | null
  enabled: boolean
  secretConfigured: boolean
  createdAt?: string | null
  updatedAt?: string | null
}

export interface WebhookDelivery {
  id: string
  merchantId?: string | null
  aggregateType: string
  aggregateId: string
  eventType: string
  status: string
  attempts: number
  lastError?: string | null
  createdAt: string
  sentAt?: string | null
}

export interface WebhookDeliverySummary {
  pending: number
  sending: number
  sent: number
  dead: number
  oldestPendingCreatedAt?: string | null
  alerting: boolean
}

export interface CreateApiKeyResult {
  id: string
  merchantId: string
  name: string
  keyPrefix: string
  status: 'ACTIVE' | 'REVOKED'
  createdAt: string
  expiresAt?: string | null
  key: string
}

export interface ConsoleUserRow {
  id: string
  username: string
  role: 'PLATFORM_ADMIN' | 'MERCHANT_USER'
  merchantId?: string | null
  enabled: boolean
}

export interface ReconBatch {
  id: string
  bizDate: string
  provider: string
  status: string
  totalCount: number
  matchedCount: number
  diffCount: number
  createdAt: string
  completedAt?: string | null
}

/** 重跑对比里单条差异的变化（ADR 0079）：from 为 null 表示旧批次没有该项。 */
export interface RerunDiffChange {
  kind: 'PAYMENT' | 'REFUND'
  bizNo: string
  fromDiffType?: string | null
  toDiffType?: string | null
}

/**
 * 重跑前后的差异对比。两条恒等式成立：
 * `closed + changed + unchangedCount = previousDiffCount`、
 * `opened + changed + unchangedCount = diffCount`。
 */
export interface RerunComparison {
  previousBatchId: string
  bizDate: string
  previousDiffCount: number
  diffCount: number
  unchangedCount: number
  closed: RerunDiffChange[]
  opened: RerunDiffChange[]
  changed: RerunDiffChange[]
  /** 任一明细组被截断（每组上限 200 条，计数仍是真实值） */
  truncated: boolean
}

export interface RerunBatchResult {
  batch: ReconBatch
  comparison: RerunComparison
}

/** 一次重跑的留痕（ADR 0080）：只存计数，两个批次号可能已被后续重跑删除。 */
export interface ReconRerunLog {
  id: number
  previousBatchId: string
  newBatchId: string
  bizDate: string
  provider: string
  previousDiffCount: number
  diffCount: number
  closedCount: number
  openedCount: number
  changedCount: number
  unchangedCount: number
  truncated: boolean
  operator: string
  createdAt: string
}

export interface ReconItem {
  id: number
  kind: 'PAYMENT' | 'REFUND'
  bizNo: string
  merchantId?: string | null
  localAmountMinor?: number | null
  channelAmountMinor?: number | null
  localStatus?: string | null
  channelStatus?: string | null
  currency?: string | null
  diffType: string
}

export interface ReconTicket {
  id: string
  batchId: string
  reconItemId: number
  diffType: string
  status: string
  remark?: string | null
  createdAt: string
  updatedAt: string
  resolvedBy?: string | null
  resolvedAt?: string | null
}

/** 差异工单列表行（ADR 0072）：跨批次带出业务日、渠道与两侧金额/状态，前端不必再取明细。 */
export interface ReconTicketRow {
  id: string
  batchId: string
  bizDate: string
  provider: string
  reconItemId: number
  kind: 'PAYMENT' | 'REFUND'
  bizNo: string
  merchantId?: string | null
  localAmountMinor?: number | null
  channelAmountMinor?: number | null
  currency?: string | null
  localStatus?: string | null
  channelStatus?: string | null
  diffType: string
  status: string
  remark?: string | null
  createdAt: string
  updatedAt: string
  /** 处理人；历史工单回填不到时为 null（ADR 0081）。 */
  resolvedBy?: string | null
  /** 处置时间：与 `updatedAt` 解耦，重复处理不会改写。 */
  resolvedAt?: string | null
}

/** 工单处置时间线的一条（ADR 0075）：直接来自审计日志，按时间正序。 */
export interface ReconTicketTimelineEntry {
  action: string
  actor?: string | null
  detail?: string | null
  createdAt: string
}

/** 工单回指的本地单据（ADR 0076）：只够跳转与确认身份。 */
export interface ReconLocalOrder {
  kind: 'PAYMENT' | 'REFUND'
  orderNo: string
  status: string
  createdAt: string
}

/** 工单详情（ADR 0075）：批次摘要是原始批次行，不按商户重算。 */
export interface ReconTicketDetail {
  ticket: ReconTicketRow
  batch: ReconBatch
  /** 没有处理记录时是 []，不是 null */
  timeline: ReconTicketTimelineEntry[]
  /** 本地没有这张单（渠道独有）时为 null，不是错误 */
  localOrder?: ReconLocalOrder | null
}

/** 工单账龄分档（ADR 0074）：四档固定全量返回，0 也在。 */
export interface ReconTicketAgingBucket {
  bucket: 'LT_1D' | 'D1_3' | 'D3_7' | 'GT_7'
  tickets: number
  /** 单侧金额求和：本地优先，本地为空取渠道；两侧不相加。 */
  amountMinor: number
}

export interface ReconTicketAgingView {
  openTickets: number
  /** 无待处理工单时为 null，不是 0。 */
  oldestOpenSeconds: number | null
  buckets: ReconTicketAgingBucket[]
}

/** 批量处理工单结果（ADR 0073）：三段都是 id 列表，调用方要按结果勾掉成功的。 */
export interface BatchResolveResult {
  /** 本次真正从待处理改成已处理的。 */
  resolved: string[]
  /** 本来就是已处理的——幂等跳过，不是失败。 */
  skipped: string[]
  /** id 不存在。 */
  missing: string[]
}

export interface BatchDetail {
  batch: ReconBatch
  items: ReconItem[]
  tickets: ReconTicket[]
}

export interface ChannelStatement {
  id: number
  provider: string
  kind: 'PAYMENT' | 'REFUND'
  bizNo: string
  amountMinor: number
  currency: string
  status: string
  occurredAt: string
  createdAt: string
}

export interface StatementImportInput {
  kind: 'PAYMENT' | 'REFUND'
  bizNo: string
  amountMinor: number
  currency: string
  status: string
  occurredAt: string
}

export interface StatementImportResult {
  provider: string
  imported: number
  skipped: number
}

export interface AuditLogRow {
  id: number
  actor: string
  action: string
  targetType: string
  targetId: string
  merchantId: string
  detail: string
  createdAt: string
}

/**
 * 人工结案标记（ADR 0119）：`PROCESSING` 退款单与超窗口悬置支付单可以「标记已核对」，
 * 但单据状态不动——结案只是运营视角的收口，不释放账单在途名额与退款额度。
 */
export interface ManualReviewSummary {
  id: string
  targetType: 'PAYMENT' | 'REFUND'
  targetId: string
  /** CHANNEL_CONFIRMED / CHANNEL_ABSENT / MANUAL_SETTLED / OTHER */
  conclusion: string
  note?: string | null
  actor: string
  createdAt: string
}

/** 人工结案结论（契约 `ManualReviewConclusion` 四值枚举）：与后端 `ManualReviewConclusions` 同源。 */
export type ManualReviewConclusion =
  'CHANNEL_CONFIRMED' | 'CHANNEL_ABSENT' | 'MANUAL_SETTLED' | 'OTHER'

/** 人工结案与撤销的入参：结论四值枚举，撤销原因必填 1–512 字。 */
export interface MarkManualReviewInput {
  conclusion: ManualReviewConclusion
  note?: string
}

/**
 * 人工结案台账的一行（ADR 0120）：结案本体 + 撤销三列 + 单据当前状态。
 *
 * `stillStuck` 由服务端算好（支付 PAYING、退款 PROCESSING）：三条跑道的「未完成状态」是领域知识，
 * 不让前端各自解释。单据行缺失时后几个字段为空，行本身照常显示。
 */
export interface ManualReviewLogRow {
  id: string
  targetType: 'PAYMENT' | 'REFUND'
  targetId: string
  conclusion: string
  note?: string | null
  actor: string
  createdAt: string
  revoked: boolean
  revokedAt?: string | null
  revokedBy?: string | null
  revokeReason?: string | null
  orderStatus?: string | null
  stillStuck: boolean
  /** 这条结案是否让单据退出后台自动重放（生效 + 终局结论，ADR 0121）。 */
  stopsRetry: boolean
  /** 账上有没有落点（`JE-PAY-<单号>` / `JE-REFUND-<单号>` / `JE-MANUAL-<单号>`，ADR 0122 / 0123）。 */
  hasLedgerEntry: boolean
  /** 当前生效的凭证号；没有落点时为 null。红冲按钮靠它指向具体凭证（ADR 0124）。 */
  ledgerEntryNo?: string | null
  /** 该凭证是否已被红冲：原凭证仍在，但净额已归零（ADR 0124）。 */
  entryReversed: boolean
  amountMinor?: number | null
  currency?: string | null
  merchantId?: string | null
}

/** 红冲人工补账凭证的结果（ADR 0124）：追加一张方向相反的凭证，原凭证不删不改。 */
export interface LedgerReversalResult {
  entryNo: string
  reversedEntryNo: string
  reason: string
  amountMinor: number
  currency: string | null
  occurredAt: string
}

/** 人工补账的结果（ADR 0123）：金额照抄单据，凭证号即完成标记。 */
export interface ManualLedgerEntryResult {
  entryNo: string
  targetType: 'PAYMENT' | 'REFUND'
  targetId: string
  amountMinor: number
  currency: string
  merchantId?: string | null
  occurredAt: string
}

/**
 * 台账汇总（ADR 0120）：后两个数是「结案有没有用」。
 * `activeStuck` 高说明渠道确实没结果，该去平账；`activeSettled` 高说明结案按得太早。
 */
export interface ManualReviewLogOverview {
  active: number
  revoked: number
  activeStuck: number
  activeSettled: number
  /** 生效 `MANUAL_SETTLED` 但账上无凭证：人说了结、账上没这笔（ADR 0122）。 */
  settledUnbooked: number
}

/** 台账查询：`status` 专指结案还有没有效（ACTIVE / REVOKED），不是单据状态。 */
export interface ManualReviewLogQuery {
  targetType?: string
  conclusion?: string
  status?: string
  from?: string
  to?: string
  merchantId?: string
  /** 只看「线下已了结但账上无凭证」（ADR 0122）。 */
  unbooked?: boolean
  page?: number
  size?: number
}

/** 一次订阅扣款尝试，即一条关联账单的支付单。 */
export interface ChargeAttempt {
  paymentOrderId: string
  invoiceId: string
  subscriptionId?: string | null
  /** 订阅当前状态；`PAUSED` 表示账单被暂停冻结，恢复前不会重扣（ADR 0059）。 */
  subscriptionStatus?: string | null
  /** 扣款停滞原因：PAUSED / IN_FLIGHT / NO_PAYMENT_METHOD / EXHAUSTED / RETRY_WAIT（ADR 0060）。 */
  stallReason?: string | null
  customerId?: string | null
  attemptNo: number
  amountMinor: number
  currency: string
  provider?: string | null
  status: string
  channelTradeNo?: string | null
  failureReason?: string | null
  createdAt: string
  updatedAt: string
  manualReview?: ManualReviewSummary | null
}

/** 手动重扣结果：新支付单号与落库后的状态。 */
export interface ChargeRetryResult {
  paymentOrderId: string
  status: string
}

/**
 * 扣款未知单的手动回查结果（ADR 0116）。
 * `outcome` 与后端 `SettlementOutcome` 同名：SUCCEEDED / FAILED / STILL_UNKNOWN / SKIPPED / UNRESOLVABLE。
 */
export interface ChargeRecoverResult {
  paymentOrderId: string
  outcome: string
  status: string
}

/**
 * 退款卡单的手动重放结果（ADR 0117）。
 * `outcome`：SUCCEEDED / FAILED / STILL_PROCESSING / SKIPPED，`status` 是重放后回读的退款单状态。
 */
export interface RefundReplayResult {
  refundId: string
  outcome: string
  status: string
}

/**
 * 一类手动介入的窗口内统计（ADR 0118）。
 * `attempts` 是审计条数，`orders` 是被动过的单据张数，`stillStuck` 是其中当前仍悬置的张数。
 */
export interface ManualActionStat {
  attempts: number
  orders: number
  stillStuck: number
}

/** 三类手动介入的效果回看（ADR 0118），窗口由后端按配置算好。 */
export interface OverviewManualActions {
  paymentRecover: ManualActionStat
  chargeRecover: ManualActionStat
  refundReplay: ManualActionStat
}

/** 订阅只读投影：金额为最小货币单位的整数。 */
export interface Subscription {
  id: string
  merchantId?: string | null
  customerId: string
  planCode: string
  amountMinor: number
  currency: string
  status: string
  currentPeriodStart: string
  currentPeriodEnd: string
  trialEnd?: string | null
  cancelAtPeriodEnd: boolean
  /** 暂停起点；为空表示未暂停（ADR 0057）。 */
  pausedAt?: string | null
  /** 账期规则快照，存量订阅为空（ADR 0049；契约 Subscription 自 M203 起声明）。 */
  periodUnit?: string | null
  periodLength?: number | null
  periodAnchorDay?: number | null
  /** 待生效套餐编码；为空表示没有待生效变更（ADR 0051）。 */
  pendingPlanCode?: string | null
  pendingAmountMinor?: number | null
  createdAt: string
  updatedAt: string
}

/** 账单只读投影：paidAt 与 paymentOrderId 为空表示尚未收款。 */
export interface Invoice {
  id: string
  subscriptionId: string
  customerId?: string | null
  merchantId?: string | null
  /** `PERIOD` 正常账期账单，`PRORATION` 升级补差账单（ADR 0052）。 */
  kind: string
  amountMinor: number
  currency: string
  status: string
  periodStart: string
  periodEnd: string
  dueAt: string
  paidAt?: string | null
  paymentOrderId?: string | null
  createdAt: string
}

/** 套餐：商户可售的计费方案，价格在建订阅时复制为快照，改套餐不影响存量订阅。 */
export interface Plan {
  id: string
  merchantId: string
  code: string
  name: string
  amountMinor: number
  currency: string
  /** 账期单位：DAY 按天数，MONTH 按自然月（ADR 0049）。 */
  periodUnit: string
  /** 周期数量：DAY 为天数，MONTH 为月数。 */
  periodLength: number
  trialDays: number
  status: string
  priceId?: string | null
  priceVersion?: number | null
  priceEffectiveFrom?: string | null
  createdAt: string
  updatedAt: string
}

/** 套餐列表查询参数；空字段表示不过滤。 */
export interface PlanQuery {
  page: number
  size: number
  status?: string
  merchantId?: string
}

/** 创建套餐请求：trialDays 省略按 14 天；merchantId 仅平台管理员生效。 */
export interface CreatePlanInput {
  code: string
  name: string
  amountMinor: number
  currency: string
  periodUnit: 'DAY' | 'MONTH'
  periodLength: number
  trialDays?: number
  merchantId?: string
}

/** 价目版本：同一套餐只有一个在售版本，改价即退役旧版本、插入新版本（ADR 0046）。 */
export interface PlanPrice {
  id: string
  planId: string
  versionNo: number
  amountMinor: number
  currency: string
  effectiveFrom: string
  status: string
  retiredAt?: string | null
  createdAt: string
}

/** 改价请求：生效时间是纯记录语义，不参与计费计算。 */
export interface AddPlanPriceInput {
  amountMinor: number
  currency: string
  effectiveFrom?: string
}

/** 换卡请求：字段与开放 API 的绑定请求一致，token 由渠道侧签发（ADR 0048）。 */
export interface BindPaymentMethodInput {
  provider: string
  token: string
  brand?: string
  last4: string
  expMonth: number
  expYear: number
}

/** 支付方式的脱敏详情，接口永不返回 token。 */
export interface PaymentMethodDetail {
  id: string
  subscriptionId: string
  provider: string
  brand?: string | null
  last4?: string | null
  expMonth?: number | null
  expYear?: number | null
  status: string
  createdAt: string
  updatedAt: string
}

/** 迁移批次：一次「存量订阅迁移到新价目」的台账记录（ADR 0047）。 */
export interface PlanPriceMigrationBatch {
  id: string
  planId: string
  fromPriceId: string
  toPriceId: string
  fromVersion: number
  toVersion: number
  merchantId: string
  migratedCount: number
  skippedCount: number
  createdAt: string
}

/** 迁移请求：来源必须已退役，目标必须是在售价；limit 省略按 200。 */
export interface MigratePlanPriceInput {
  fromPriceId: string
  toPriceId: string
  limit?: number
}

/** 单批迁移结果：remaining 是迁完后仍满足条件的订阅数。 */
export interface PlanPriceMigrationResult {
  migrationId: string
  planId: string
  fromVersion: number
  toVersion: number
  migrated: number
  skipped: number
  remaining: number
}

/** 订阅写操作返回的详情：字段来自用例层，账期字段名与列表投影不同。 */
export interface SubscriptionDetail {
  id: string
  customerId: string
  planCode: string
  amountMinor: number
  currency: string
  status: string
  periodStart: string
  periodEnd: string
  trialEnd: string
  /** 账期规则快照，存量订阅为空（ADR 0049）。 */
  periodUnit?: string | null
  periodLength?: number | null
  /** 自然月锚定日，非自然月为空。 */
  periodAnchorDay?: number | null
  /** 待生效套餐编码；为空表示没有待生效变更（ADR 0051）。 */
  pendingPlanCode?: string | null
  /** 待生效每期金额，分。 */
  pendingAmountMinor?: number | null
  /** 待生效变更的生效时间，等于当前账期结束。 */
  pendingEffectiveAt?: string | null
  cancelAtPeriodEnd: boolean
  createdAt: string
  updatedAt: string
}

/** 账单写操作返回的详情：issuedAt、paidAt、voidReason 为空表示对应动作尚未发生。 */
export interface InvoiceDetail {
  id: string
  subscriptionId: string
  /** `PERIOD` 正常账期账单，`PRORATION` 升级补差账单（ADR 0052）。 */
  kind: string
  amountMinor: number
  currency: string
  status: string
  periodStart: string
  periodEnd: string
  dueAt: string
  issuedAt?: string | null
  paidAt?: string | null
  paymentOrderId?: string | null
  voidReason?: string | null
  createdAt: string
  updatedAt: string
}

/** 换套餐报价：`NOW` 立即生效并按剩余时间补差，`NEXT_PERIOD` 登记到下一账期生效（ADR 0052）。 */
export interface PlanChangeQuote {
  /** `NOW` 升级立即生效并补差；`NOW_REFUND` 降级立即生效并退款；`NEXT_PERIOD` 下一账期生效。 */
  effective: 'NOW' | 'NOW_REFUND' | 'NEXT_PERIOD'
  currentAmountMinor: number
  newAmountMinor: number
  prorationAmountMinor: number
  /** 应退的差价，分；升级与未支付时为 0。 */
  refundAmountMinor: number
  currency: string
  effectiveAt: string
}

/** 订阅列表查询参数；空字段表示不过滤。 */
export interface SubscriptionQuery {
  page: number
  size: number
  status?: string
  customerId?: string
  merchantId?: string
}

/** 账单列表查询参数；空字段表示不过滤。 */
export interface InvoiceQuery {
  page: number
  size: number
  status?: string
  subscriptionId?: string
  merchantId?: string
  /** 账单类型：`PERIOD` 账期账单，`PRORATION` 补差账单；不传即不过滤（ADR 0055）。 */
  kind?: InvoiceKind
}

export type InvoiceKind = 'PERIOD' | 'PRORATION'

/** 扣款停滞概览的一个分桶：原因枚举名 + 涉及待收账单数 + 金额合计（ADR 0062）。 */
export interface ChargeStallBucket {
  reason: string
  invoices: number
  amountMinor: number
}

/** 扣款停滞概览：按待收账单去重后按原因分桶，五个原因固定全量返回（ADR 0062）。 */
/** 今日支付/退款统计（ADR 0077）：金额只算成功，币种沿用不拆口径。 */
export interface OverviewOrderStats {
  total: number
  succeeded: number
  failed: number
  succeededAmountMinor: number
}

/** 今日对账积压：只统计待处理工单，最老等待为 null 表示没有待处理。 */
export interface OverviewReconStats {
  openTickets: number
  oldestOpenSeconds: number | null
}

/** 账本巡检快照：扫描条数用于区分「没差异」与「没巡检」。 */
export interface OverviewLedgerStats {
  checkedPayments: number
  checkedRefunds: number
  findings: number
}

export interface OverviewWebhookStats {
  pending: number
  dead: number
}

export interface OverviewChargeStats {
  stalledInvoices: number
  stalledAmountMinor: number
}

/** 控制台运营总览（ADR 0077 / 0115）：七个区块一次返回，口径与各列表页一致。 */
export interface ConsoleOverview {
  asOf: string
  bizDate: string
  payments: OverviewOrderStats
  refunds: OverviewOrderStats
  recon: OverviewReconStats
  ledger: OverviewLedgerStats
  webhook: OverviewWebhookStats
  charge: OverviewChargeStats
  manualActions: OverviewManualActions
  parked: OverviewParkedStats
}

/** 三类悬置（ADR 0115）：只数自动机制已经放弃的那部分，三个数不合并。 */
export interface OverviewParkedStats {
  payments: number
  charges: number
  refunds: number
  /** 已人工结案的张数（ADR 0119）：客观量与动作量分开，`payments - reviewedPayments` 才是待处理。 */
  reviewedPayments: number
  reviewedCharges: number
  reviewedRefunds: number
}

export interface ChargeStallSummary {
  stalledInvoices: number
  stalledAmountMinor: number
  buckets: ChargeStallBucket[]
}

/** 账单概览的一个分桶：状态或类型编码 + 数量 + 金额合计（ADR 0056）。 */
export interface InvoiceSummaryBucket {
  key: string
  count: number
  amountMinor: number
}

/** 账单金额概览：按状态与类型各分一次桶，金额是最小货币单位的原始求和（ADR 0056）。 */
export interface InvoiceSummary {
  totalCount: number
  totalAmountMinor: number
  byStatus: InvoiceSummaryBucket[]
  byKind: InvoiceSummaryBucket[]
}

/** 概览筛选：与列表同义的订阅号与类型；状态本身是分桶维度，不作为筛选条件。 */
export interface InvoiceSummaryQuery {
  subscriptionId?: string
  merchantId?: string
  kind?: InvoiceKind
}

/** 支付方式脱敏视图：只有展示信息，后端永不返回渠道 token。 */
export interface PaymentMethodSummary {
  id: string
  provider: string
  brand?: string | null
  last4?: string | null
  expMonth?: number | null
  expYear?: number | null
  status: string
  createdAt: string
}

/** 订阅下的账单与失败扣款计数。 */
export interface BillingStats {
  total: number
  open: number
  paid: number
  voided: number
  failedAttempts: number
}

/** 订阅详情：本体 + 当前支付方式 + 统计 + 最近 5 张账单与 5 次扣款尝试（ADR 0045）。 */
export interface SubscriptionOverview {
  id: string
  merchantId?: string | null
  customerId: string
  planCode: string
  amountMinor: number
  currency: string
  status: string
  currentPeriodStart: string
  currentPeriodEnd: string
  trialEnd?: string | null
  /** 暂停起点；为空表示未暂停（ADR 0057）。 */
  pausedAt?: string | null
  /** 账期规则快照，存量为空（ADR 0049）。 */
  periodUnit?: string | null
  periodLength?: number | null
  /** 自然月锚定日，非自然月为空。 */
  periodAnchorDay?: number | null
  /** 待生效套餐编码；为空表示没有待生效变更（ADR 0051）。 */
  pendingPlanCode?: string | null
  /** 待生效每期金额，分。 */
  pendingAmountMinor?: number | null
  /** 待生效变更的生效时间，等于当前账期结束。 */
  pendingEffectiveAt?: string | null
  cancelAtPeriodEnd: boolean
  createdAt: string
  updatedAt: string
  paymentMethod?: PaymentMethodSummary | null
  stats: BillingStats
  recentInvoices: Invoice[]
  recentChargeAttempts: ChargeAttempt[]
}

/** 账单详情里的订阅摘要。 */
export interface SubscriptionBrief {
  id: string
  planCode: string
  status: string
  customerId: string
  merchantId?: string | null
  amountMinor: number
  currency: string
  currentPeriodStart: string
  currentPeriodEnd: string
  cancelAtPeriodEnd: boolean
}

/** 账单详情：本体 + 来源订阅摘要 + 该账单全部扣款尝试（按时间正序）。 */
export interface InvoiceOverview {
  id: string
  subscriptionId: string
  customerId?: string | null
  merchantId?: string | null
  /** `PERIOD` 正常账期账单，`PRORATION` 升级补差账单（ADR 0052）。 */
  kind: string
  amountMinor: number
  currency: string
  status: string
  periodStart: string
  periodEnd: string
  dueAt: string
  issuedAt?: string | null
  paidAt?: string | null
  paymentOrderId?: string | null
  voidReason?: string | null
  createdAt: string
  updatedAt: string
  subscription: SubscriptionBrief
  chargeAttempts: ChargeAttempt[]
}

/** 账本一致性差异类型（ADR 0063、0089、0098、0125）：单据侧判定顺序是
 * 缺失 → 借贷不平 → 已红冲 → 金额不符；`ORPHAN_ENTRY`（凭证 → 单据的反向扫描）、`SETTLED_WITH_DIFFS`
 * （已出账但期间还有未闭合对账差异）、`REVERSED_ENTRY`（人工补账又被红冲）都不参与该顺序，追加在末尾。 */
export type LedgerIntegrityIssue =
  | 'MISSING_ENTRY'
  | 'UNBALANCED_ENTRY'
  | 'AMOUNT_MISMATCH'
  | 'ORPHAN_ENTRY'
  | 'SETTLED_WITH_DIFFS'
  | 'REVERSED_ENTRY'
  | 'DUPLICATE_ENTRY'

/** 一条账本一致性差异：成功的支付、退款或已出账结算批次与它应有的凭证对不上（ADR 0063、0094）。 */
export interface LedgerIntegrityFinding {
  orderType: 'PAYMENT' | 'REFUND' | 'SETTLEMENT' | 'MANUAL' | 'REVERSAL'
  orderId: string
  merchantId?: string | null
  expectedAmountMinor: number
  actualAmountMinor: number
  currency: string
  issue: LedgerIntegrityIssue
  /** 补充说明：金额类差异为 null，`SETTLED_WITH_DIFFS` 写差异条数与类型（ADR 0098）。 */
  detail?: string | null
  /** 多余的那张凭证号，只在 `DUPLICATE_ENTRY` 时非空（ADR 0130 决策 5）——前端据此给一键红冲。 */
  redundantEntryNo?: string | null
  /** 这一行涉及的全部凭证号，服务端聚合、按号升序（ADR 0131）；缺凭证的行是空数组。 */
  entryNos: string[]
  occurredAt: string
}

/** 一张凭证的一条分录：科目、方向、金额。 */
export interface LedgerEntryLine {
  accountCode: string
  accountName?: string | null
  direction: 'DEBIT' | 'CREDIT'
  amountMinor: number
  currency: string
}

/** 凭证下钻的一张凭证：头信息 + 全部分录，借贷合计与 `reversible` 由服务端算（ADR 0131）。 */
export interface LedgerEntryDetail {
  entryNo: string
  subjectNo?: string | null
  debitMinor: number
  creditMinor: number
  currency?: string | null
  occurredAt: string
  reversed: boolean
  /** 可否从控制台红冲：人工补账凭证且尚未红冲。 */
  reversible: boolean
  lines: LedgerEntryLine[]
}

/** 批量取凭证的返回：未知凭证号不会出现在 `entries` 里，不报错。 */
export interface LedgerEntryLookupView {
  entries: LedgerEntryDetail[]
}

/** 巡检的一个分桶：差异类型 + 命中条数，七类固定全量返回（0 也在）。 */
export interface LedgerIntegrityBucket {
  issue: LedgerIntegrityIssue
  count: number
}

/** 账本一致性巡检结果：checked* 是扫描条数而非差异数；checkedEntries 是孤儿扫描看过的凭证条数（ADR 0089）；
 * checkedSettlements 只数净额大于 0 的已出账批次——零额批次按设计不产生凭证（ADR 0094）。 */
export interface LedgerIntegrityView {
  checkedPayments: number
  checkedRefunds: number
  checkedSettlements: number
  checkedEntries: number
  totalFindings: number
  byIssue: LedgerIntegrityBucket[]
  findings: LedgerIntegrityFinding[]
}

/** 一个币种的借贷合计；differenceMinor 非 0 即全表不平衡（ADR 0090）。 */
export interface TrialBalanceCurrency {
  currency: string
  debitMinor: number
  creditMinor: number
  differenceMinor: number
}

/** 一张借贷不等的凭证：全表扫描，与逐笔巡检的窗口无关。 */
export interface TrialBalanceImbalance {
  entryNo: string
  currency: string
  debitMinor: number
  creditMinor: number
  occurredAt: string
}

/** 一个科目的净额（余额）。accountName 对未知科目为 null，前端回落显示编码。 */
export interface TrialBalanceAccount {
  accountCode: string
  accountName?: string | null
  currency: string
  debitMinor: number
  creditMinor: number
  netMinor: number
}

/** 一个商户一个币种的待结算净额；merchantName 为空时前端回落显示编码（ADR 0091）。 */
export interface MerchantBalanceRow {
  merchantId: string
  merchantName?: string | null
  currency: string
  paidMinor: number
  refundedMinor: number
  /** 已出账（结算凭证合计）；不扣会导致同一笔钱被结算两次。 */
  settledMinor: number
  /** 待结算净额 = 收款 - 退款 - 已出账。 */
  payableMinor: number
  entryCount: number
}

/** 商户待结算净额：各行之和可能小于全表 2201 净额，差额是归不了商户的孤儿凭证。 */
export interface MerchantBalanceView {
  checkedMerchants: number
  rows: MerchantBalanceRow[]
}

/** 全账试算平衡结果：limit 只限制 imbalances 条数，聚合结果与之无关（ADR 0090）。 */
export interface LedgerTrialBalanceView {
  checkedEntries: number
  checkedLines: number
  totals: TrialBalanceCurrency[]
  imbalancedEntries: number
  imbalances: TrialBalanceImbalance[]
  accounts: TrialBalanceAccount[]
}

/** 退款详情里的来源支付单摘要：完整信息去支付详情看（ADR 0065）。 */
export interface PaymentBrief {
  id: string
  merchantOrderNo: string
  amountMinor: number
  refundedMinor: number
  currency: string
  status: string
  provider?: string | null
  channelTradeNo?: string | null
  createdAt: string
}

/** 退款详情里的凭证摘要；只给凭证号、发生时间与借贷合计，不展开逐条分录（ADR 0065）。 */
export interface LedgerBrief {
  entryNo: string
  occurredAt: string
  debitMinor: number
  creditMinor: number
}

/** 退款详情：本体 + 来源支付单摘要 + 凭证摘要；`ledger` 为空表示未入账，不代表账本异常。 */
export interface RefundOverview {
  id: string
  paymentOrderId: string
  merchantId: string
  merchantOrderNo: string
  amountMinor: number
  currency: string
  status: string
  channelRefundNo?: string | null
  failureReason?: string | null
  createdAt: string
  updatedAt: string
  payment: PaymentBrief
  ledger?: LedgerBrief | null
  manualReview?: ManualReviewSummary | null
}

/** 按日趋势的一天（ADR 0068）：只给原始计数，比率留在展示层。 */
export interface DailyStatRow {
  date: string
  paidCount: number
  paidMinor: number
  failedCount: number
  refundedCount: number
  refundedMinor: number
}

/** 按日趋势区间：`days` 已由服务端补齐空日（0 也返回），前端不用补洞。 */
export interface DailyStatsView {
  from: string
  to: string
  days: DailyStatRow[]
}

/** 对账差异按业务日一行（ADR 0070）；openTickets 是当前快照，不是历史值。 */
export interface ReconciliationDailyRow {
  date: string
  batches: number
  matched: number
  localOnly: number
  channelOnly: number
  amountMismatch: number
  statusMismatch: number
  openTickets: number
}

/** 对账差异趋势区间：同样已补齐空日。 */
export interface ReconciliationDailyView {
  from: string
  to: string
  days: ReconciliationDailyRow[]
}

/** 结算批次（ADR 0092）：把商户待结算净额单据化。净额由服务端算好，可为负。 */
export interface Settlement {
  id: string
  merchantId: string
  merchantName: string | null
  currency: string
  /** 期间起始业务日（含），YYYY-MM-DD。 */
  periodStart: string
  /** 期间结束业务日（不含）。 */
  periodEnd: string
  paidMinor: number
  refundedMinor: number
  netMinor: number
  itemCount: number
  /** REVERSED 是终态：出账之后唯一允许的纠错是冲红（ADR 0095），改数不能改历史凭证。 */
  status: 'DRAFT' | 'CONFIRMED' | 'SETTLED' | 'REVERSED' | 'VOID'
  voidReason: string | null
  /** 出账时间；未出账为 null。 */
  settledAt: string | null
  /** 结算凭证号 JE-SETTLE-<批次号>；净额为 0 的出账没有凭证，为 null。 */
  journalEntryNo: string | null
  /** 冲红时间；未冲红为 null。 */
  reversedAt: string | null
  /** 反向凭证号 JE-UNSETTLE-<批次号>；零净额批次冲红没有凭证，为 null。 */
  reversalEntryNo: string | null
  reversalReason: string | null
  createdAt: string
  updatedAt: string
}

/** 结算明细：一条账本凭证。 */
export interface SettlementItem {
  entryNo: string
  kind: 'PAYMENT' | 'REFUND'
  amountMinor: number
  currency: string
  occurredAt: string
}

export interface SettlementDetailView {
  batch: Settlement
  items: SettlementItem[]
  blockers: SettlementBlocker
}

/**
 * 出账闸门（ADR 0097）：该商户该币种在该业务日区间内还有多少未闭合的对账差异。
 * `enforced` 为真时出账会被拦成 409；为假时只告警放行。
 */
export interface SettlementBlocker {
  openDiffTickets: number
  diffTypes: string[]
  enforced: boolean
}

/**
 * 结算对账单快照（ADR 0096）：金额与批次状态都是生成时刻的复制，批次后来冲红也不会改动它。
 * 发给商户核对的就是这份东西。
 */
export interface SettlementStatement {
  id: string
  batchId: string
  merchantId: string
  merchantName: string | null
  currency: string
  periodStart: string
  periodEnd: string
  paidMinor: number
  refundedMinor: number
  netMinor: number
  itemCount: number
  /** 生成时刻的批次状态：文件要能说明这份是出账那份还是冲红那份。 */
  batchStatus: 'CONFIRMED' | 'SETTLED' | 'REVERSED'
  journalEntryNo: string | null
  reversalEntryNo: string | null
  generatedAt: string
  generatedBy: string
}

/** 对账单明细行：一条账本凭证，金额恒为正，方向由 kind 表达。 */
export interface SettlementStatementItem {
  lineNo: number
  entryNo: string
  kind: 'PAYMENT' | 'REFUND'
  amountMinor: number
  currency: string
  occurredAt: string
}

export interface SettlementStatementDetailView {
  statement: SettlementStatement
  items: SettlementStatementItem[]
}

/**
 * 月报里的一个币种汇总（ADR 0099）：`netMinor = settledMinor - reversedMinor`。
 * 冲红可能是上个月出账的批次，所以这里不是「本月批次里状态为 REVERSED 的那些」。
 */
export interface SettlementMonthlyBucket {
  currency: string
  settledCount: number
  settledMinor: number
  reversedCount: number
  reversedMinor: number
  netMinor: number
}

/**
 * 月报里的一条资金事件（ADR 0099）：同一批次可能出现两次——出账一次、跨月冲红再一次。
 * `direction` 决定加减，`netMinor` 恒为正。
 */
export interface SettlementMonthlyEvent {
  batchId: string
  merchantId: string
  merchantName: string | null
  currency: string
  periodStart: string
  periodEnd: string
  netMinor: number
  direction: 'SETTLE' | 'REVERSE'
  /** 批次当前状态，仅供参考，不是归月依据。 */
  batchStatus: 'SETTLED' | 'REVERSED'
  journalEntryNo: string | null
  reversalEntryNo: string | null
  occurredAt: string
}

/** 结算月报（ADR 0099）：查询不是快照，批次事后冲红会让历史月份的数字变化。 */
export interface SettlementMonthlyView {
  month: string
  monthStart: string
  monthEndExclusive: string
  totals: SettlementMonthlyBucket[]
  events: SettlementMonthlyEvent[]
}

/**
 * 月度对账单快照头（ADR 0100）：一张单据 = 商户 + 币种 + 月份，只增不改。
 * 与月报的区别：月报是查询，批次事后冲红会让历史月份的数字变化；对账单是冻结的定稿。
 */
export interface SettlementMonthStatementView {
  id: string
  merchantId: string
  merchantName: string | null
  currency: string
  month: string
  monthStart: string
  monthEndExclusive: string
  settledCount: number
  settledMinor: number
  reversedCount: number
  reversedMinor: number
  /** `settledMinor - reversedMinor`；只有冲红事件的月份为负。 */
  netMinor: number
  eventCount: number
  generatedAt: string
  generatedBy: string
  /** 组内第几版（ADR 0111）：同商户 + 同月 + 同币种按生成时间升序，从 1 起算。 */
  versionNo: number
  /** 组内共几版；为 1 说明只有这一份，界面不显示版本徽标。 */
  versionCount: number
}

/** 月度对账单的一行事件：出账或冲红，金额恒为正，方向由 `direction` 表达。 */
export interface SettlementMonthStatementItemRow {
  lineNo: number
  direction: 'SETTLE' | 'REVERSE'
  batchId: string
  batchStatus: 'SETTLED' | 'REVERSED'
  currency: string
  periodStart: string
  periodEnd: string
  netMinor: number
  journalEntryNo: string | null
  reversalEntryNo: string | null
  occurredAt: string
}

export interface SettlementMonthStatementDetailView {
  statement: SettlementMonthStatementView
  items: SettlementMonthStatementItemRow[]
}

export interface GenerateMonthStatementInput {
  /** 商户用户忽略此字段（归属取登录态），管理员必填。 */
  merchantId?: string
  currency: string
  /** `YYYY-MM`，必填：对账单是对某个已结束月份的定稿，不猜当前月。 */
  month: string
}

/**
 * 批量出单里的一户结论（ADR 0101）：`CREATED` 新建、`REUSED` 内容未变返回既有单据、
 * `SKIPPED` 该月无资金流（不是错误）、`FAILED` 单户异常。
 */
export interface SettlementMonthStatementBatchItem {
  merchantId: string
  status: 'CREATED' | 'REUSED' | 'SKIPPED' | 'FAILED'
  statementId: string | null
  netMinor: number | null
  message: string | null
}

/** 批量出单结果：五个计数 + 逐户结论。整批不因某一家失败而失败。 */
export interface SettlementMonthStatementBatchView {
  month: string
  currency: string
  /** 去重后实际处理的商户数。 */
  requested: number
  created: number
  reused: number
  skipped: number
  failed: number
  items: SettlementMonthStatementBatchItem[]
}

/**
 * 出单覆盖的一行（ADR 0103）：一个商户在这个月该不该有单、实际几份。
 * `MISSING` 该出没出、`MULTI_VERSION` 多份（冲红补发）、`EXTRA` 没有资金流却有单、`COVERED` 正好一份。
 */
export interface SettlementMonthStatementCoverageRow {
  merchantId: string
  expected: boolean
  statementCount: number
  latestStatementId: string | null
  latestNetMinor: number | null
  latestGeneratedAt: string | null
  status: string
}

/** 覆盖概览：五个计数 + 行（异常优先），`truncated` 表示还有没列出来的商户。 */
export interface SettlementMonthStatementCoverage {
  month: string
  currency: string
  expected: number
  covered: number
  missing: number
  multiVersion: number
  extra: number
  truncated: boolean
  rows: SettlementMonthStatementCoverageRow[]
}

/** 漂移自检的一侧数字（ADR 0105）：字段与单据同名。 */
export interface SettlementMonthStatementDriftTotals {
  settledCount: number
  settledMinor: number
  reversedCount: number
  reversedMinor: number
  netMinor: number
  eventCount: number
}

/** 一项不一致：字段名 + 快照值 + 当期值；`MATCH` 时清单为空。 */
export interface SettlementMonthStatementDriftField {
  field: string
  stored: number
  current: number
}

/**
 * 单据与当期口径的漂移（ADR 0105）：`MATCH` 六项全等 / `DRIFT` 数字变了 / `GONE` 当期已无事件。
 * `GONE` 时 `current` 为 null。
 */
export interface SettlementMonthStatementDriftView {
  statementId: string
  merchantId: string
  month: string
  currency: string
  status: 'MATCH' | 'DRIFT' | 'GONE'
  stored: SettlementMonthStatementDriftTotals
  current: SettlementMonthStatementDriftTotals | null
  fields: SettlementMonthStatementDriftField[]
}

/**
 * 整月漂移体检（ADR 0107 / 0108）：一次扫完整月已出的单，四个计数 + 只含异常的行。
 * `rows` 与单份自检同构；`truncated` 说明还有没扫到的（limit 达上限）。
 */
export interface SettlementMonthStatementDriftScan {
  month: string
  currency: string
  scanned: number
  matched: number
  drifted: number
  gone: number
  truncated: boolean
  rows: SettlementMonthStatementDriftView[]
}

export interface GenerateMonthStatementBatchInput {
  currency: string
  /** `YYYY-MM`，必填。 */
  month: string
  /** 省略即该月该币种有资金流的全部商户；显式给出时每个商户都必须存在。 */
  merchantIds?: string[]
  limit?: number
}

export interface SettlementQuery {
  merchantId?: string
  status?: string
  currency?: string
  limit?: number
}

export interface GenerateSettlementInput {
  merchantId: string
  currency: string
  periodStart: string
  periodEnd: string
}
