<template>
  <div>
    <PageHeader title="订阅" description="查看订阅状态、账期与到期取消标记；列表按登录商户切片">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filter-bar">
        <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 150px">
          <el-option
            v-for="item in STATUS_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-input
          v-model="filters.customerId"
          placeholder="客户号（精确匹配）"
          clearable
          style="width: 260px"
        />
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无订阅">
        <el-table-column label="订阅号" min-width="230">
          <template #default="{ row }">
            <span class="mono">{{ shortId(row.id) }}</span>
            <div class="cell-sub mono">{{ row.merchantId || '-' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="客户" min-width="160">
          <template #default="{ row }">
            <span class="mono muted">{{ row.customerId }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="planCode" label="套餐" width="120" />
        <el-table-column label="金额" width="130" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.amountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
            <div v-if="row.cancelAtPeriodEnd" class="cell-sub">到期取消</div>
          </template>
        </el-table-column>
        <el-table-column label="当前账期" min-width="200">
          <template #default="{ row }">
            <span class="time">
              {{ formatTime(row.currentPeriodStart) }} ~ {{ formatTime(row.currentPeriodEnd) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="试用结束" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.trialEnd) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.updatedAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" align="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openInvoices(row.id)">账单</el-button>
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
// 订阅列表只读，商户用户只看本商户数据（ADR 0040）。
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { listSubscriptions } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { Subscription } from '@/api/types'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 'TRIALING', label: '试用中' },
  { value: 'ACTIVE', label: '正常' },
  { value: 'PAST_DUE', label: '逾期' },
  { value: 'CANCELED', label: '已取消' }
]

const router = useRouter()
const filters = reactive({ status: '', customerId: '' })
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<Subscription[]>([])
const loading = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listSubscriptions({
      page: page.value,
      size: size.value,
      // 空字符串不传，避免后端按空值过滤
      status: filters.status || undefined,
      customerId: filters.customerId.trim() || undefined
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
  filters.customerId = ''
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

function openInvoices(subscriptionId: string): void {
  router.push({ name: 'invoices', query: { subscriptionId } })
}

onMounted(load)
</script>
