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
            <span
              class="trend-bar is-paid"
              :class="{ 'is-clickable': day.paidCount > 0 }"
              :style="{ height: barHeight(day.paidMinor) }"
              title="点实收柱看当天支付单"
              @click="drillPayments(day)"
            ></span>
            <span
              class="trend-bar is-refunded"
              :class="{ 'is-clickable': day.refundedCount > 0 }"
              :style="{ height: barHeight(day.refundedMinor) }"
              title="点退款柱看当天退款单"
              @click="drillRefunds(day)"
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
        <span class="trend-note"
          >点柱子看当天单据 · 日界与日终对账同一时区；多币种按分直接相加，不折算</span
        >
      </div>
    </div>

    <div v-if="stalled && stalledSummary" class="panel stalled-panel">
      <div class="stalled-line">
        <span class="stalled-title">悬置支付单</span>
        <span class="stalled-note"
          >渠道已受理但超过
          {{ stalledSummary.afterHours }}
          小时没有结果：窗口内等自动回查，超窗口只能去渠道后台核对</span
        >
      </div>
      <div class="stalled-counts">
        <span class="stalled-count">
          <b class="is-wait">{{ stalledSummary.withinWindow }}</b> 张在
          {{ stalledSummary.windowDays }} 天窗口内
        </span>
        <span class="stalled-count">
          <b :class="stalledSummary.parked > 0 ? 'is-danger' : 'is-wait'">{{
            stalledSummary.parked
          }}</b>
          张已超窗口
        </span>
        <span class="stalled-count">
          <b :class="stalledSummary.unreviewed > 0 ? 'is-danger' : 'is-wait'">{{
            stalledSummary.unreviewed
          }}</b>
          张还没人核对（{{ stalledSummary.parked - stalledSummary.unreviewed }} 张已结案）
        </span>
      </div>
    </div>

    <div class="panel">
      <div class="filter-bar">
        <el-tag v-if="range.from || range.to" closable type="warning" @close="clearRange">
          {{ rangeLabel }}
        </el-tag>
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
        <el-switch
          v-model="stalled"
          active-text="仅看悬置"
          inline-prompt
          @change="onStalledChange"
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
        <el-table-column label="人工结案" width="170">
          <template #default="{ row }">
            <ManualReviewAction
              v-if="canReview(row)"
              :review="row.manualReview"
              target-type="PAYMENT"
              :target-id="row.id"
              @changed="load"
            />
            <span v-else class="muted">-</span>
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
        <el-table-column label="" width="140" align="right" fixed="right">
          <template #default="{ row }">
            <el-button v-if="canRecover(row)" link type="primary" @click="confirmRecover(row)"
              >立即回查</el-button
            >
            <el-button v-if="canClose(row)" link type="warning" @click="confirmClose(row)"
              >关单</el-button
            >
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
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CopyDocument, Refresh, Search } from '@element-plus/icons-vue'

import ManualReviewAction from '@/components/ManualReviewAction.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  closePayment,
  getDailyStats,
  getStalledPaymentSummary,
  listPayments,
  recoverPayment
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ConsolePayment, DailyStatRow, StalledPaymentSummary } from '@/api/types'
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

const route = useRoute()
const router = useRouter()
const filters = reactive({ status: '', merchantOrderNo: '' })
/**
 * 日期区间的锁定上下文（ADR 0069），初值来自 URL：趋势柱下钻带过来的一天。
 * 它是上游给的收窄条件而非手工筛选项，所以用标签呈现、关闭即回到全量。
 */
const range = reactive({
  from: typeof route.query.from === 'string' ? route.query.from : '',
  to: typeof route.query.to === 'string' ? route.query.to : ''
})
/** 只看悬置（ADR 0113）：默认关闭，打开才拉摘要——摘要是一次 COUNT，不必每屏都查。 */
const stalled = ref(false)
const stalledSummary = ref<StalledPaymentSummary | null>(null)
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
      merchantOrderNo: filters.merchantOrderNo.trim() || undefined,
      from: range.from || undefined,
      to: range.to || undefined,
      stalled: stalled.value ? true : undefined
    })
    rows.value = data.items
    total.value = data.total
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
  if (stalled.value) {
    await loadStalledSummary()
  }
}

/** 摘要与列表各自一次请求：一个数读失败不该让列表整片变空。 */
async function loadStalledSummary(): Promise<void> {
  try {
    stalledSummary.value = await getStalledPaymentSummary()
  } catch (e) {
    ElMessage.error(errorMessage(e))
    stalledSummary.value = null
  }
}

function onStalledChange(value: boolean | string | number): void {
  if (!value) {
    stalledSummary.value = null
  }
  page.value = 0
  load()
}

function search(): void {
  page.value = 0
  load()
}

