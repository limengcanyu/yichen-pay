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
        <el-table-column label="人工结案" width="170">
          <template #default="{ row }">
            <ManualReviewAction
              v-if="row.status === 'PROCESSING' || row.manualReview"
              :review="row.manualReview"
              target-type="REFUND"
              :target-id="row.id"
              @changed="load"
            />
            <span v-else class="muted">-</span>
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
        <el-table-column label="操作" width="120" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'PROCESSING'"
              link
              type="primary"
              :loading="replayingId === row.id"
              @click="replayRow(row)"
            >
              立即重放
            </el-button>
            <span v-else class="muted">-</span>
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
import { CopyDocument, Refresh } from '@element-plus/icons-vue'

import ManualReviewAction from '@/components/ManualReviewAction.vue'
import PageHeader from '@/components/PageHeader.vue'
import { listRefunds, replayRefund } from '@/api/console'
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
/**
 * 状态筛选初值来自 URL（ADR 0115）：总览的「退款卡单」下钻带 `status=PROCESSING`，
 * 与 ChargeAttemptView 同一范式——只作初值，用户改筛选不回写 URL。
 */
const filters = reactive({
  status: typeof route.query.status === 'string' ? route.query.status : ''
})
/**
 * 「只看这一笔支付」的锁定上下文（ADR 0067），初值来自 URL query——
 * 它是上游跳转带过来的收窄条件，不是运营手输的筛选项，所以用 tag 而不是输入框。
 */
const paymentId = ref(typeof route.query.paymentId === 'string' ? route.query.paymentId : '')
/**
 * 日期区间的锁定上下文（ADR 0069），初值同样来自 URL：趋势柱下钻带过来的一天。
 * 与 paymentId 各自独立可关，两者可以同时存在（「这笔支付在这天的退款」）。
 */
const range = reactive({
  from: typeof route.query.from === 'string' ? route.query.from : '',
  to: typeof route.query.to === 'string' ? route.query.to : ''
})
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
      paymentId: paymentId.value || undefined,
      from: range.from || undefined,
      to: range.to || undefined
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

/** 把当前的锁定条件写回地址栏，刷新与分享都还能复现同一视角。 */
function syncQuery(): void {
  const query: Record<string, string> = {}
  if (paymentId.value) {
    query.paymentId = paymentId.value
  }
  if (range.from) {
    query.from = range.from
  }
  if (range.to) {
    query.to = range.to
  }
  router.replace({ query })
}

/** 解除支付单锁定：只清这一个条件，日期区间仍然保留。 */
function clearPayment(): void {
  paymentId.value = ''
  page.value = 0
  syncQuery()
  load()
}

/** 解除日期区间：同上，支付单锁定不受影响。 */
function clearRange(): void {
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

const replayingId = ref('')

/**
 * 手动重放一张处理中的退款（ADR 0117）：按原退款单号调渠道，渠道幂等不会重复退款，
 * 所以对商户开放；终态单点了只会拿到 SKIPPED，因此按钮只出现在 PROCESSING 行。
 */
async function replayRow(row: ConsoleRefund): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `将按原退款单号 ${shortId(row.id)} 再调一次渠道。渠道按退款单号幂等，不会重复退款；` +
        '若渠道仍无定论，单子会继续留在处理中，由后台任务每分钟重试。',
      '重放退款',
      { type: 'warning', confirmButtonText: '重放', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  replayingId.value = row.id
  try {
    const result = await replayRefund(row.id)
    const hint = REPLAY_HINTS[result.outcome] ?? {
      text: `重放结果：${result.outcome}`,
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
    replayingId.value = ''
  }
}

function openRefund(id: string): void {
  router.push({ name: 'refund-detail', params: { id } })
}

function openPayment(paymentOrderId: string): void {
  router.push({ name: 'payment-detail', params: { id: paymentOrderId } })
}

/** 单日只显示一天，避免「2026-12-20 ~ 2026-12-20」这种啰嗦写法。 */
const rangeLabel = computed(() => {
  if (range.from && range.to) {
    return range.from === range.to ? `仅看 ${range.from}` : `仅看 ${range.from} ~ ${range.to}`
  }
  return range.from ? `仅看 ${range.from} 起` : `仅看截至 ${range.to}`
})

/** 四种重放结果各自的人话；STILL_PROCESSING 不等于失败，别让运营以为可以换个方式再退。 */
const REPLAY_HINTS: Record<
  string,
  { text: string; tone: 'success' | 'warning' | 'error' | 'info' }
> = {
  SUCCEEDED: { text: '渠道已退款，账单与凭证已补齐', tone: 'success' },
  FAILED: { text: '渠道明确拒绝退款，退款单已置失败，可查失败原因', tone: 'warning' },
  STILL_PROCESSING: {
    text: '渠道仍无定论，单子继续留在处理中，稍后再试或等自动任务',
    tone: 'info'
  },
  SKIPPED: { text: '该单已不是处理中状态，刷新看看最新结果', tone: 'info' }
}

const emptyText = computed(() => {
  if (paymentId.value) {
    return '这笔支付还没有退款'
  }
  return range.from || range.to ? '这个区间没有退款' : '暂无退款数据'
})

onMounted(load)
</script>
