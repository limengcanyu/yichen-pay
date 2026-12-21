<template>
  <div>
    <PageHeader title="支付单" description="查看支付流水、状态与退款进度">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel trend-panel">
      <div class="section-head trend-head">
        <span class="section-title">近 {{ rangeDays }} 天收付趋势</span>
        <el-radio-group v-model="rangeDays" size="small" @change="loadStats">
          <el-radio-button :value="7">7 天</el-radio-button>
          <el-radio-button :value="30">30 天</el-radio-button>
        </el-radio-group>
      </div>

      <div class="trend-totals">
        <div class="trend-total">
          <span class="trend-total-label">实收</span>
          <span class="trend-total-value is-success">{{
            formatAmount(statsTotal.paidMinor, '元')
          }}</span>
          <span class="trend-total-sub">{{ statsTotal.paidCount }} 笔</span>
        </div>
        <div class="trend-total">
          <span class="trend-total-label">支付失败</span>
          <span class="trend-total-value is-danger">{{ statsTotal.failedCount }}</span>
          <span class="trend-total-sub">笔</span>
        </div>
        <div class="trend-total">
          <span class="trend-total-label">退款</span>
          <span class="trend-total-value is-warning">{{
            formatAmount(statsTotal.refundedMinor, '元')
          }}</span>
          <span class="trend-total-sub">{{ statsTotal.refundedCount }} 笔</span>
        </div>
      </div>

      <div v-loading="statsLoading" class="trend-chart">
        <div v-for="day in statsDays" :key="day.date" class="trend-col" :title="trendTip(day)">
          <div class="trend-bars">
            <span class="trend-bar is-paid" :style="{ height: barHeight(day.paidMinor) }"></span>
            <span
              class="trend-bar is-refunded"
              :style="{ height: barHeight(day.refundedMinor) }"
            ></span>
          </div>
          <span class="trend-day">{{ dayLabel(day.date) }}</span>
          <span
            v-if="day.failedCount > 0"
            class="trend-fail"
            :title="`${day.failedCount} 笔支付失败`"
          ></span>
        </div>
      </div>

      <div class="trend-foot">
        <span class="trend-legend"><i class="trend-dot is-paid"></i>实收</span>
        <span class="trend-legend"><i class="trend-dot is-refunded"></i>退款</span>
        <span class="trend-legend"><i class="trend-dot is-failed"></i>当天有支付失败</span>
        <span class="trend-note">日界与日终对账同一时区；多币种按分直接相加，不折算</span>
      </div>
    </div>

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
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CopyDocument, Refresh, Search } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { getDailyStats, listPayments } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ConsolePayment, DailyStatRow } from '@/api/types'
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
const rangeDays = ref(7)
const statsDays = ref<DailyStatRow[]>([])
const statsLoading = ref(false)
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

const statsTotal = computed(() =>
  statsDays.value.reduce(
    (acc, day) => ({
      paidCount: acc.paidCount + day.paidCount,
      paidMinor: acc.paidMinor + day.paidMinor,
      failedCount: acc.failedCount + day.failedCount,
      refundedCount: acc.refundedCount + day.refundedCount,
      refundedMinor: acc.refundedMinor + day.refundedMinor
    }),
    { paidCount: 0, paidMinor: 0, failedCount: 0, refundedCount: 0, refundedMinor: 0 }
  )
)

/** 柱高按区间内单日最大值归一，0 就是没有柱子，不画基线假数据。 */
const statsMaxMinor = computed(() =>
  Math.max(1, ...statsDays.value.map((day) => Math.max(day.paidMinor, day.refundedMinor)))
)

function barHeight(minor: number): string {
  return `${(minor / statsMaxMinor.value) * 100}%`
}

/** 横轴只显示月-日，年由区间唯一确定。 */
function dayLabel(date: string): string {
  return date.slice(5)
}

function trendTip(day: DailyStatRow): string {
  return [
    day.date,
    `实收 ${formatAmount(day.paidMinor, '元')}（${day.paidCount} 笔）`,
    `支付失败 ${day.failedCount} 笔`,
    `退款 ${formatAmount(day.refundedMinor, '元')}（${day.refundedCount} 笔）`
  ].join('\n')
}

function isoDaysAgo(days: number): string {
  const date = new Date()
  date.setDate(date.getDate() - days)
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

async function loadStats(): Promise<void> {
  statsLoading.value = true
  try {
    const view = await getDailyStats({ from: isoDaysAgo(rangeDays.value - 1), to: isoDaysAgo(0) })
    statsDays.value = view.days
  } catch (e) {
    ElMessage.error(errorMessage(e))
    statsDays.value = []
  } finally {
    statsLoading.value = false
  }
}

onMounted(() => {
  load()
  loadStats()
})
</script>

<style scoped>
.trend-head {
  padding: 16px 18px 0;
}

.trend-totals {
  display: flex;
  flex-wrap: wrap;
  gap: 32px;
  padding: 4px 18px 12px;
}

.trend-total {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.trend-total-label {
  font-size: 12.5px;
  color: #64748b;
}

.trend-total-value {
  font-size: 20px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.trend-total-value.is-success {
  color: #16a34a;
}

.trend-total-value.is-warning {
  color: #d97706;
}

.trend-total-value.is-danger {
  color: #dc2626;
}

.trend-total-sub {
  font-size: 12.5px;
  color: #94a3b8;
}

.trend-chart {
  display: flex;
  align-items: flex-end;
  gap: 6px;
  min-height: 130px;
  padding: 0 18px 4px;
  overflow-x: auto;
  border-bottom: 1px solid #f1f5f9;
}

.trend-col {
  display: flex;
  flex: 1 0 22px;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  min-width: 22px;
  max-width: 64px;
  height: 110px;
  cursor: default;
}

.trend-bars {
  display: flex;
  flex: 1;
  align-items: flex-end;
  justify-content: center;
  gap: 3px;
  width: 100%;
}

.trend-bar {
  width: 45%;
  max-width: 14px;
  border-radius: 3px 3px 0 0;
}

.trend-bar.is-paid {
  background: #34d399;
}

.trend-bar.is-refunded {
  background: #fbbf24;
}

.trend-day {
  font-size: 11px;
  color: #94a3b8;
  font-variant-numeric: tabular-nums;
}

.trend-fail {
  width: 5px;
  height: 5px;
  background: #ef4444;
  border-radius: 50%;
}

.trend-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  padding: 10px 18px;
  font-size: 12.5px;
  color: #64748b;
}

.trend-legend {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.trend-dot {
  width: 8px;
  height: 8px;
  border-radius: 2px;
}

.trend-dot.is-paid {
  background: #34d399;
}

.trend-dot.is-refunded {
  background: #fbbf24;
}

.trend-dot.is-failed {
  background: #ef4444;
  border-radius: 50%;
}

.trend-note {
  margin-left: auto;
  color: #94a3b8;
}
</style>
