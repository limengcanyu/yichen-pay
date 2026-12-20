const STATUS_LABELS: Record<string, string> = {
  CREATED: '已创建',
  PAYING: '支付中',
  SUCCEEDED: '成功',
  FAILED: '失败',
  CLOSED: '已关闭',
  REFUNDING: '退款中',
  PARTIALLY_REFUNDED: '部分退款',
  REFUNDED: '已退款',
  PROCESSING: '处理中',
  OPEN: '待处理',
  RESOLVED: '已处理',
  MATCHED: '一致',
  LOCAL_ONLY: '本地独有',
  CHANNEL_ONLY: '渠道独有',
  AMOUNT_MISMATCH: '金额不一致',
  STATUS_MISMATCH: '状态不一致',
  ACTIVE: '正常',
  TRIALING: '试用中',
  PAUSED: '已暂停',
  PAST_DUE: '逾期',
  CANCELED: '已取消',
  DRAFT: '草稿',
  PAID: '已支付',
  VOID: '已作废',
  SUSPENDED: '停用',
  REVOKED: '已吊销',
  COMPLETED: '已完成',
  PENDING: '待投递',
  SENDING: '投递中',
  SENT: '已投递',
  DEAD: '投递失败'
}

const STATUS_CLASSES: Record<string, string> = {
  SUCCEEDED: 'is-success',
  REFUNDED: 'is-success',
  RESOLVED: 'is-success',
  MATCHED: 'is-success',
  ACTIVE: 'is-success',
  PAID: 'is-success',
  PAUSED: 'is-warning',
  TRIALING: 'is-info',
  CANCELED: 'is-info',
  DRAFT: 'is-info',
  VOID: 'is-info',
  PAST_DUE: 'is-danger',
  COMPLETED: 'is-success',
  FAILED: 'is-danger',
  SUSPENDED: 'is-danger',
  AMOUNT_MISMATCH: 'is-danger',
  STATUS_MISMATCH: 'is-danger',
  PAYING: 'is-warning',
  REFUNDING: 'is-warning',
  PROCESSING: 'is-warning',
  OPEN: 'is-warning',
  PARTIALLY_REFUNDED: 'is-warning',
  LOCAL_ONLY: 'is-warning',
  CHANNEL_ONLY: 'is-warning',
  CREATED: 'is-info',
  CLOSED: 'is-info',
  PENDING: 'is-warning',
  SENDING: 'is-warning',
  SENT: 'is-success',
  DEAD: 'is-danger'
}

export function statusLabel(status?: string | null): string {
  if (!status) {
    return '-'
  }
  return STATUS_LABELS[status] ?? status
}

export function statusClass(status?: string | null): string {
  if (!status) {
    return 'is-info'
  }
  return STATUS_CLASSES[status] ?? 'is-info'
}

export function shortId(value?: string | null, keep = 22): string {
  if (!value) {
    return '-'
  }
  return value.length <= keep ? value : `${value.slice(0, keep)}…`
}

export function formatAmount(minor?: number | null, currency?: string | null): string {
  if (minor === null || minor === undefined) {
    return '-'
  }
  return `${(minor / 100).toFixed(2)} ${currency ?? ''}`.trim()
}

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

export function formatTime(value?: string | null): string {
  if (!value) {
    return '-'
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return value
  }
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(
    date.getHours()
  )}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

/** 本地时区的当天日期，格式 YYYY-MM-DD。 */
export function todayIso(): string {
  const date = new Date()
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}
