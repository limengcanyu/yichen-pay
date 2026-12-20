<template>
  <div>
    <PageHeader
      title="账单"
      description="查看账单状态与收款结果，未收款的账单可作废；列表按登录商户切片"
    >
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="section summary-section">
        <div class="detail-grid">
          <div v-for="card in summaryCards" :key="card.label" class="detail-item">
            <div class="label">{{ card.label }}</div>
            <div class="value strong">{{ formatAmount(card.amountMinor) }}</div>
            <div class="cell-sub">{{ card.count }} 张</div>
          </div>
        </div>
      </div>
      <div class="filter-bar">
        <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 140px">
          <el-option
            v-for="item in STATUS_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-select v-model="filters.kind" placeholder="全部类型" clearable style="width: 140px">
          <el-option
            v-for="item in KIND_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-input
          v-model="filters.subscriptionId"
          placeholder="订阅号（精确匹配）"
          clearable
          style="width: 260px"
        />
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无账单">
        <el-table-column label="账单号" min-width="230">
          <template #default="{ row }">
            <el-link type="primary" class="mono" @click="openDetail(row.id)">
              {{ shortId(row.id) }}
            </el-link>
            <div class="cell-sub mono">{{ row.merchantId || '-' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="订阅 / 客户" min-width="220">
          <template #default="{ row }">
            <div class="mono">{{ shortId(row.subscriptionId) }}</div>
            <div class="cell-sub mono muted">{{ row.customerId || '-' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="金额" width="130" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.amountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="90">
          <template #default="{ row }">
            {{ invoiceKindLabel(row.kind) }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ invoiceStatusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="账期" min-width="200">
          <template #default="{ row }">
            <span class="time">
              {{ formatTime(row.periodStart) }} ~ {{ formatTime(row.periodEnd) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="到期时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.dueAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="收款" min-width="170">
          <template #default="{ row }">
            <template v-if="row.paidAt">
              <span class="time">{{ formatTime(row.paidAt) }}</span>
              <div v-if="row.paymentOrderId" class="cell-sub">
                <el-link type="primary" class="mono" @click="openPayment(row.paymentOrderId)">
                  {{ shortId(row.paymentOrderId) }}
                </el-link>
              </div>
            </template>
            <span v-else class="muted">未收款</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'OPEN' || row.status === 'DRAFT'"
              link
              type="danger"
              :loading="voidingId === row.id"
              @click="voidRow(row)"
            >
              作废
            </el-button>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">共 {{ total }} 条 · 第 {{ page + 1 }} 页 · 每页 {{ size }} 条</span>
        <el-pagination
          background
          layout="sizes, prev, pager, next"
          :total="total"
          :current-page="page + 1"
          :page-size="size"
          :page-sizes="[10, 20, 50, 100]"
          @current-change="onPageChange"
          @size-change="onSizeChange"
        />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
// 账单列表可读，未收款的账单可作废；商户与客户沿订阅继承（ADR 0040 / 0042）。
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { getInvoiceSummary, listInvoices, voidInvoice } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { Invoice, InvoiceKind, InvoiceSummary, InvoiceSummaryBucket } from '@/api/types'
import { formatAmount, formatTime, shortId, statusClass } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 'DRAFT', label: '草稿' },
  { value: 'OPEN', label: '待支付' },
  { value: 'PAID', label: '已支付' },
  { value: 'VOID', label: '已作废' }
]

/** 账单类型：正账单与升级补差账单分开核对（ADR 0055）。 */
const KIND_OPTIONS = [
  { value: 'PERIOD', label: '账期账单' },
  { value: 'PRORATION', label: '补差账单' }
]

const INVOICE_KIND_LABELS: Record<string, string> = {
  PERIOD: '账期',
  PRORATION: '补差'
}

function invoiceKindLabel(kind?: string | null): string {
  if (!kind) {
    return '-'
  }
  return INVOICE_KIND_LABELS[kind] ?? kind
}

/** 账单语境下 OPEN 是「待支付」，与对账工单的「待处理」不同，这里单独映射。 */
const INVOICE_STATUS_LABELS: Record<string, string> = {
  DRAFT: '草稿',
  OPEN: '待支付',
  PAID: '已支付',
  VOID: '已作废'
}

function invoiceStatusLabel(status?: string | null): string {
  if (!status) {
    return '-'
  }
  return INVOICE_STATUS_LABELS[status] ?? status
}

const router = useRouter()
const route = useRoute()
const filters = reactive({
  status: '',
  kind: '' as InvoiceKind | '',
  subscriptionId: typeof route.query.subscriptionId === 'string' ? route.query.subscriptionId : ''
})
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<Invoice[]>([])
const loading = ref(false)
const voidingId = ref('')
const summary = ref<InvoiceSummary | null>(null)

/** 取某个分桶，缺失时按 0 处理，避免空平台展示成空白。 */
function bucketOf(buckets: InvoiceSummaryBucket[] | undefined, key: string): InvoiceSummaryBucket {
  return buckets?.find((item) => item.key === key) ?? { key, count: 0, amountMinor: 0 }
}

/** 顶部四块数字：全部、待支付、已支付、补差；金额来自服务端聚合，不是当页合计。 */
const summaryCards = computed(() => {
  const current = summary.value
  const open = bucketOf(current?.byStatus, 'OPEN')
  const paid = bucketOf(current?.byStatus, 'PAID')
  const proration = bucketOf(current?.byKind, 'PRORATION')
  return [
    {
      label: '全部账单',
      amountMinor: current?.totalAmountMinor ?? 0,
      count: current?.totalCount ?? 0
    },
    { label: '待支付', amountMinor: open.amountMinor, count: open.count },
    { label: '已支付', amountMinor: paid.amountMinor, count: paid.count },
    { label: '补差账单', amountMinor: proration.amountMinor, count: proration.count }
  ]
})

/** 概览不随状态筛选变化：状态本身就是分桶维度（ADR 0056）。 */
async function loadSummary(): Promise<void> {
  try {
    summary.value = await getInvoiceSummary({
      kind: filters.kind || undefined,
      subscriptionId: filters.subscriptionId.trim() || undefined
    })
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

async function load(): Promise<void> {
  loading.value = true
  try {
    void loadSummary()
    const data = await listInvoices({
      page: page.value,
      size: size.value,
      // 空字符串不传，避免后端按空值过滤
      status: filters.status || undefined,
      kind: filters.kind || undefined,
      subscriptionId: filters.subscriptionId.trim() || undefined
    })
    rows.value = data.items
    total.value = data.total
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function search(): void {
  page.value = 0
  load()
}

function reset(): void {
  filters.status = ''
  filters.kind = ''
  filters.subscriptionId = ''
  page.value = 0
  load()
}

function onPageChange(current: number): void {
  // Element 分页从 1 开始，接口页码从 0 开始
  page.value = current - 1
  load()
}

function onSizeChange(value: number): void {
  size.value = value
  page.value = 0
  load()
}

async function voidRow(row: Invoice): Promise<void> {
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      '作废后该账单退出逾期与扣款，这笔应收不再算数。已在途的支付单需先处理。',
      '作废账单',
      {
        type: 'warning',
        confirmButtonText: '确认作废',
        cancelButtonText: '返回',
        inputPlaceholder: '例如：套餐变更，重新出账',
        inputValidator: (value) =>
          (value !== null && value.trim().length > 0 && value.trim().length <= 200) ||
          '请填写 1–200 字的作废原因'
      }
    )
    reason = result.value.trim()
  } catch {
    return
  }
  voidingId.value = row.id
  try {
    const detail = await voidInvoice(row.id, reason)
    ElMessage.success(`账单已作废：${shortId(detail.id)}`)
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    voidingId.value = ''
  }
}

function openDetail(invoiceId: string): void {
  router.push({ name: 'invoice-detail', params: { invoiceId } })
}

function openPayment(paymentOrderId: string): void {
  router.push({ name: 'payment-detail', params: { id: paymentOrderId } })
}

onMounted(load)
</script>
