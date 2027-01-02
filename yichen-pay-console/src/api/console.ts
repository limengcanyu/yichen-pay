import { http } from './http'
import type {
  AuditLogRow,
  BatchDetail,
  ReconTicketAgingView,
  BatchResolveResult,
  ChannelStatement,
  ChargeAttempt,
  ChargeRecoverResult,
  ChargeRetryResult,
  ChargeStallSummary,
  ConsoleOverview,
  ConsolePayment,
  PaymentDetail,
  PaymentRecoverResult,
  RefundReplayResult,
  ConsoleRefund,
  ConsoleUser,
  ConsoleUserRow,
  DailyStatsView,
  LedgerReversalResult,
  ManualLedgerEntryResult,
  ManualReviewLogOverview,
  ManualReviewLogQuery,
  ManualReviewLogRow,
  ManualReviewSummary,
  MarkManualReviewInput,
  ReconciliationDailyView,
  RerunBatchResult,
  ReconRerunLog,
  StalledPaymentSummary,
  CreateApiKeyResult,
  Invoice,
  InvoiceDetail,
  InvoiceOverview,
  InvoiceQuery,
  InvoiceSummary,
  InvoiceSummaryQuery,
  LedgerEntryLookupView,
  LedgerIntegrityView,
  LedgerTrialBalanceView,
  MerchantBalanceView,
  Merchant,
  MerchantApiKey,
  RefundOverview,
  MerchantWebhookConfig,
  OpenPaymentDetail,
  PageResult,
  Plan,
  PlanPrice,
  PlanPriceMigrationBatch,
  PlanPriceMigrationResult,
  PlanQuery,
  AddPlanPriceInput,
  BindPaymentMethodInput,
  MigratePlanPriceInput,
  PaymentMethodDetail,
  PlanChangeQuote,
  CreatePlanInput,
  ReconBatch,
  ReconTicketDetail,
  ReconTicketRow,
  ReconTicket,
  StatementImportInput,
  StatementImportResult,
  Settlement,
  SettlementDetailView,
  SettlementQuery,
  SettlementMonthlyView,
  SettlementMonthStatementDetailView,
  SettlementMonthStatementCoverage,
  SettlementMonthStatementDriftView,
  SettlementMonthStatementDriftScan,
  SettlementMonthStatementView,
  SettlementMonthStatementBatchView,
  GenerateMonthStatementInput,
  GenerateMonthStatementBatchInput,
  SettlementStatement,
  SettlementStatementDetailView,
  GenerateSettlementInput,
  Subscription,
  SubscriptionDetail,
  SubscriptionOverview,
  SubscriptionQuery,
  WebhookDelivery,
  WebhookDeliverySummary
} from './types'

export async function login(username: string, password: string): Promise<ConsoleUser> {
  const { data } = await http.post<ConsoleUser>('/auth/login', { username, password })
  return data
}

export async function logout(): Promise<void> {
  await http.post('/auth/logout')
}

export async function fetchMe(): Promise<ConsoleUser> {
  const { data } = await http.get<ConsoleUser>('/auth/me')
  return data
}

export interface PaymentQuery {
  page: number
  size: number
  status?: string
  merchantOrderNo?: string
  /** 起始业务日 YYYY-MM-DD（含端点），与其余条件可组合（ADR 0069）。 */
  from?: string
  /** 结束业务日 YYYY-MM-DD（含端点）。 */
  to?: string
  /** 只看悬置单：普通支付、渠道已受理、安静超过回查阈值（ADR 0113）。 */
  stalled?: boolean
}

export async function listPayments(query: PaymentQuery): Promise<PageResult<ConsolePayment>> {
  const { data } = await http.get<PageResult<ConsolePayment>>('/payments', { params: query })
  return data
}

/** 悬置支付单摘要（ADR 0113）：阈值由服务端回带，界面不自己算。 */
export async function getStalledPaymentSummary(): Promise<StalledPaymentSummary> {
  const { data } = await http.get<StalledPaymentSummary>('/payments/stalled/summary')
  return data
}

/**
 * 手动回查一张悬置支付单（ADR 0113）：只读查渠道，不动钱；渠道仍无结果时返回 `STILL_UNKNOWN`。
 */
export async function recoverPayment(id: string): Promise<PaymentRecoverResult> {
  const { data } = await http.post<PaymentRecoverResult>(
    `/payments/${encodeURIComponent(id)}/recover`
  )
  return data
}

export async function getPayment(id: string): Promise<PaymentDetail> {
  const { data } = await http.get<PaymentDetail>(`/payments/${encodeURIComponent(id)}`)
  return data
}

/** 关闭未支付的支付单（ADR 0083）：幂等，已支付或退款中会返回 409。 */
export async function closePayment(id: string): Promise<OpenPaymentDetail> {
  const { data } = await http.post<OpenPaymentDetail>(`/payments/${encodeURIComponent(id)}/close`)
  return data
}

