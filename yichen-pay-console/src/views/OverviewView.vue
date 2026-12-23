<template>
  <div>
    <PageHeader title="运营总览" description="今天的钱与积压一屏看完，数字与各列表页同一口径">
      <template #actions>
        <span class="muted biz-date">业务日 {{ data?.bizDate || '-' }}</span>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div v-loading="loading" class="overview-grid">
      <section class="panel section stat-card">
        <div class="section-head">
          <h3 class="section-title">今日支付</h3>
          <el-link type="primary" @click="go('payments', todayRange)">支付单</el-link>
        </div>
        <div class="stat-value">{{ formatAmount(data?.payments.succeededAmountMinor) }}</div>
        <div class="stat-line">
          成功 {{ data?.payments.succeeded ?? 0 }} 笔 · 失败 {{ data?.payments.failed ?? 0 }} 笔 ·
          共 {{ data?.payments.total ?? 0 }} 笔
        </div>
      </section>

      <section class="panel section stat-card">
        <div class="section-head">
          <h3 class="section-title">今日退款</h3>
          <el-link type="primary" @click="go('refunds', todayRange)">退款单</el-link>
        </div>
        <div class="stat-value">{{ formatAmount(data?.refunds.succeededAmountMinor) }}</div>
        <div class="stat-line">
          成功 {{ data?.refunds.succeeded ?? 0 }} 笔 · 失败 {{ data?.refunds.failed ?? 0 }} 笔 · 共
          {{ data?.refunds.total ?? 0 }} 笔
        </div>
      </section>

      <section class="panel section stat-card">
        <div class="section-head">
          <h3 class="section-title">对账积压</h3>
          <el-link type="primary" @click="go('reconciliation-tickets', { status: 'OPEN' })">
            差异工单
          </el-link>
        </div>
        <div class="stat-value" :class="reconTone">{{ data?.recon.openTickets ?? 0 }} 张待处理</div>
        <div class="stat-line">{{ reconOldestText }}</div>
      </section>

      <section class="panel section stat-card">
        <div class="section-head">
          <h3 class="section-title">账本巡检</h3>
          <el-link v-if="auth.isAdmin" type="primary" @click="go('ledger-integrity')">
            账本巡检
          </el-link>
        </div>
        <div class="stat-value" :class="ledgerTone">{{ ledgerHeadline }}</div>
        <div class="stat-line">{{ ledgerScanText }}</div>
      </section>

      <section class="panel section stat-card">
        <div class="section-head">
          <h3 class="section-title">Webhook 积压</h3>
          <el-link type="primary" @click="go('webhooks', webhookDrilldown)">投递记录</el-link>
        </div>
        <div class="stat-value" :class="data?.webhook.dead ? 'text-danger' : ''">
          {{ data?.webhook.pending ?? 0 }} 待投递
        </div>
        <div class="stat-line">
          死信
          <span :class="data?.webhook.dead ? 'text-danger' : 'muted'">{{
            data?.webhook.dead ?? 0
          }}</span>
          条 · Webhook 关闭时待投递会持续堆积
        </div>
      </section>

      <section class="panel section stat-card">
        <div class="section-head">
          <h3 class="section-title">扣款停滞</h3>
          <el-link type="primary" @click="go('charge-attempts', { status: 'FAILED' })">
            扣款尝试
          </el-link>
        </div>
        <div class="stat-value">{{ data?.charge.stalledInvoices ?? 0 }} 张账单</div>
        <div class="stat-line">
          {{ formatAmount(data?.charge.stalledAmountMinor) }} 待收 · 一张账单只算一次
        </div>
      </section>

      <section class="panel section stat-card">
        <div class="section-head">
          <h3 class="section-title">悬置未收口</h3>
          <el-link type="primary" @click="go('payments', { stalled: '1' })">支付悬置</el-link>
        </div>
        <div class="stat-value" :class="parkedTone">{{ parkedTotal }} 张</div>
        <div class="stat-line parked-breakdown">
          <span>
            支付
            <el-link type="primary" :underline="false" @click="go('payments', { stalled: '1' })">{{
              unreviewed.payments
            }}</el-link>
          </span>
          <span>
            扣款
            <el-link
              type="primary"
              :underline="false"
              @click="go('charge-attempts', { status: 'PAYING' })"
              >{{ unreviewed.charges }}</el-link
            >
          </span>
          <span>
            退款
            <el-link
              type="primary"
              :underline="false"
              @click="go('refunds', { status: 'PROCESSING' })"
              >{{ unreviewed.refunds }}</el-link
            >
          </span>
        </div>
        <div class="stat-line">
          已超自动回查窗口、还没人工结案；其中已人工结案
          <span :class="unreviewed.reviewed > 0 ? 'text-success' : 'muted'">{{
            unreviewed.reviewed
          }}</span>
          张（结案不动单据状态，可在列表行撤销）
        </div>
        <!-- 人工介入的效果回看（ADR 0118）：次数涨而单据数不涨说明在反复点同一张，
             仍悬置数长期等于单据数说明这类单靠按钮救不了，只能去渠道后台 -->
        <div class="stat-line manual-line">
          <template v-if="manualTotal === 0">
            <span class="manual-label">近 24h 无人工介入</span>
          </template>
          <template v-else>
            <span class="manual-label">近 24h 人工介入</span>
            <span>
              支付 {{ data?.manualActions.paymentRecover.attempts ?? 0 }} 次 · 仍
              {{ data?.manualActions.paymentRecover.stillStuck ?? 0 }}
            </span>
            <span>
              扣款 {{ data?.manualActions.chargeRecover.attempts ?? 0 }} 次 · 仍
              {{ data?.manualActions.chargeRecover.stillStuck ?? 0 }}
            </span>
            <span>
              退款 {{ data?.manualActions.refundReplay.attempts ?? 0 }} 次 · 仍
              {{ data?.manualActions.refundReplay.stillStuck ?? 0 }}
            </span>
          </template>
        </div>
      </section>
    </div>

    <p class="hint">
      「今日」按对账时区的业务日计算，金额只累加成功的单据；各区块点进去就是同一口径的列表页。
    </p>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { getOverview } from '@/api/console'
