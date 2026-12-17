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

/** 一次订阅扣款尝试，即一条关联账单的支付单。 */
export interface ChargeAttempt {
  paymentOrderId: string
  invoiceId: string
  subscriptionId?: string | null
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
}

/** 手动重扣结果：新支付单号与落库后的状态。 */
export interface ChargeRetryResult {
  paymentOrderId: string
  status: string
}