export interface RefundQuery {
  page: number
  size: number
  status?: string
  /** 收窄到某一笔支付的退款（ADR 0067），与 status 可组合。 */
  paymentId?: string
  /** 按退款自身的创建日收窄（ADR 0069），含两端。 */
  from?: string
  to?: string
}

export async function listRefunds(query: RefundQuery): Promise<PageResult<ConsoleRefund>> {
  const { data } = await http.get<PageResult<ConsoleRefund>>('/refunds', { params: query })
  return data
}

/** 退款详情：本体 + 来源支付单摘要 + 凭证摘要；越权与不存在后端返回 404（ADR 0065）。 */
export async function getRefundDetail(id: string): Promise<RefundOverview> {
  const { data } = await http.get<RefundOverview>(`/refunds/${encodeURIComponent(id)}`)
  return data
}

/**
 * 手动重放一张卡在处理中的退款：按原退款单号调渠道，渠道幂等不会重复退款（ADR 0117）。
 * 终态单返回 outcome=SKIPPED，不做任何变更。
 */
export async function replayRefund(id: string): Promise<RefundReplayResult> {
  const { data } = await http.post<RefundReplayResult>(`/refunds/${encodeURIComponent(id)}/replay`)
  return data
}

/**
 * 给一张悬置支付单盖「已核对」（ADR 0119）：不动单据状态，只收运营视角的口径。
 * 单据不在未完成状态、或已结案时后端返回 409。
 */
export async function markPaymentReviewed(
  id: string,
  payload: MarkManualReviewInput
): Promise<ManualReviewSummary> {
  const { data } = await http.post<ManualReviewSummary>(
    `/payments/${encodeURIComponent(id)}/manual-review`,
    payload
  )
  return data
}

/** 给一张卡在处理中的退款单盖「已核对」（ADR 0119）：语义同支付单，不动退款状态。 */
export async function markRefundReviewed(
  id: string,
  payload: MarkManualReviewInput
): Promise<ManualReviewSummary> {
  const { data } = await http.post<ManualReviewSummary>(
    `/refunds/${encodeURIComponent(id)}/manual-review`,
    payload
  )
  return data
}

/** 结案台账（ADR 0120）：按结案记录组织，一行带出单据当前状态与撤销信息。 */
export async function listManualReviewLog(
  query: ManualReviewLogQuery
): Promise<PageResult<ManualReviewLogRow>> {
  const { data } = await http.get<PageResult<ManualReviewLogRow>>('/manual-reviews', {
    params: query
  })
  return data
}

/** 台账汇总（ADR 0120）：生效 / 已撤销 / 生效且仍悬置 / 生效且已收敛。 */
export async function getManualReviewLogSummary(
  merchantId?: string
): Promise<ManualReviewLogOverview> {
  const { data } = await http.get<ManualReviewLogOverview>('/manual-reviews/summary', {
    params: merchantId ? { merchantId } : {}
  })
  return data
}

/**
 * 给「线下已结」的结案补一张记账凭证（ADR 0123）。
 *
 * <p>无请求体：金额、科目、方向由服务端照抄单据，人能决定的只有补不补。仅平台管理员。</p>
 */
export async function postManualLedgerEntry(reviewId: string): Promise<ManualLedgerEntryResult> {
  const { data } = await http.post<ManualLedgerEntryResult>(
    `/manual-reviews/${reviewId}/ledger-entry`
  )
  return data
}

/**
 * 批量取凭证明细，供巡检行展开下钻（ADR 0131）。
 *
 * <p>`entryNos` 整串交给 axios 编码：补账重补的凭证号带 `#`，不编码会被当成 fragment 分隔符，
 * `#` 之后的号静默丢失。</p>
 */
export async function getLedgerEntries(entryNos: string[]): Promise<LedgerEntryLookupView> {
  const { data } = await http.get<LedgerEntryLookupView>('/ledger/entries', {
    params: { entryNos: entryNos.join(',') }
  })
  return data
}

/** 红冲一张人工补账凭证（ADR 0124）：金额科目方向照抄后反转，只服务人工补的凭证。 */
export async function reverseLedgerEntry(
  entryNo: string,
  reason: string
): Promise<LedgerReversalResult> {
  const { data } = await http.post<LedgerReversalResult>(
    `/ledger/entries/${encodeURIComponent(entryNo)}/reverse`,
    { reason }
  )
  return data
}

/** 撤销一条结案标记（ADR 0119）：留痕不物理删，撤销后该单回到未结案口径与告警。 */
export async function revokeManualReview(id: string, reason: string): Promise<ManualReviewSummary> {
  const { data } = await http.post<ManualReviewSummary>(
    `/manual-reviews/${encodeURIComponent(id)}/revoke`,
    { reason }
  )
  return data
}