import type { ConsoleOverview } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { formatAmount } from '@/utils/format'

const router = useRouter()
const auth = useAuthStore()

const data = ref<ConsoleOverview | null>(null)
const loading = ref(false)

const reconTone = computed(() => ((data.value?.recon.openTickets ?? 0) > 0 ? 'text-warning' : ''))

/**
 * 三类悬置里「还没人结案」的部分（ADR 0119）：后端给客观量与已结案量两个数，
 * 相减才是还要人处理几张——结案后数字会降，但客观量不消失，撤销也能立刻回来。
 */
const unreviewed = computed(() => {
  const parked = data.value?.parked
  if (!parked) {
    return { payments: 0, charges: 0, refunds: 0, reviewed: 0 }
  }
  return {
    payments: Math.max(0, parked.payments - (parked.reviewedPayments ?? 0)),
    charges: Math.max(0, parked.charges - (parked.reviewedCharges ?? 0)),
    refunds: Math.max(0, parked.refunds - (parked.reviewedRefunds ?? 0)),
    reviewed:
      (parked.reviewedPayments ?? 0) + (parked.reviewedCharges ?? 0) + (parked.reviewedRefunds ?? 0)
  }
})

/** 「现在还有多少张要人管」：三类未结案之和，三个数本身仍分列展示（ADR 0115）。 */
const parkedTotal = computed(
  () => unreviewed.value.payments + unreviewed.value.charges + unreviewed.value.refunds
)

const parkedTone = computed(() => (parkedTotal.value > 0 ? 'text-warning' : ''))

/** 窗口内三类人工介入的总次数（ADR 0118）：为 0 时整行只说「没动过」，不摆一串 0。 */
const manualTotal = computed(() => {
  const actions = data.value?.manualActions
  if (!actions) {
    return 0
  }
  return (
    actions.paymentRecover.attempts + actions.chargeRecover.attempts + actions.refundReplay.attempts
  )
})
const reconOldestText = computed(() => {
  const seconds = data.value?.recon.oldestOpenSeconds
  if (seconds === null || seconds === undefined) {
    return '当前没有待处理工单'
  }
  if (seconds < 3600) {
    return `最老等待 ${Math.floor(seconds / 60)} 分钟`
  }
  if (seconds < 86400) {
    return `最老等待 ${Math.floor(seconds / 3600)} 小时`
  }
  return `最老等待 ${Math.floor(seconds / 86400)} 天`
})

/** 0 差异且扫过单据才算「对得上」；一条都没扫时不能显示成正常（ADR 0063/0077）。 */
const ledgerTone = computed(() => {
  const ledger = data.value?.ledger
  if (!ledger) {
    return ''
  }
  return ledger.findings > 0 ? 'text-danger' : ''
})

const ledgerHeadline = computed(() => {
  const ledger = data.value?.ledger
  if (!ledger) {
    return '-'
  }
  return ledger.findings > 0 ? `${ledger.findings} 处对不上` : '无差异'
})

const ledgerScanText = computed(() => {
  const ledger = data.value?.ledger
  if (!ledger) {
    return ''
  }
  const scanned = ledger.checkedPayments + ledger.checkedRefunds
  if (scanned === 0) {
    return '最近无单据可巡检'
  }
  return `已巡检支付 ${ledger.checkedPayments} 条、退款 ${ledger.checkedRefunds} 条`
})

const NO_QUERY: Record<string, string> = {}

/** 今日区间：带上具体日期而不是 `today=1`，链接才可复现（ADR 0078）。 */
const todayRange = computed<Record<string, string>>(() => {
  const bizDate = data.value?.bizDate
  if (!bizDate) {
    return NO_QUERY
  }
  return { from: bizDate, to: bizDate }
})

/** 两种积压有优先级：先看还有救的待投递，再没有时才直接跳死信（ADR 0078）。 */
const webhookDrilldown = computed<Record<string, string>>(() => {
  const webhook = data.value?.webhook
  if (!webhook) {
    return NO_QUERY
  }
  if (webhook.pending > 0) {
    return { status: 'PENDING' }
  }
  if (webhook.dead > 0) {
    return { status: 'DEAD' }
  }
  return NO_QUERY
})

/** 下钻只带初始筛选，目标页改筛选不回写 URL（ADR 0078）。 */
function go(name: string, query: Record<string, string> = {}): void {
  router.push({ name, query })
}

async function load(): Promise<void> {
  loading.value = true
  try {
    data.value = await getOverview()
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.overview-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.biz-date {
  margin-right: 12px;
  font-size: 12px;
}

.stat-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.stat-value {
  font-size: 24px;
  font-weight: 650;
  color: var(--el-text-color-primary);
}

.stat-line {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

/* 三类悬置排一行（ADR 0115）：数字各自可点，卡片里不再分三张。 */
.parked-breakdown {
  display: flex;
  gap: 14px;
  align-items: center;
}

.manual-line {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
  font-size: 12px;
}

.manual-label {
  color: var(--el-text-color-secondary);
}

@media (max-width: 1100px) {
  .overview-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .overview-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
