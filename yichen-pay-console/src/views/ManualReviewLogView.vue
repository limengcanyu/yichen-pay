<template>
  <div>
    <PageHeader
      title="人工结案台账"
      description="按结案记录看：谁在什么时候结了什么，结完之后单据到底收敛了没有"
    >
      <template #actions>
        <el-button :icon="Refresh" @click="reload">刷新</el-button>
      </template>
    </PageHeader>

    <div class="summary-bar">
      <div class="summary-item">
        <span class="summary-label">生效结案</span>
        <span class="summary-value">{{ summary.active }}</span>
      </div>
      <div class="summary-item">
        <span class="summary-label">已撤销</span>
        <span class="summary-value">{{ summary.revoked }}</span>
      </div>
      <div class="summary-item">
        <span class="summary-label">结案后仍悬置</span>
        <span class="summary-value warn">{{ summary.activeStuck }}</span>
      </div>
      <div class="summary-item">
        <span class="summary-label">结案后已收敛</span>
        <span class="summary-value ok">{{ summary.activeSettled }}</span>
      </div>
      <!-- 缺口格可点：线下说处理完了、账上没这笔，点一下只看这批（ADR 0122） -->
      <button
        type="button"
        class="summary-item summary-action"
        :class="{ selected: filters.unbooked }"
        @click="toggleUnbooked"
      >
        <span class="summary-label">已了结但账上无凭证</span>
        <span class="summary-value danger">{{ summary.settledUnbooked }}</span>
        <span class="summary-hint">{{ filters.unbooked ? '正在只看这批' : '点击只看这批' }}</span>
      </button>
    </div>

    <div class="panel">
      <div class="filter-bar">
        <el-select
          v-model="filters.targetType"
          placeholder="全部类型"
          clearable
          style="width: 130px"
        >
          <el-option label="支付单" value="PAYMENT" />
          <el-option label="退款单" value="REFUND" />
        </el-select>
        <el-select
          v-model="filters.status"
          placeholder="全部结案状态"
          clearable
          style="width: 150px"
        >
          <el-option label="生效" value="ACTIVE" />
          <el-option label="已撤销" value="REVOKED" />
        </el-select>
        <el-select
          v-model="filters.conclusion"
          placeholder="全部结论"
          clearable
          style="width: 150px"
        >
          <el-option
            v-for="item in CONCLUSION_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-checkbox v-model="filters.unbooked">只看未入账</el-checkbox>
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="还没有人工结案记录">
        <el-table-column label="结案时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
            <div class="cell-sub">{{ daysLabel(row.createdAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="单据" min-width="230">
          <template #default="{ row }">
            <el-tag size="small" :type="row.targetType === 'PAYMENT' ? 'primary' : 'warning'">
              {{ row.targetType === 'PAYMENT' ? '支付单' : '退款单' }}
            </el-tag>
            <el-link
              type="primary"
              class="mono id-link"
              :title="row.targetId"
              @click="openTarget(row.targetType, row.targetId)"
            >
              {{ shortId(row.targetId) }}
            </el-link>
            <div v-if="row.merchantId" class="cell-sub mono">{{ row.merchantId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="结论" width="140">
          <template #default="{ row }">
            <span class="conclusion-pill">{{ conclusionLabel(row.conclusion) }}</span>
            <div v-if="row.stopsRetry" class="cell-sub">
              <el-tag size="small" type="danger" effect="plain">已停自动重放</el-tag>
            </div>
            <div v-else class="cell-sub">
              <el-tag size="small" type="info" effect="plain">参与自动重放</el-tag>
            </div>
            <div v-if="showUnbooked(row)" class="cell-sub">
              <el-tag size="small" type="danger">未入账</el-tag>
            </div>
            <div v-else-if="row.entryReversed" class="cell-sub">
              <el-tag size="small" type="info" effect="plain">已入账（已红冲）</el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="备注" min-width="180">
          <template #default="{ row }">
            <span :class="row.note ? '' : 'muted'">{{ row.note || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作人" width="120">
          <template #default="{ row }">
            <span class="mono">{{ row.actor }}</span>
          </template>
        </el-table-column>
        <el-table-column label="单据现状" min-width="150">
          <template #default="{ row }">
            <div v-if="row.orderStatus" class="order-state">
              <span class="status-pill" :class="statusClass(row.orderStatus)">
                {{ statusLabel(row.orderStatus) }}
              </span>
              <el-tag v-if="row.stillStuck" size="small" type="warning">仍悬置</el-tag>
              <el-tag v-else size="small" type="success">已收敛</el-tag>
            </div>
            <span v-else class="muted">单据已不存在</span>
            <div v-if="row.amountMinor != null" class="cell-sub amount">
              {{ formatAmount(row.amountMinor, row.currency || 'CNY') }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="撤销" min-width="180">
          <template #default="{ row }">
            <template v-if="row.revoked">
              <span class="revoked">{{ formatTime(row.revokedAt) }} · {{ row.revokedBy }}</span>
              <div class="cell-sub">{{ row.revokeReason || '-' }}</div>
            </template>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" align="right">
          <template #default="{ row }">
            <el-button
              v-if="canPostEntry(row)"
              link
              type="danger"
              :loading="postingId === row.id"
              @click="postEntry(row)"
            >
              补账
            </el-button>
            <el-button
              v-if="canReverseEntry(row)"
              link
              type="warning"
              :loading="reversingId === row.id"
              @click="reverseEntry(row)"
            >
              红冲
            </el-button>
            <el-button
              v-if="!row.revoked"
              link
              type="primary"
              :loading="revokingId === row.id"
              @click="revokeRow(row)"
            >
              撤销
            </el-button>
            <span v-if="row.revoked && !canPostEntry(row)" class="muted">-</span>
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
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import {
  getManualReviewLogSummary,
  listManualReviewLog,
  postManualLedgerEntry,
  reverseLedgerEntry,
  revokeManualReview
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ManualReviewLogOverview, ManualReviewLogRow } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

const CONCLUSION_OPTIONS = [
  { value: 'CHANNEL_CONFIRMED', label: '渠道已处理' },
  { value: 'CHANNEL_ABSENT', label: '渠道无此笔' },
  { value: 'MANUAL_SETTLED', label: '线下已结' },
  { value: 'OTHER', label: '其他' }
]

const CONCLUSION_LABELS: Record<string, string> = Object.fromEntries(
  CONCLUSION_OPTIONS.map((item) => [item.value, item.label])
)

const router = useRouter()
const auth = useAuthStore()
/** 补账会真实写入账本凭证，按钮只给平台管理员（ADR 0123）；服务端同样按角色拒绝。 */
const isAdmin = computed(() => auth.isAdmin)
const filters = reactive({
  targetType: '',
  status: '',
  conclusion: '',
  /** 只看「线下已了结但账上无凭证」（ADR 0122）。 */
  unbooked: false
})
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<ManualReviewLogRow[]>([])
const loading = ref(false)
const summary = ref<ManualReviewLogOverview>({
  active: 0,
  revoked: 0,
  activeStuck: 0,
  activeSettled: 0,
  settledUnbooked: 0
})
const revokingId = ref('')
const postingId = ref('')
const reversingId = ref('')

function conclusionLabel(value: string): string {
  return CONCLUSION_LABELS[value] ?? value
}

/** 「线下已结」却没有凭证才是缺口：只有这个结论声称资金已在系统外动过（ADR 0122）。 */
function showUnbooked(row: ManualReviewLogRow): boolean {
  return row.conclusion === 'MANUAL_SETTLED' && !row.hasLedgerEntry
}

/** 只有「线下已结 + 未撤销 + 账上无凭证」才有可补的账；补完缺口消失，按钮自然不见。 */
function canPostEntry(row: ManualReviewLogRow): boolean {
  return isAdmin.value && !row.revoked && showUnbooked(row)
}

/**
 * 只有「人工补的凭证 + 还没被冲过」才给红冲（ADR 0124）。
 * 自动凭证记的是渠道事实，人不能冲——接口层也会 409，这里只是不给出按钮。
 */
function canReverseEntry(row: ManualReviewLogRow): boolean {
  return (
    isAdmin.value &&
    row.hasLedgerEntry &&
    !row.entryReversed &&
    !!row.ledgerEntryNo &&
    row.ledgerEntryNo.startsWith('JE-MANUAL-')
  )
}

/** 「已 N 天」是台账唯一的时间观感：结案 5 分钟仍悬置属正常，5 天就该回头看。 */
function daysLabel(createdAt: string): string {
  const elapsed = Date.now() - new Date(createdAt).getTime()
  const days = Math.floor(elapsed / 86_400_000)
  if (days >= 1) {
    return `已 ${days} 天`
  }
  const hours = Math.floor(elapsed / 3_600_000)
  return hours >= 1 ? `已 ${hours} 小时` : '刚刚'
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listManualReviewLog({
      page: page.value,
      size: size.value,
      targetType: filters.targetType || undefined,
      status: filters.status || undefined,
      conclusion: filters.conclusion || undefined,
      unbooked: filters.unbooked || undefined
    })
    rows.value = data.items
    total.value = data.total
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

async function loadSummary(): Promise<void> {
  try {
    summary.value = await getManualReviewLogSummary()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

function reload(): void {
  load()
  loadSummary()
}

function search(): void {
  page.value = 0
  load()
}

function reset(): void {
  filters.targetType = ''
  filters.status = ''
  filters.conclusion = ''
  filters.unbooked = false
  page.value = 0
  load()
}

function toggleUnbooked(): void {
  filters.unbooked = !filters.unbooked
  page.value = 0
  load()
}

function onPageChange(next: number): void {
  page.value = next - 1
  load()
}

function onSizeChange(next: number): void {
  size.value = next
  page.value = 0
  load()
}

function openTarget(targetType: string, targetId: string): void {
  router.push(
    targetType === 'PAYMENT'
      ? { name: 'payment-detail', params: { id: targetId } }
      : { name: 'refund-detail', params: { id: targetId } }
  )
}

/** 补账：确认框把「要写什么凭证」讲清楚，用户点之前就知道会落到哪两个科目。 */
async function postEntry(row: ManualReviewLogRow): Promise<void> {
  // 补记账凭证会真实写入账本，后端只给平台管理员（ADR 0123）；入口已按 isAdmin 隐藏，
  // 这里再挡一层，否则绕过按钮就是一个 403（ADR 0158）
  if (!auth.isAdmin) {
    return
  }
  const side =
    row.targetType === 'PAYMENT'
      ? '借 1101 渠道应收 / 贷 2201 商户待结算'
      : '借 2201 商户待结算 / 贷 1101 渠道应收'
  const amount = formatAmount(row.amountMinor ?? 0, row.currency || 'CNY')
  try {
    await ElMessageBox.confirm(
      `将为这张单据补记凭证「JE-MANUAL-${row.targetId}」：${amount}，${side}。金额与科目照抄单据，不可修改。`,
      '补记账凭证',
      { confirmButtonText: '补账', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  postingId.value = row.id
  try {
    const result = await postManualLedgerEntry(row.id)
    ElMessage.success(`已补账：${result.entryNo}`)
    reload()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    postingId.value = ''
  }
}

/**
 * 红冲：补错了不用删库，追加一张方向相反的凭证（ADR 0124）。
 * 原因必填——这是唯一需要人说话的字段，冲销不是日常操作。
 */
async function reverseEntry(row: ManualReviewLogRow): Promise<void> {
  // 红冲同样动账本，与补账同档只给平台管理员（ADR 0124、ADR 0158）
  if (!auth.isAdmin) {
    return
  }
  const entryNo = row.ledgerEntryNo ?? ''
  const amount = formatAmount(row.amountMinor ?? 0, row.currency || 'CNY')
  let reason = ''
  try {
    const result = await ElMessageBox.prompt(
      `将红冲凭证「${entryNo}」（${amount}）：金额与科目照抄后借贷反向，原凭证保留不删。请填写原因。`,
      '红冲补账凭证',
      {
        confirmButtonText: '红冲',
        cancelButtonText: '取消',
        type: 'warning',
        inputPlaceholder: '例如：金额记错了单',
        inputValidator: (value: string) => {
          const trimmed = (value || '').trim()
          if (!trimmed) return '必须填写原因'
          return trimmed.length > 200 ? '原因不能超过 200 字' : true
        }
      }
    )
    reason = (result.value || '').trim()
  } catch {
    return
  }
  reversingId.value = row.id
  try {
    const result = await reverseLedgerEntry(entryNo, reason)
    ElMessage.success(`已红冲：${result.entryNo}`)
    reload()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    reversingId.value = ''
  }
}

async function revokeRow(row: ManualReviewLogRow): Promise<void> {
  let reason = ''
  try {
    const result = await ElMessageBox.prompt(
      '撤销后这张单会立刻回到未结案口径与告警',
      '撤销人工结案',
      {
        confirmButtonText: '撤销',
        cancelButtonText: '取消',
        inputPlaceholder: '写清为什么撤销（1–512 字）',
        inputValidator: (value: string) => {
          if (!value || !value.trim()) {
            return '撤销原因必填'
          }
          return value.trim().length <= 512 || '撤销原因最多 512 字'
        }
      }
    )
    reason = result.value.trim()
  } catch {
    return
  }
  revokingId.value = row.id
  try {
    await revokeManualReview(row.id, reason)
    ElMessage.success('已撤销，这张单重新进入待处理')
    reload()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    revokingId.value = ''
  }
}

onMounted(reload)
</script>

<style scoped>
.summary-bar {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 16px;
}

.summary-action {
  text-align: left;
  font: inherit;
  cursor: pointer;
}

.summary-action:hover {
  border-color: var(--el-color-danger-light-5);
}

.summary-action.selected {
  border-color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}

.summary-hint {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

.summary-value.danger {
  color: var(--el-color-danger);
}

.summary-item {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-blank);
}

.summary-label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.summary-value {
  font-size: 22px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.summary-value.warn {
  color: var(--el-color-warning);
}

.summary-value.ok {
  color: var(--el-color-success);
}

.id-link {
  margin-left: 8px;
}

.order-state {
  display: flex;
  align-items: center;
  gap: 8px;
}

.conclusion-pill {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 10px;
  background: var(--el-fill-color-light);
  font-size: 12px;
}

.revoked {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.cell-sub {
  margin-top: 2px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.amount {
  font-variant-numeric: tabular-nums;
}
</style>
