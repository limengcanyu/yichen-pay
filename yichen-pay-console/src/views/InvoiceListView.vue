<template>
  <div>
    <PageHeader title="账单" description="查看账单状态、到期日与收款结果；列表按登录商户切片">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filter-bar">
        <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 140px">
          <el-option
            v-for="item in STATUS_OPTIONS"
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
            <span class="mono">{{ shortId(row.id) }}</span>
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
// 账单列表只读，商户与客户沿订阅继承（ADR 0040）。
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { listInvoices } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { Invoice } from '@/api/types'
import { formatAmount, formatTime, shortId, statusClass } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 'DRAFT', label: '草稿' },
  { value: 'OPEN', label: '待支付' },
  { value: 'PAID', label: '已支付' },
  { value: 'VOID', label: '已作废' }
]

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
  subscriptionId: typeof route.query.subscriptionId === 'string' ? route.query.subscriptionId : ''
})
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<Invoice[]>([])
const loading = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listInvoices({
      page: page.value,
      size: size.value,
      // 空字符串不传，避免后端按空值过滤
      status: filters.status || undefined,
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

function openPayment(paymentOrderId: string): void {
  router.push({ name: 'payment-detail', params: { id: paymentOrderId } })
}

onMounted(load)
</script>
