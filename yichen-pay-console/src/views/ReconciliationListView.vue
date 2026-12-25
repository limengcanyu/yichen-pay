<template>
  <div>
    <PageHeader title="对账批次" description="查看日终对账结果与差错明细">
      <template #actions>
        <el-button v-if="auth.isAdmin" type="primary" :icon="Plus" @click="openTrigger">
          触发对账
        </el-button>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel trend-panel">
      <div class="section-head trend-head">
        <span class="section-title">近 {{ rangeDays }} 天差异趋势</span>
        <el-radio-group v-model="rangeDays" size="small" @change="loadStats">
          <el-radio-button :value="7">7 天</el-radio-button>
          <el-radio-button :value="30">30 天</el-radio-button>
        </el-radio-group>
      </div>

      <div class="trend-totals">
        <div class="trend-total">
          <span class="trend-total-label">批次</span>
          <span class="trend-total-value">{{ statsTotal.batches }}</span>
          <span class="trend-total-sub">批</span>
        </div>
        <div class="trend-total">
          <span class="trend-total-label">一致</span>
          <span class="trend-total-value is-success">{{ statsTotal.matched }}</span>
          <span class="trend-total-sub">条</span>
        </div>
        <div class="trend-total">
          <span class="trend-total-label">差异</span>
          <span class="trend-total-value is-danger">{{ statsTotal.diff }}</span>
          <span class="trend-total-sub">条</span>
        </div>
        <div class="trend-total">
          <span class="trend-total-label">未处理工单</span>
          <span class="trend-total-value is-warning">{{ statsTotal.openTickets }}</span>
          <span class="trend-total-sub">张</span>
        </div>
      </div>

      <div v-loading="statsLoading" class="trend-chart">
        <div
          v-for="day in statsDays"
          :key="day.date"
          class="trend-col"
          :class="{ 'is-clickable': day.batches > 0 }"
          :title="trendTip(day)"
          @click="drillDay(day)"
        >
          <div class="trend-bars">
            <span
              v-if="diffTotal(day) > 0"
              class="trend-bar is-dirty"
              :style="{ height: barHeight(diffTotal(day)) }"
            >
              <i class="seg is-local" :style="segStyle(day.localOnly, day)"></i>
              <i class="seg is-channel" :style="segStyle(day.channelOnly, day)"></i>
              <i class="seg is-amount" :style="segStyle(day.amountMismatch, day)"></i>
              <i class="seg is-status" :style="segStyle(day.statusMismatch, day)"></i>
            </span>
            <span
              v-else-if="day.batches > 0"
              class="trend-bar is-clean"
              title="跑了对账，无差异"
            ></span>
          </div>
          <span class="trend-day">{{ day.date.slice(5) }}</span>
          <span
            v-if="day.openTickets > 0"
            class="trend-fail"
            :title="`${day.openTickets} 张差异工单未处理`"
          ></span>
        </div>
      </div>

      <div class="trend-foot">
        <span class="trend-legend"><i class="trend-dot is-local"></i>本地多</span>
        <span class="trend-legend"><i class="trend-dot is-channel"></i>渠道多</span>
        <span class="trend-legend"><i class="trend-dot is-amount"></i>金额不符</span>
        <span class="trend-legend"><i class="trend-dot is-status"></i>状态不符</span>
        <span class="trend-legend"><i class="trend-dot is-clean"></i>已对平</span>
        <span class="trend-note">点柱子看当天批次 · 按业务日归日，重跑不会换天</span>
      </div>
    </div>

    <div class="panel">
      <div class="filter-bar">
        <el-input
          v-model="provider"
          placeholder="按渠道筛选，如 stripe"
          clearable
          style="width: 200px"
          @change="applyProvider"
          @clear="applyProvider"
        />
        <el-tag v-if="bizDate" closable type="warning" @close="clearBizDate">
          仅看 {{ bizDate }} 的业务日
        </el-tag>
        <span class="hint">业务日与渠道相乘定位单批 · 清空即回到全部</span>
      </div>
      <el-table v-loading="loading" :data="rows" empty-text="暂无对账批次">
        <el-table-column label="批次号" min-width="220">
          <template #default="{ row }">
            <div class="id-cell">
              <el-link type="primary" class="mono" @click="openDetail(row.id)">{{
                row.id
              }}</el-link>
              <button class="copy-btn" title="复制批次号" @click="copyText(row.id)">
                <el-icon><CopyDocument /></el-icon>
              </button>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="bizDate" label="业务日" width="120" />
        <el-table-column label="渠道" width="100">
          <template #default="{ row }">
            <span class="merchant-chip">{{ row.provider }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="totalCount" label="总笔数" width="90" align="right" />
        <el-table-column prop="matchedCount" label="一致" width="80" align="right" />
        <el-table-column label="差异" width="80" align="right">
          <template #default="{ row }">
            <span :class="row.diffCount > 0 ? 'text-danger' : 'muted'">{{ row.diffCount }}</span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="" width="80" align="right" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row.id)">明细</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">共 {{ total }} 个批次 · 第 {{ page + 1 }} 页 · 每页 {{ size }} 条</span>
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

    <el-dialog v-model="triggerVisible" title="触发对账" width="420px">
      <el-date-picker
        v-model="triggerDate"
        type="date"
        value-format="YYYY-MM-DD"
        placeholder="选择业务日"
        :clearable="false"
        style="width: 100%"
      />
      <p style="margin-top: 10px; font-size: 12px; color: var(--text-muted)">
        同一业务日重复触发会返回已有批次，不会重复计算。
      </p>
      <template #footer>
        <el-button @click="triggerVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="triggering"
          :disabled="!triggerDate"
          @click="submitTrigger"
        >
          确认
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CopyDocument, Plus, Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { getReconciliationDaily, listBatches, triggerReconciliation } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ReconciliationDailyRow, ReconBatch } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { copyText } from '@/utils/clipboard'
import { formatTime, statusClass, statusLabel, todayIso } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const rangeDays = ref(7)
const statsDays = ref<ReconciliationDailyRow[]>([])
const statsLoading = ref(false)
/** 趋势柱点下来的锁定业务日；来自地址栏，刷新与分享都能复现同一视角。 */
const bizDate = ref(typeof route.query.bizDate === 'string' ? route.query.bizDate : '')
/** 渠道筛选（ADR 0082）：等值、可选，与 bizDate 相乘钉死单批；也来自地址栏。 */
const provider = ref(typeof route.query.provider === 'string' ? route.query.provider : '')
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<ReconBatch[]>([])
const loading = ref(false)
const triggerVisible = ref(false)
const triggerDate = ref(todayIso())
const triggering = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listBatches({
      page: page.value,
      size: size.value,
      bizDate: bizDate.value || undefined,
      provider: provider.value.trim() || undefined
    })
    rows.value = data.items
    total.value = data.total
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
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
  router.push({ name: 'reconciliation-detail', params: { batchId: id } })
}