export async function listMerchants(): Promise<Merchant[]> {
  const { data } = await http.get<Merchant[]>('/merchants')
  return data
}

export async function createMerchant(payload: { code: string; name: string }): Promise<Merchant> {
  const { data } = await http.post<Merchant>('/merchants', payload)
  return data
}

/** 停用后该商户的 API Key 立即无法调用开放接口。 */
export async function updateMerchantStatus(
  merchantId: string,
  status: 'ACTIVE' | 'SUSPENDED'
): Promise<Merchant> {
  const { data } = await http.post<Merchant>(
    `/merchants/${encodeURIComponent(merchantId)}/status`,
    { status }
  )
  return data
}

/** 商户独立配额；为空或 0 表示跟随全局配置。 */
export async function updateMerchantQuota(
  merchantId: string,
  rateLimitPerMinute: number | null
): Promise<Merchant> {
  const { data } = await http.post<Merchant>(`/merchants/${encodeURIComponent(merchantId)}/quota`, {
    rateLimitPerMinute
  })
  return data
}

export async function listApiKeys(merchantId: string): Promise<MerchantApiKey[]> {
  const { data } = await http.get<MerchantApiKey[]>(
    `/merchants/${encodeURIComponent(merchantId)}/api-keys`
  )
  return data
}

/** 商户用户查看本商户密钥；平台管理员请使用 listApiKeys 按商户查询。 */
export async function listMyApiKeys(): Promise<MerchantApiKey[]> {
  const { data } = await http.get<MerchantApiKey[]>('/api-keys')
  return data
}

/** expiresAt 为空表示长期有效。 */
export async function createApiKey(
  merchantId: string,
  name: string,
  expiresAt?: string
): Promise<CreateApiKeyResult> {
  const { data } = await http.post<CreateApiKeyResult>(
    `/merchants/${encodeURIComponent(merchantId)}/api-keys`,
    { name, expiresAt }
  )
  return data
}

export async function revokeApiKey(id: string): Promise<void> {
  await http.post(`/api-keys/${encodeURIComponent(id)}/revoke`)
}

/** 轮换旧密钥：旧密钥立即失效，响应中的 key 为新密钥明文。 */
export async function rotateApiKey(id: string): Promise<CreateApiKeyResult> {
  const { data } = await http.post<CreateApiKeyResult>(`/api-keys/${encodeURIComponent(id)}/rotate`)
  return data
}

export async function getMerchantWebhook(merchantId: string): Promise<MerchantWebhookConfig> {
  const { data } = await http.get<MerchantWebhookConfig>(
    `/merchants/${encodeURIComponent(merchantId)}/webhook`
  )
  return data
}

/** secret 留空表示沿用已保存的密钥。 */
export async function updateMerchantWebhook(
  merchantId: string,
  payload: { endpoint: string; secret?: string; enabled: boolean }
): Promise<MerchantWebhookConfig> {
  const { data } = await http.put<MerchantWebhookConfig>(
    `/merchants/${encodeURIComponent(merchantId)}/webhook`,
    payload
  )
  return data
}

export interface WebhookDeliveryQuery {
  page: number
  size: number
  status?: string
}

export async function listWebhookDeliveries(
  query: WebhookDeliveryQuery
): Promise<PageResult<WebhookDelivery>> {
  const { data } = await http.get<PageResult<WebhookDelivery>>('/webhook/deliveries', {
    params: query
  })
  return data
}

/** 重试 DEAD 投递：后端重置为待投递并清零次数，由投递器重新发送。 */
export async function retryWebhookDelivery(id: string): Promise<void> {
  await http.post(`/webhook/deliveries/${encodeURIComponent(id)}/retry`)
}

/** 投递积压概览：按状态计数与最老待投递时间，后端已按登录商户切片。 */
export async function getWebhookDeliverySummary(): Promise<WebhookDeliverySummary> {
  const { data } = await http.get<WebhookDeliverySummary>('/webhook/deliveries/summary')
  return data
}

export async function listUsers(merchantId?: string): Promise<ConsoleUserRow[]> {
  const { data } = await http.get<ConsoleUserRow[]>('/users', {
    params: merchantId ? { merchantId } : undefined
  })
  return data
}

export async function createUser(payload: {
  merchantId: string
  username: string
  password: string
}): Promise<ConsoleUserRow> {
  const { data } = await http.post<ConsoleUserRow>('/users', payload)
  return data
}

export interface BatchQuery {
  page: number
  size: number
  /** 精确单日（ADR 0071），给趋势柱下钻用；不是区间。 */
  bizDate?: string
  /** 渠道等值筛选（ADR 0082）：与 bizDate 相乘才钉死单批，未知渠道返回 0 条。 */
  provider?: string
}

