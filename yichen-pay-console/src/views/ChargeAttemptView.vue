<template>
  <div>
    <PageHeader title="扣款尝试" description="查看订阅自动扣款的每次尝试与失败原因，必要时手动重扣">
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
            <div class="cell-sub">{{ card.count }} 张账单</div>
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
        <el-input
          v-model="filters.invoiceId"
          placeholder="账单号（精确匹配）"
          clearable
          style="width: 260px"
        />
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无扣款尝试">
        <el-table-column label="支付单" min-width="220">
          <template #default="{ row }">
            <el-link type="primary" class="mono" @click="openPayment(row.paymentOrderId)">
              {{ shortId(row.paymentOrderId) }}
            </el-link>
            <div class="cell-sub mono">{{ row.provider || '-' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="账单 / 订阅" min-width="220">
          <template #default="{ row }">
            <div class="mono">{{ row.invoiceId }}</div>
            <div class="cell-sub mono">
              {{ row.subscriptionId || '-' }}
              <span
                v-if="row.subscriptionStatus"
                class="cell-sub"
                :class="row.subscriptionStatus === 'PAUSED' ? 'text-warning' : 'muted'"
              >
                {{ statusLabel(row.subscriptionStatus) }}
              </span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="客户" min-width="150">
          <template #default="{ row }">
            <span class="mono muted">{{ row.customerId || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="attemptNo" label="序号" width="80" align="right" />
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
          </template>
        </el-table-column>
        <el-table-column label="停滞原因" min-width="150">
          <template #default="{ row }">
            <span :class="stallTone(row.stallReason)">{{ stallLabel(row.stallReason) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="人工结案" width="170">
          <template #default="{ row }">
            <ManualReviewAction
              v-if="row.status === 'PAYING' || row.manualReview"
              :review="row.manualReview"
              target-type="PAYMENT"
              :target-id="row.paymentOrderId"
              @changed="load"
            />
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="失败原因" min-width="220">
          <template #default="{ row }">
            <span :class="row.failureReason ? 'text-danger' : 'muted'">
              {{ row.failureReason || '-' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="160" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'PAYING'"
              link
              type="primary"
              :loading="recoveringId === row.paymentOrderId"
              @click="recoverRow(row)"
            >
              立即回查
            </el-button>
            <el-button
              v-else-if="row.status === 'FAILED' && isAdmin && canRetry(row)"
              link
              type="primary"
              :loading="retryingId === row.paymentOrderId"
              @click="retryRow(row)"
            >
              重扣
            </el-button>
            <el-button
              v-else-if="
                row.status === 'FAILED' && row.stallReason === 'PAUSED' && row.subscriptionId
              "
              link
              type="warning"
              :loading="resumingId === row.subscriptionId"
              @click="resumeRow(row)"
            >
              恢复订阅
            </el-button>
            <el-button
              v-else-if="
                row.status === 'FAILED' &&
                row.stallReason === 'NO_PAYMENT_METHOD' &&
                row.subscriptionId
              "
              link
              type="primary"
              @click="openRebind(row)"
            >
              去绑卡
            </el-button>
            <span
              v-else-if="row.status === 'FAILED' && row.stallReason === 'RETRY_WAIT'"
              class="muted"
            >
              等待重试
            </span>
            <span
              v-else-if="row.status === 'FAILED' && row.stallReason === 'IN_FLIGHT'"
              class="muted"
            >
              扣款在途
            </span>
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
// 扣款尝试按登录商户切片，商户用户只读；手动重扣仅平台管理员可见，订阅暂停或缺支付方式时不给入口
// （ADR 0038 / 0059 / 0060）。结果未知的单给「立即回查」：只读查渠道、不动钱，商户自助（ADR 0116）。
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import ManualReviewAction from '@/components/ManualReviewAction.vue'
import PageHeader from '@/components/PageHeader.vue'
import {
  getChargeAttemptSummary,
  listChargeAttempts,
  recoverChargeAttempt,
  resumeSubscription,
  retryChargeAttempt
} from '@/api/console'
import { errorMessage } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import type { ChargeAttempt, ChargeStallSummary } from '@/api/types'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

/** 停滞原因文案（ADR 0060）：后端只给枚举，翻译与配色在展示层。 */
const STALL_REASONS: Record<string, { label: string; tone: string }> = {
  PAUSED: { label: '订阅已暂停', tone: 'text-warning' },
  IN_FLIGHT: { label: '扣款在途', tone: 'muted' },
  NO_PAYMENT_METHOD: { label: '未绑支付方式', tone: 'text-danger' },
  EXHAUSTED: { label: '阶梯已耗尽', tone: 'text-danger' },
  RETRY_WAIT: { label: '等待重试', tone: 'muted' }
}

/** 概览卡片顺序：先给需要人工推一把的，在途放最后（它在等对账收口，不需要动作）。 */
const SUMMARY_ORDER = ['PAUSED', 'NO_PAYMENT_METHOD', 'EXHAUSTED', 'RETRY_WAIT', 'IN_FLIGHT']

const STATUS_OPTIONS = [
  { value: 'CREATED', label: '待支付' },
  { value: 'PAYING', label: '支付中' },
  { value: 'SUCCEEDED', label: '已成功' },
  { value: 'FAILED', label: '已失败' }
]

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const isAdmin = computed(() => auth.isAdmin)
/** 状态初值来自 URL（ADR 0078）：运营总览的「扣款停滞」带 `status=FAILED` 进来。 */
const filters = reactive({
  status: typeof route.query.status === 'string' ? route.query.status : '',
  invoiceId: ''
})
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<ChargeAttempt[]>([])
const loading = ref(false)
const retryingId = ref('')
const recoveringId = ref('')
const resumingId = ref('')
const summary = ref<ChargeStallSummary | null>(null)

/** 取某个原因的分桶，缺失时按 0 处理，避免空平台展示成空白。 */
function stallBucket(reason: string): { reason: string; invoices: number; amountMinor: number } {
  return (
    summary.value?.buckets.find((item) => item.reason === reason) ?? {
      reason,
      invoices: 0,
      amountMinor: 0
    }
  )
}

/** 顶部数字来自服务端按账单去重的聚合，不是当页合计（ADR 0062）。 */
const summaryCards = computed(() => {
  const current = summary.value
  return [
    {
      label: '全部停滞',
      amountMinor: current?.stalledAmountMinor ?? 0,
      count: current?.stalledInvoices ?? 0
    },
    ...SUMMARY_ORDER.map((reason) => {
      const bucket = stallBucket(reason)
      return {
        label: STALL_REASONS[reason]?.label ?? reason,
        amountMinor: bucket.amountMinor,
        count: bucket.invoices
      }
    })
  ]
})

async function loadSummary(): Promise<void> {
  try {
    summary.value = await getChargeAttemptSummary()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

async function load(): Promise<void> {
  loading.value = true
  void loadSummary()
  try {
    const data = await listChargeAttempts({
      page: page.value,
      size: size.value,
      // 空字符串不传，避免后端按空值过滤
      status: filters.status || undefined,
      invoiceId: filters.invoiceId.trim() || undefined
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
  filters.invoiceId = ''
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

function stallLabel(reason?: string | null): string {
  if (!reason) {
    return '-'
  }
  return STALL_REASONS[reason]?.label ?? reason
}

function stallTone(reason?: string | null): string {
  if (!reason) {
    return 'muted'
  }
  return STALL_REASONS[reason]?.tone ?? 'muted'
}

/**
 * 只给「需要人工推一把」的行留重扣：暂停与缺支付方式后端必然 409，
 * 等待阶梯与在途单则不该绕过任务自己的节奏（ADR 0061）。
 */
function canRetry(row: ChargeAttempt): boolean {
  return (
    row.stallReason !== 'PAUSED' &&
    row.stallReason !== 'NO_PAYMENT_METHOD' &&
    row.stallReason !== 'RETRY_WAIT' &&
    row.stallReason !== 'IN_FLIGHT'
  )
}

/** 暂停冻结的账单：恢复订阅即可让自动扣款接着走（账期顺延，不补账）。 */
async function resumeRow(row: ChargeAttempt): Promise<void> {
  const subscriptionId = row.subscriptionId
  if (!subscriptionId) {
    return
  }
  try {
    await ElMessageBox.confirm(
      '恢复后当前账期按暂停时长整体顺延，不补出暂停期间的账单，扣款任务会重新拾起这张待支付账单。确认恢复？',
      '恢复订阅',
      { type: 'info', confirmButtonText: '确认恢复', cancelButtonText: '返回' }
    )
  } catch {
    return
  }
  resumingId.value = subscriptionId
  try {
    const detail = await resumeSubscription(subscriptionId)
    ElMessage.success(`订阅已恢复，状态：${statusLabel(detail.status)}`)
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    resumingId.value = ''
  }
}

/** 缺支付方式：换卡需要输入 token，去订阅详情页用既有的换卡对话框（ADR 0061）。 */
function openRebind(row: ChargeAttempt): void {
  if (!row.subscriptionId) {
    return
  }
  router.push({
    name: 'subscription-detail',
    params: { subscriptionId: row.subscriptionId },
    query: { rebind: '1' }
  })
}

function openPayment(paymentOrderId: string): void {
  router.push({ name: 'payment-detail', params: { id: paymentOrderId } })
}

/** 手动重扣：后端只允许失败尝试、账单待支付、订阅未取消且有有效支付方式。 */
async function retryRow(row: ChargeAttempt): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '将用订阅当前绑定的支付方式立即再扣一次，不使用自动阶梯的时间窗口。确认继续？',
      '手动重扣',
      { type: 'warning', confirmButtonText: '确认重扣', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  retryingId.value = row.paymentOrderId
  try {
    const result = await retryChargeAttempt(row.paymentOrderId)
    if (result.status === 'SUCCEEDED') {
      ElMessage.success('重扣成功，账单已收妥')
    } else {
      ElMessage.warning(`重扣结果：${statusLabel(result.status)}，请查看新尝试的失败原因`)
    }
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    retryingId.value = ''
  }
}

/** 回查结果文案：后端只给枚举，口径解释放展示层（ADR 0116 决策 5）。 */
const RECOVER_HINTS: Record<
  string,
  { text: string; tone: 'success' | 'warning' | 'error' | 'info' }
> = {
  SUCCEEDED: { text: '渠道已确认扣款成功，账单已收妥', tone: 'success' },
  FAILED: { text: '渠道已确认扣款失败，可用重扣再试', tone: 'warning' },
  STILL_UNKNOWN: { text: '渠道侧暂无定论，单子仍为支付中，稍后再查或等自动任务', tone: 'info' },
  SKIPPED: { text: '该单已不是支付中状态，刷新看看最新结果', tone: 'info' },
  UNRESOLVABLE: { text: '缺支付方式，无法继续回查；先去绑卡再重扣', tone: 'error' }
}

/** 立即回查：只读查渠道，绝不发起扣款，所有登录用户都可用。 */
async function recoverRow(row: ChargeAttempt): Promise<void> {
  recoveringId.value = row.paymentOrderId
  try {
    const result = await recoverChargeAttempt(row.paymentOrderId)
    const hint = RECOVER_HINTS[result.outcome] ?? {
      text: `回查结果：${result.outcome}`,
      tone: 'info' as const
    }
    if (hint.tone === 'success') {
      ElMessage.success(hint.text)
    } else if (hint.tone === 'warning') {
      ElMessage.warning(hint.text)
    } else if (hint.tone === 'error') {
      ElMessage.error(hint.text)
    } else {
      ElMessage.info(hint.text)
    }
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    recoveringId.value = ''
  }
}

onMounted(load)
</script>