function openTrigger(): void {
  triggerDate.value = todayIso()
  triggerVisible.value = true
}

async function submitTrigger(): Promise<void> {
  // 手动触发对账是平台管理员专属动作（入口按钮已按 isAdmin 隐藏，ADR 0158）
  if (!auth.isAdmin) {
    return
  }
  triggering.value = true
  try {
    const batch = await triggerReconciliation(triggerDate.value)
    ElMessage.success(`批次 ${batch.id} 已完成`)
    triggerVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    triggering.value = false
  }
}

async function loadStats(): Promise<void> {
  statsLoading.value = true
  try {
    const data = await getReconciliationDaily({ from: isoDaysAgo(rangeDays.value - 1) })
    statsDays.value = data.days
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    statsLoading.value = false
  }
}

/** 柱点击锁定该业务日：本页就是对账列表，换 query 不必重挂组件。 */
function drillDay(day: ReconciliationDailyRow): void {
  if (day.batches === 0) {
    return
  }
  bizDate.value = day.date
  page.value = 0
  syncQuery()
  load()
}

function clearBizDate(): void {
  bizDate.value = ''
  page.value = 0
  syncQuery()
  load()
}

/** 换渠道必须回到第 1 页：否则会停在「上一筛选项」的页码上看到空表。 */
function applyProvider(): void {
  provider.value = provider.value.trim()
  page.value = 0
  syncQuery()
  load()
}