export async function listBatches(query: BatchQuery): Promise<PageResult<ReconBatch>> {
  const { data } = await http.get<PageResult<ReconBatch>>('/reconciliation/batches', {
    params: query
  })
  return data
}

export interface TicketQuery {
  page: number
  size: number
  /** OPEN / RESOLVED，省略为全部；后端把 OPEN 排在前面。 */
  status?: string
  diffType?: string
  /** 按处理人精确筛选（ADR 0081），不做模糊匹配。 */
  resolvedBy?: string
}

export async function listTickets(query: TicketQuery): Promise<PageResult<ReconTicketRow>> {
  const { data } = await http.get<PageResult<ReconTicketRow>>('/reconciliation/tickets', {
    params: query
  })
  return data
}

/** 工单详情与处置时间线（ADR 0075）：一次取齐工单、批次摘要与时间线。 */
export async function getTicketDetail(ticketId: string): Promise<ReconTicketDetail> {
  const { data } = await http.get<ReconTicketDetail>(
    `/reconciliation/tickets/${encodeURIComponent(ticketId)}`
  )
  return data
}

/** 工单账龄与积压（ADR 0074）：只读快照，四档固定全量返回。 */
export async function getTicketAging(): Promise<ReconTicketAgingView> {
  const { data } = await http.get<ReconTicketAgingView>('/reconciliation/tickets/aging')
  return data
}

export async function getBatch(batchId: string): Promise<BatchDetail> {
  const { data } = await http.get<BatchDetail>(
    `/reconciliation/batches/${encodeURIComponent(batchId)}`
  )
  return data
}

/** 重跑批次需要平台管理员权限，返回新批次与重跑前后的差异对比（ADR 0079）。 */
export async function rerunBatch(batchId: string): Promise<RerunBatchResult> {
  const { data } = await http.post<RerunBatchResult>(
    `/reconciliation/batches/${encodeURIComponent(batchId)}/rerun`
  )
  return data
}

/** 按业务日查重跑历史（ADR 0080），仅平台管理员可读；倒序返回。 */
export async function listRerunLogs(bizDate: string, limit = 20): Promise<ReconRerunLog[]> {
  const { data } = await http.get<ReconRerunLog[]>('/reconciliation/rerun-logs', {
    params: { bizDate, limit }
  })
  return data
}

/** 处理差错工单；已处理的工单重复提交不会再次变更。 */
export async function resolveTicket(ticketId: string, remark: string): Promise<ReconTicket> {
  const { data } = await http.post<ReconTicket>(
    `/reconciliation/tickets/${encodeURIComponent(ticketId)}/resolve`,
    { remark }
  )
  return data
}

/** 批量处理工单（ADR 0073）：逐条独立、部分成功，备注必填。 */
export async function resolveTickets(
  ticketIds: string[],
  remark: string
): Promise<BatchResolveResult> {
  const { data } = await http.post<BatchResolveResult>('/reconciliation/tickets/resolve', {
    ticketIds,
    remark
  })
  return data
}

