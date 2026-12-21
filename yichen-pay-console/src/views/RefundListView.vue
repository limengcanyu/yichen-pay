<template>
  <div>
    <PageHeader title="退款单" description="跟踪退款处理进度与渠道结果">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filter-bar">
        <el-tag v-if="paymentId" closable type="primary" :title="paymentId" @close="clearPayment">
          仅看支付单 {{ shortId(paymentId) }}
        </el-tag>
        <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 150px">
          <el-option
            v-for="item in STATUS_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" :empty-text="emptyText">
        <el-table-column label="退款单号" min-width="210">
          <template #default="{ row }">
            <div class="id-cell">
              <el-link type="primary" class="mono" :title="row.id" @click="openRefund(row.id)">
                {{ shortId(row.id) }}
              </el-link>
              <button class="copy-btn" title="复制单号" @click="copyText(row.id)">
                <el-icon><CopyDocument /></el-icon>
              </button>
            </div>
            <div class="cell-sub mono">{{ row.merchantId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="退款金额" min-width="120" align="right">
          <template #default="{ row }">
            <span class="amount">{{ formatAmount(row.amountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="支付单号" min-width="210">
          <template #default="{ row }">
            <el-link
              type="primary"
              class="mono"
              :title="row.paymentOrderId"
              @click="openPayment(row.paymentOrderId)"
            >
              {{ shortId(row.paymentOrderId) }}
            </el-link>
          </template>
        </el-table-column>
        <el-table-column prop="merchantOrderNo" label="商户订单号" min-width="140" />
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="渠道退款号" min-width="190">
          <template #default="{ row }">
            <span class="mono muted">{{ row.channelRefundNo || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="失败原因" min-width="150">
          <template #default="{ row }">
            <span :class="row.failureReason ? 'text-danger' : 'muted'">
              {{ row.failureReason || '-' }}
            </span>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">共 {{ total }} 笔 · 第 {{ page + 1 }} 页 · 每页 {{ size }} 条</span>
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
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CopyDocument, Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { listRefunds } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ConsoleRefund } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 'PROCESSING', label: '处理中' },
  { value: 'SUCCEEDED', label: '成功' },
  { value: 'FAILED', label: '失败' }
]

const route = useRoute()
const router = useRouter()
const filters = reactive({ status: '' })
/**
 * 「只看这一笔支付」的锁定上下文（ADR 0067），初值来自 URL query——
 * 它是上游跳转带过来的收窄条件，不是运营手输的筛选项，所以用 tag 而不是输入框。
 */
const paymentId = ref(typeof route.query.paymentId === 'string' ? route.query.paymentId : '')
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<ConsoleRefund[]>([])
const loading = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listRefunds({
      page: page.value,
      size: size.value,
      status: filters.status || undefined,
      paymentId: paymentId.value || undefined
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
  page.value = 0
  load()
}

/** 解除锁定：清参数、回到全量，并把 query 从地址栏去掉，刷新不会又粘回来。 */
function clearPayment(): void {
  paymentId.value = ''
  page.value = 0
  router.replace({ query: {} })
  load()
}

function onPageChange(current: number): void {
  page.value = current - 1
  load()
}

function onSizeChange(value: number): void {
  size.value = value
  page.value = 0
  load()
}

function openRefund(id: string): void {
  router.push({ name: 'refund-detail', params: { id } })
}

function openPayment(paymentOrderId: string): void {
  router.push({ name: 'payment-detail', params: { id: paymentOrderId } })
}

const emptyText = computed(() => (paymentId.value ? '这笔支付还没有退款' : '暂无退款数据'))

onMounted(load)
</script>
