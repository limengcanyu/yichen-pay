import { http } from './http'
import type {
  BatchDetail,
  ConsolePayment,
  ConsoleRefund,
  ConsoleUser,
  ConsoleUserRow,
  CreateApiKeyResult,
  Merchant,
  MerchantApiKey,
  MerchantWebhookConfig,
  PageResult,
  ReconBatch,
  WebhookDelivery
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
}

export async function listPayments(query: PaymentQuery): Promise<PageResult<ConsolePayment>> {
  const { data } = await http.get<PageResult<ConsolePayment>>('/payments', { params: query })
  return data
}

export async function getPayment(id: string): Promise<ConsolePayment> {
  const { data } = await http.get<ConsolePayment>(`/payments/${encodeURIComponent(id)}`)
  return data
}

export interface RefundQuery {
  page: number
  size: number
  status?: string
}

export async function listRefunds(query: RefundQuery): Promise<PageResult<ConsoleRefund>> {
  const { data } = await http.get<PageResult<ConsoleRefund>>('/refunds', { params: query })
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

export async function listApiKeys(merchantId: string): Promise<MerchantApiKey[]> {
  const { data } = await http.get<MerchantApiKey[]>(
    `/merchants/${encodeURIComponent(merchantId)}/api-keys`
  )
  return data
}

export async function createApiKey(merchantId: string, name: string): Promise<CreateApiKeyResult> {
  const { data } = await http.post<CreateApiKeyResult>(
    `/merchants/${encodeURIComponent(merchantId)}/api-keys`,
    { name }
  )
  return data
}

export async function revokeApiKey(id: string): Promise<void> {
  await http.post(`/api-keys/${encodeURIComponent(id)}/revoke`)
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
}

export async function listBatches(query: BatchQuery): Promise<PageResult<ReconBatch>> {
  const { data } = await http.get<PageResult<ReconBatch>>('/reconciliation/batches', {
    params: query
  })
  return data
}

export async function getBatch(batchId: string): Promise<BatchDetail> {
  const { data } = await http.get<BatchDetail>(
    `/reconciliation/batches/${encodeURIComponent(batchId)}`
  )
  return data
}