/** 导出批次明细 CSV；服务端按登录用户租户范围切片。 */
export async function downloadBatchItemsCsv(batchId: string): Promise<void> {
  const { data } = await http.get<Blob>(
    `/reconciliation/batches/${encodeURIComponent(batchId)}/items.csv`,
    { responseType: 'blob' }
  )
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = `reconciliation-${batchId}.csv`
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

/** 手动触发指定业务日对账；重复触发返回已有批次。 */
export async function triggerReconciliation(bizDate: string): Promise<ReconBatch> {
  const { data } = await http.post<ReconBatch>('/reconciliation/batches', null, {
    params: { bizDate }
  })
  return data
}

export interface ChannelStatementQuery {
  bizDate: string
  provider?: string
  page: number
  size: number
}

export async function listChannelStatements(
  query: ChannelStatementQuery
): Promise<PageResult<ChannelStatement>> {
  const { data } = await http.get<PageResult<ChannelStatement>>('/reconciliation/statements', {
    params: query
  })
  return data
}

/** 导入渠道流水；provider 为空时使用服务端默认渠道。 */
export async function importChannelStatements(
  inputs: StatementImportInput[],
  provider?: string
): Promise<StatementImportResult> {
  const { data } = await http.post<StatementImportResult>('/reconciliation/statements', inputs, {
    params: provider ? { provider } : undefined
  })
  return data
}

export interface AuditLogQuery {
  page: number
  size: number
  actor?: string
  action?: string
  merchantId?: string
}

export async function listAuditLogs(query: AuditLogQuery): Promise<PageResult<AuditLogRow>> {
  const { data } = await http.get<PageResult<AuditLogRow>>('/audit-logs', { params: query })
  return data
}

export interface ChargeAttemptQuery {
  page: number
  size: number
  status?: string
  invoiceId?: string
}

/** 扣款尝试分页查询，仅平台管理员可访问。 */
export async function listChargeAttempts(
  query: ChargeAttemptQuery
): Promise<PageResult<ChargeAttempt>> {
  const { data } = await http.get<PageResult<ChargeAttempt>>('/billing/charge-attempts', {
    params: query
  })
  return data
}

/** 扣款停滞概览：按待收账单去重后按原因分桶，商户用户只看本商户（ADR 0062）。 */
export async function getChargeAttemptSummary(): Promise<ChargeStallSummary> {
  const { data } = await http.get<ChargeStallSummary>('/billing/charge-attempts/summary')
  return data
}

/** 账本一致性巡检：最近 N 条成功单据与凭证的比对结果，仅平台管理员可读（ADR 0063）。 */
export async function getLedgerIntegrity(limit = 200): Promise<LedgerIntegrityView> {
  const { data } = await http.get<LedgerIntegrityView>('/billing/ledger-integrity', {
    params: { limit }
  })
  return data
}

/** 商户待结算净额（ADR 0091）：商户由凭证号反查业务单，孤儿凭证不计入任何一行。 */
export async function getMerchantBalances(limit = 200): Promise<MerchantBalanceView> {
  const { data } = await http.get<MerchantBalanceView>('/billing/merchant-balances', {
    params: { limit }
  })
  return data
}

/** 全账试算平衡（ADR 0090）：全表聚合，limit 只限制不平凭证明细条数。 */
export async function getLedgerTrialBalance(limit = 200): Promise<LedgerTrialBalanceView> {
  const { data } = await http.get<LedgerTrialBalanceView>('/billing/ledger-trial-balance', {
    params: { limit }
  })
  return data
}

/** 手动重扣一笔失败的扣款尝试，返回新支付单号与状态。 */
export async function retryChargeAttempt(paymentOrderId: string): Promise<ChargeRetryResult> {
  const { data } = await http.post<ChargeRetryResult>(
    `/billing/charge-attempts/${encodeURIComponent(paymentOrderId)}/retry`
  )
  return data
}

/** 手动回查一张结果未知的扣款单：只读查渠道，绝不发起扣款（ADR 0116）。 */
export async function recoverChargeAttempt(paymentOrderId: string): Promise<ChargeRecoverResult> {
  const { data } = await http.post<ChargeRecoverResult>(
    `/billing/charge-attempts/${encodeURIComponent(paymentOrderId)}/recover`
  )
  return data
}

/** 订阅列表：按登录商户切片，商户用户只读。 */
export async function listSubscriptions(
  query: SubscriptionQuery
): Promise<PageResult<Subscription>> {
  const { data } = await http.get<PageResult<Subscription>>('/billing/subscriptions', {
    params: query
  })
  return data
}

/** 账单列表：商户与客户沿订阅继承，商户用户只读。 */
export async function listInvoices(query: InvoiceQuery): Promise<PageResult<Invoice>> {
  const { data } = await http.get<PageResult<Invoice>>('/billing/invoices', { params: query })
  return data
}

/** 账单金额概览：服务端一次聚合，随订阅号与类型筛选（ADR 0056）。 */
export async function getInvoiceSummary(query: InvoiceSummaryQuery): Promise<InvoiceSummary> {
  const { data } = await http.get<InvoiceSummary>('/billing/invoices/summary', { params: query })
  return data
}

/** 取消订阅：正常订阅登记到期取消，试用与逾期立即取消。 */
export async function cancelSubscription(subscriptionId: string): Promise<SubscriptionDetail> {
  const { data } = await http.post<SubscriptionDetail>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/cancel`
  )
  return data
}

/** 暂停订阅：冻结账期与出账，账期内已出账单仍会继续扣款（ADR 0057）。 */
export async function pauseSubscription(subscriptionId: string): Promise<SubscriptionDetail> {
  const { data } = await http.post<SubscriptionDetail>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/pause`
  )
  return data
}

/** 恢复订阅：账期按暂停时长整体顺延，不补账、不折算。 */
export async function resumeSubscription(subscriptionId: string): Promise<SubscriptionDetail> {
  const { data } = await http.post<SubscriptionDetail>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/resume`
  )
  return data
}

/** 结束试用，立即转入正常计费。 */
export async function activateSubscription(subscriptionId: string): Promise<SubscriptionDetail> {
  const { data } = await http.post<SubscriptionDetail>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/activate`
  )
  return data
}

/** 作废账单：必填原因，存在在途支付单时后端返回 409。 */
export async function voidInvoice(invoiceId: string, reason: string): Promise<InvoiceDetail> {
  const { data } = await http.post<InvoiceDetail>(
    `/billing/invoices/${encodeURIComponent(invoiceId)}/void`,
    { reason }
  )
  return data
}

