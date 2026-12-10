<template>
  <div>
    <PageHeader title="支付单" description="查看支付流水、状态与退款进度">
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
          v-model="filters.merchantOrderNo"
          placeholder="搜索商户订单号"
          clearable
          style="width: 240px"
          :prefix-icon="Search"
          @keyup.enter="search"
        />
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无支付数据">
        <el-table-column label="支付单号" min-width="210">
          <template #default="{ row }">
            <div class="id-cell">
              <el-link type="primary" class="mono" :title="row.id" @click="openDetail(row.id)">{{
                shortId(row.id)
              }}</el-link>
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
        <el-table-column label="金额" min-width="120" align="right">
          <template #default="{ row }">
            <span class="amount">{{ formatAmount(row.amountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="merchantOrderNo" label="商户订单号" min-width="140" />
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="渠道" width="90">
          <template #default="{ row }">
            <span class="muted">{{ row.provider || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="已退款" min-width="120" align="right">
          <template #default="{ row }">
            <span :class="row.refundedMinor > 0 ? 'amount' : 'muted'">
              {{ formatAmount(row.refundedMinor, row.currency) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="" width="80" align="right" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row.id)">详情</el-button>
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
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CopyDocument, Refresh, Search } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { listPayments } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ConsolePayment } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 'CREATED', label: '已创建' },
  { value: 'PAYING', label: '支付中' },
  { value: 'SUCCEEDED', label: '支付成功' },
  { value: 'FAILED', label: '支付失败' },
  { value: 'CLOSED', label: '已关闭' },
  { value: 'REFUNDING', label: '退款中' },
  { value: 'PARTIALLY_REFUNDED', label: '部分退款' },
  { value: 'REFUNDED', label: '已退款' }
]

const router = useRouter()
const filters = reactive({ status: '', merchantOrderNo: '' })
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<ConsolePayment[]>([])
const loading = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listPayments({
      page: page.value,
      size: size.value,
      status: filters.status || undefined,
      merchantOrderNo: filters.merchantOrderNo.trim() || undefined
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
  filters.merchantOrderNo = ''
  page.value = 0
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

function openDetail(id: string): void {
  router.push({ name: 'payment-detail', params: { id } })
}

onMounted(load)
</script>