function reset(): void {
  filters.status = ''
  filters.merchantOrderNo = ''
  stalled.value = false
  stalledSummary.value = null
  range.from = ''
  range.to = ''
  page.value = 0
  syncQuery()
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

/** 只有未支付的单可关（ADR 0083）：已支付、退款中与终态都不给按钮，避免点了才报 409。 */
function canClose(row: ConsolePayment): boolean {
  return row.status === 'CREATED' || row.status === 'PAYING'
}

/**
 * 回查只对「渠道已受理、本地仍在支付中」的单有意义（ADR 0113）：它只读查渠道，不动钱，
 * 所以比关单更宽松地开放给商户；已收口或已关单的行不再显示。
 */
function canRecover(row: ConsolePayment): boolean {
  return row.status === 'PAYING' && !!row.provider
}

/**
 * 人工结案只对仍停在支付中的行走（ADR 0119）：已有标记的行要给「撤销」入口，
 * 所以即便状态后续变了也保留；已成功的单盖「已核对」没有意义，后端会 409。
 *
 * <p>账单扣款的未知单也在这条跑道上（靠 {@code invoice_id} 与普通悬置互斥），
 * 结案同样不动单据状态，所以不在这里额外区分。</p>
 */
function canReview(row: ConsolePayment): boolean {
  return !!row.manualReview || row.status === 'PAYING'
}

/** 回查结果直说渠道给了什么：查不到就仍是未知，不能暗示已经解决。 */
async function confirmRecover(row: ConsolePayment): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `将向渠道查询支付单 ${shortId(row.id)} 的真实结果。查询只读，不会重新发起扣款。确认回查？`,
      '立即回查',
      { type: 'info', confirmButtonText: '回查', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    const result = await recoverPayment(row.id)
    if (result.outcome === 'SUCCEEDED') {
      ElMessage.success('渠道已收款，支付单与账本已补齐')
    } else if (result.outcome === 'FAILED') {
      ElMessage.warning('渠道判定失败，支付单已置为支付失败')
    } else {
      ElMessage.info(`渠道仍无确定结果（${result.outcome}），单据保持${statusLabel(result.status)}`)
    }
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
  load()
}

/**
 * 关单先撤销渠道侧未支付的意图，再落本地 `CLOSED`；不可撤销时后端返回 409。
 * 失败也刷新一次：409 往往意味着单子已被回调推到成功，列表该显示真实状态。
 */
async function confirmClose(row: ConsolePayment): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `支付单 ${shortId(row.id)} 将先撤销渠道侧未支付的意图，再关闭本地单，之后不能继续支付。确认关闭？`,
      '关闭支付单',
      { type: 'warning', confirmButtonText: '关单', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await closePayment(row.id)
    ElMessage.success('支付单已关闭')
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
  load()
}

/** 把当前的锁定条件写回地址栏，刷新与分享都还能复现同一视角。 */
function syncQuery(): void {
  const query: Record<string, string> = {}
  if (range.from) {
    query.from = range.from
  }
  if (range.to) {
    query.to = range.to
  }
  router.replace({ query })
}

/** 锁定到某一天并重查：本页就是支付列表，换 query 不必重挂组件。 */
function drillPayments(day: DailyStatRow): void {
  if (day.paidCount === 0) {
    return
  }
  range.from = day.date
  range.to = day.date
  page.value = 0
  syncQuery()
  load()
}

/** 退款柱进退款列表：跨页面才用 push，参数与后端同一口径。 */
function drillRefunds(day: DailyStatRow): void {
  if (day.refundedCount === 0) {
    return
  }
  router.push({ name: 'refunds', query: { from: day.date, to: day.date } })
}

function clearRange(): void {
  range.from = ''
  range.to = ''
  page.value = 0
  syncQuery()
  load()
}

/** 单日只显示一天，避免「2026-12-20 ~ 2026-12-20」这种啰嗦写法。 */
const rangeLabel = computed(() => {
  if (range.from && range.to) {
    return range.from === range.to ? `仅看 ${range.from}` : `仅看 ${range.from} ~ ${range.to}`
  }
  return range.from ? `仅看 ${range.from} 起` : `仅看截至 ${range.to}`
})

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
.stalled-panel {
  padding: 14px 18px;
  border-left: 3px solid #f59e0b;
}

.stalled-line {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 10px;
}

.stalled-title {
  font-weight: 600;
  color: #b45309;
}

.stalled-note {
  font-size: 12.5px;
  color: #94a3b8;
}

.stalled-counts {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
  margin-top: 8px;
  font-size: 13px;
  color: #64748b;
}

.stalled-count b {
  margin-right: 4px;
  font-size: 18px;
  font-variant-numeric: tabular-nums;
}

.stalled-count b.is-wait {
  color: #0284c7;
}

.stalled-count b.is-danger {
  color: #dc2626;
}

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

.trend-bar.is-clickable {
  cursor: pointer;
}

.trend-bar.is-clickable:hover {
  filter: brightness(0.92);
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