/** 按当前账期手动出账；同账期重复调用返回既有账单，不扣款。 */
export async function issueSubscriptionInvoice(subscriptionId: string): Promise<InvoiceDetail> {
  const { data } = await http.post<InvoiceDetail>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/invoices`
  )
  return data
}

/** 套餐列表：商户用户只看本商户，平台管理员可传 merchantId 收窄。 */
export async function listPlans(query: PlanQuery): Promise<PageResult<Plan>> {
  const { data } = await http.get<PageResult<Plan>>('/plans', { params: query })
  return data
}

/** 创建套餐：归属取登录商户，同商户内编码重复后端返回 409。 */
export async function createPlan(input: CreatePlanInput): Promise<Plan> {
  const { data } = await http.post<Plan>('/plans', input)
  return data
}

/** 归档套餐：归档后不能再建新订阅，已归档再归档后端返回 400。 */
export async function archivePlan(planId: string): Promise<Plan> {
  const { data } = await http.post<Plan>(`/plans/${encodeURIComponent(planId)}/archive`)
  return data
}

/** 价目历史：版本倒序，越权与不存在后端返回 404。 */
export async function listPlanPrices(planId: string): Promise<PlanPrice[]> {
  const { data } = await http.get<PlanPrice[]>(`/plans/${encodeURIComponent(planId)}/prices`)
  return data
}

/** 改价：退役在售价并插入新版本，已归档/同价/币种变更后端返回 409。 */
/** 换套餐报价：升级立即生效并按剩余时间补差，降级登记到下一账期且补差为 0（ADR 0052）。 */
export async function quoteSubscriptionPlanChange(
  subscriptionId: string,
  planId: string
): Promise<PlanChangeQuote> {
  const { data } = await http.get<PlanChangeQuote>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/plan-quote`,
    { params: { planId } }
  )
  return data
}

/** 撤销待生效的换套餐：没有登记时后端返回 409（ADR 0053）。 */
export async function cancelSubscriptionPlanChange(
  subscriptionId: string
): Promise<SubscriptionDetail> {
  const { data } = await http.delete<SubscriptionDetail>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/plan-change`
  )
  return data
}

/** 换套餐：试用期与升级立即生效，降级登记到下一账期生效（ADR 0051 / 0052）。 */
export async function changeSubscriptionPlan(
  subscriptionId: string,
  planId: string
): Promise<SubscriptionDetail> {
  const { data } = await http.post<SubscriptionDetail>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/plan`,
    { planId }
  )
  return data
}