function syncQuery(): void {
  const query: Record<string, string> = {}
  if (bizDate.value) {
    query.bizDate = bizDate.value
  }
  if (provider.value.trim()) {
    query.provider = provider.value.trim()
  }
  router.replace({ query })
}

const statsTotal = computed(() =>
  statsDays.value.reduce(
    (acc, day) => ({
      batches: acc.batches + day.batches,
      matched: acc.matched + day.matched,
      diff: acc.diff + diffTotal(day),
      openTickets: acc.openTickets + day.openTickets
    }),
    { batches: 0, matched: 0, diff: 0, openTickets: 0 }
  )
)

function diffTotal(day: ReconciliationDailyRow): number {
  return day.localOnly + day.channelOnly + day.amountMismatch + day.statusMismatch
}

/** 柱高按区间内单日最多差异条数归一；差异为 0 的天不画假柱子。 */
const statsMaxDiff = computed(() => Math.max(1, ...statsDays.value.map((day) => diffTotal(day))))

function barHeight(value: number): string {
  return `${(value / statsMaxDiff.value) * 100}%`
}

/** 四类差异在柱内按当天的占比堆叠，颜色即类型。 */
function segStyle(value: number, day: ReconciliationDailyRow): Record<string, string> {
  const total = diffTotal(day)
  return { height: total > 0 ? `${(value / total) * 100}%` : '0%' }
}

function trendTip(day: ReconciliationDailyRow): string {
  return [
    day.date,
    `${day.batches} 个批次`,
    `一致 ${day.matched} 条`,
    `本地多 ${day.localOnly} · 渠道多 ${day.channelOnly} · 金额不符 ${day.amountMismatch} · 状态不符 ${day.statusMismatch}`,
    `未处理工单 ${day.openTickets} 张`
  ].join('\n')
}

function isoDaysAgo(days: number): string {
  const date = new Date()
  date.setDate(date.getDate() - days)
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

onMounted(() => {
  load()
  loadStats()
})
</script>

<style scoped>
.trend-panel {
  margin-bottom: 16px;
}

.trend-head {
  margin-bottom: 12px;
}

.trend-totals {
  display: flex;
  gap: 32px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--border-subtle);
}

.trend-total {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.trend-total-label {
  font-size: 12px;
  color: var(--text-muted);
}

.trend-total-value {
  font-size: 20px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.trend-total-value.is-success {
  color: var(--success);
}

.trend-total-value.is-danger {
  color: var(--danger);
}

.trend-total-value.is-warning {
  color: var(--warning);
}

.trend-total-sub {
  font-size: 12px;
  color: var(--text-muted);
}

.trend-chart {
  display: flex;
  align-items: flex-end;
  gap: 4px;
  height: 120px;
  padding: 12px 0 0;
}

.trend-col {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  height: 100%;
}

.trend-col.is-clickable {
  cursor: pointer;
}

.trend-col.is-clickable:hover .trend-bar {
  opacity: 0.8;
}

.trend-bars {
  flex: 1;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  width: 100%;
}

.trend-bar {
  display: flex;
  flex-direction: column-reverse;
  width: 10px;
  min-height: 2px;
  border-radius: 2px;
  overflow: hidden;
  transition: opacity 0.15s ease;
}

.trend-bar.is-clean {
  height: 2px;
  background: var(--border-subtle);
}

.trend-bar .seg {
  display: block;
  width: 100%;
}

.seg.is-local,
.trend-dot.is-local {
  background: var(--danger);
}

.seg.is-channel,
.trend-dot.is-channel {
  background: var(--warning);
}

.seg.is-amount,
.trend-dot.is-amount {
  background: #8b5cf6;
}

.seg.is-status,
.trend-dot.is-status {
  background: var(--info, #3b82f6);
}

.trend-dot.is-clean {
  background: var(--border-subtle);
}

.trend-day {
  font-size: 11px;
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}

.trend-fail {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--danger);
}

.trend-foot {
  display: flex;
  align-items: center;
  gap: 14px;
  padding-top: 10px;
  font-size: 12px;
  color: var(--text-muted);
}

.trend-legend {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.trend-dot {
  width: 8px;
  height: 8px;
  border-radius: 2px;
}

.trend-note {
  margin-left: auto;
}
</style>