/** 控制台换卡：绑定即替换，返回脱敏详情（ADR 0048）。 */
export async function bindSubscriptionPaymentMethod(
  subscriptionId: string,
  input: BindPaymentMethodInput
): Promise<PaymentMethodDetail> {
  const { data } = await http.post<PaymentMethodDetail>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}/payment-method`,
    input
  )
  return data
}

/** 迁移存量订阅到新价目（ADR 0047）：分批执行，返回本批结果。 */
export async function migratePlanPrices(
  planId: string,
  input: MigratePlanPriceInput
): Promise<PlanPriceMigrationResult> {
  const { data } = await http.post<PlanPriceMigrationResult>(
    `/plans/${encodeURIComponent(planId)}/price-migrations`,
    input
  )
  return data
}

/** 套餐的迁移批次历史，按创建时间倒序。 */
export async function listPlanPriceMigrations(
  planId: string,
  limit = 20
): Promise<PlanPriceMigrationBatch[]> {
  const { data } = await http.get<PlanPriceMigrationBatch[]>(
    `/plans/${encodeURIComponent(planId)}/price-migrations`,
    { params: { limit } }
  )
  return data
}

export async function addPlanPrice(planId: string, input: AddPlanPriceInput): Promise<Plan> {
  const { data } = await http.post<Plan>(`/plans/${encodeURIComponent(planId)}/prices`, input)
  return data
}

/** 订阅详情：支付方式脱敏、账单统计、最近账单与扣款尝试；越权与不存在后端返回 404。 */
export async function getSubscriptionDetail(subscriptionId: string): Promise<SubscriptionOverview> {
  const { data } = await http.get<SubscriptionOverview>(
    `/billing/subscriptions/${encodeURIComponent(subscriptionId)}`
  )
  return data
}

/** 账单详情：来源订阅摘要与全部扣款尝试（正序）；越权与不存在后端返回 404。 */
export async function getInvoiceDetail(invoiceId: string): Promise<InvoiceOverview> {
  const { data } = await http.get<InvoiceOverview>(
    `/billing/invoices/${encodeURIComponent(invoiceId)}`
  )
  return data
}

export interface DailyStatsQuery {
  /** 起始业务日 YYYY-MM-DD；省略为服务端默认的近 7 天。 */
  from?: string
  to?: string
  merchantId?: string
}

/** 支付与退款的按日趋势（ADR 0068），日界与日终对账同一时区。 */
export async function getDailyStats(query: DailyStatsQuery = {}): Promise<DailyStatsView> {
  const { data } = await http.get<DailyStatsView>('/stats/daily', { params: query })
  return data
}

export interface ReconciliationDailyQuery {
  from?: string
  to?: string
}

export async function getReconciliationDaily(
  query: ReconciliationDailyQuery = {}
): Promise<ReconciliationDailyView> {
  const { data } = await http.get<ReconciliationDailyView>('/reconciliation/daily', {
    params: query
  })
  return data
}

/** 运营总览（ADR 0077）：一次请求拿六个区块，「今日」由服务端按对账时区算。 */
export async function getOverview(): Promise<ConsoleOverview> {
  const { data } = await http.get<ConsoleOverview>('/overview')
  return data
}

/** 结算批次列表（ADR 0092）；商户用户只看本商户，平台管理员可传 merchantId 收窄。 */
/**
 * 生成结算对账单（ADR 0096）：把批次现状拍成快照，之后批次冲红也不会改动这份文件。
 * 只对已确认 / 已出账 / 已冲红的批次有效，草稿与作废 409。
 */
export async function generateSettlementStatement(
  batchId: string
): Promise<SettlementStatementDetailView> {
  const { data } = await http.post<SettlementStatementDetailView>(
    `/settlements/${encodeURIComponent(batchId)}/statements`
  )
  return data
}

/** 某批次的全部对账单，生成时间倒序：一个批次可以补发多份。 */
export async function listSettlementStatements(
  batchId: string,
  limit = 20
): Promise<SettlementStatement[]> {
  const { data } = await http.get<SettlementStatement[]>(
    `/settlements/${encodeURIComponent(batchId)}/statements`,
    { params: { limit } }
  )
  return data
}

/** 下载对账单 CSV：一行一条明细，元信息逐行冗余，带 BOM 便于 Excel 打开中文。 */
export async function downloadSettlementStatementCsv(statementId: string): Promise<void> {
  const { data } = await http.get<Blob>(
    `/statements/${encodeURIComponent(statementId)}/export.csv`,
    { responseType: 'blob' }
  )
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = `settlement-statement-${statementId}.csv`
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

/**
 * 结算月报（ADR 0099）：跨批次按资金发生时间归月。`month` 缺省取服务端当前月。
 * 管理员可传 `merchantId` 收窄，商户用户忽略该参数。
 */
export async function getSettlementMonthly(
  month?: string,
  merchantId?: string,
  limit = 200
): Promise<SettlementMonthlyView> {
  const { data } = await http.get<SettlementMonthlyView>('/settlements/monthly', {
    params: { month, merchantId, limit }
  })
  return data
}

/** 下载月报 CSV：一行一条事件，元信息逐行冗余，带 BOM。 */
export async function downloadSettlementMonthlyCsv(
  month?: string,
  merchantId?: string
): Promise<void> {
  const { data } = await http.get<Blob>('/settlements/monthly/export.csv', {
    params: { month, merchantId },
    responseType: 'blob'
  })
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = `settlement-monthly-${month ?? 'current'}.csv`
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

/**
 * 生成月度对账单（ADR 0100）：把该月月报口径冻结成快照，只增不改。
 * 内容没变（事件数、出账合计、冲红合计都一样）时返回既有那一份；该月该币种没有结算资金时服务端 409。
 */
export async function generateMonthStatement(
  input: GenerateMonthStatementInput
): Promise<SettlementMonthStatementDetailView> {
  const { data } = await http.post<SettlementMonthStatementDetailView>(
    '/settlements/monthly/statements',
    input
  )
  return data
}

/**
 * 批量生成月度对账单（ADR 0101）：月末一次把这个月该发的都发出去，只给平台管理员。
 * 不传 merchantIds 就是「该月该币种有资金流的全部商户」；逐户四态，整批不因某一家失败而失败。
 */
export async function generateMonthStatementBatch(
  input: GenerateMonthStatementBatchInput
): Promise<SettlementMonthStatementBatchView> {
  const { data } = await http.post<SettlementMonthStatementBatchView>(
    '/settlements/monthly/statements/batch',
    input
  )
  return data
}

/** 月度对账单历史：最新一份是当前口径，更早的是当时口径。 */
export async function listMonthStatements(
  query: {
    merchantId?: string
    month?: string
    currency?: string
    limit?: number
  } = {}
): Promise<SettlementMonthStatementView[]> {
  const { data } = await http.get<SettlementMonthStatementView[]>(
    '/settlements/monthly/statements',
    { params: query }
  )
  return data
}

/**
 * 出单覆盖概览（ADR 0103）：这个月该出的单与已出的单并列，异常优先。
 * 只给平台管理员；空月返回全 0 计数而不是错误。
 */
export async function getMonthStatementCoverage(query: {
  month: string
  currency: string
  merchantId?: string
  limit?: number
}): Promise<SettlementMonthStatementCoverage> {
  const { data } = await http.get<SettlementMonthStatementCoverage>(
    '/settlements/monthly/statements/coverage',
    { params: query }
  )
  return data
}

export async function getMonthStatement(
  statementId: string
): Promise<SettlementMonthStatementDetailView> {
  const { data } = await http.get<SettlementMonthStatementDetailView>(
    `/month-statements/${encodeURIComponent(statementId)}`
  )
  return data
}

/** 单据漂移自检（ADR 0105）：只读，重算当期口径与快照比，三态 MATCH / DRIFT / GONE。 */
/**
 * 整月漂移体检（ADR 0107）：只给平台管理员。沿用月报的月份与币种，limit 用后端默认上限 200。
 */
export async function getMonthStatementDriftScan(query: {
  month: string
  currency: string
  merchantId?: string
  limit?: number
}): Promise<SettlementMonthStatementDriftScan> {
  const { data } = await http.get<SettlementMonthStatementDriftScan>(
    '/settlements/monthly/statements/drift-scan',
    { params: query }
  )
  return data
}

export async function getMonthStatementDrift(
  statementId: string
): Promise<SettlementMonthStatementDriftView> {
  const { data } = await http.get<SettlementMonthStatementDriftView>(
    `/month-statements/${encodeURIComponent(statementId)}/drift`
  )
  return data
}

/** 下载月度对账单 CSV：一行一条事件，元信息逐行冗余，带 BOM。 */
export async function downloadMonthStatementCsv(statementId: string): Promise<void> {
  const { data } = await http.get<Blob>(
    `/month-statements/${encodeURIComponent(statementId)}/export.csv`,
    { responseType: 'blob' }
  )
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = `settlement-month-statement-${statementId}.csv`
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

/**
 * 批量打包下载月度对账单（ADR 0102）：一个 zip = 一份 index.csv + 每单一 CSV。
 * 与单份下载同一条路径家族，区别只在「一次取走一批」。
 */
export async function downloadMonthStatementBundle(
  month: string,
  currency: string,
  merchantId?: string
): Promise<void> {
  const { data } = await http.get<Blob>('/settlements/monthly/statements/export.zip', {
    params: { month, currency, merchantId },
    responseType: 'blob'
  })
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = `settlement-month-statements-${month}-${currency}.zip`
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

export async function listSettlements(query: SettlementQuery = {}): Promise<Settlement[]> {
  const { data } = await http.get<Settlement[]>('/settlements', { params: query })
  return data
}

export async function getSettlement(batchId: string): Promise<SettlementDetailView> {
  const { data } = await http.get<SettlementDetailView>(
    `/settlements/${encodeURIComponent(batchId)}`
  )
  return data
}

/** 生成批次：区间是业务日半开区间 [periodStart, periodEnd)，只单据化不动钱。 */
export async function generateSettlement(
  input: GenerateSettlementInput
): Promise<SettlementDetailView> {
  const { data } = await http.post<SettlementDetailView>('/settlements', input)
  return data
}

export async function confirmSettlement(batchId: string): Promise<Settlement> {
  const { data } = await http.post<Settlement>(
    `/settlements/${encodeURIComponent(batchId)}/confirm`
  )
  return data
}

/** 作废并释放占用的凭证；原因必填（作废不删明细）。 */
/** 出账：CONFIRMED → SETTLED，写 JE-SETTLE-<批次号> 凭证；不调用渠道打款（ADR 0093）。 */
export async function settleSettlement(batchId: string): Promise<Settlement> {
  const { data } = await http.post<Settlement>(`/settlements/${encodeURIComponent(batchId)}/settle`)
  return data
}

/**
 * 结算冲红（ADR 0095）：SETTLED → REVERSED，写 JE-UNSETTLE-<批次号> 反向凭证抵消出账。
 * 原因必填：冲红是动钱的纠错，事后必须能解释为什么。
 */
export async function reverseSettlement(batchId: string, reason: string): Promise<Settlement> {
  const { data } = await http.post<Settlement>(
    `/settlements/${encodeURIComponent(batchId)}/reverse`,
    { reason }
  )
  return data
}

export async function voidSettlement(batchId: string, reason: string): Promise<Settlement> {
  const { data } = await http.post<Settlement>(`/settlements/${encodeURIComponent(batchId)}/void`, {
    reason
  })
  return data
}
