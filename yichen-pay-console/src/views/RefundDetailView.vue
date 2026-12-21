<template>
  <div>
    <div class="back-link" @click="goBack">
      <el-icon><ArrowLeft /></el-icon>
      返回退款列表
    </div>

    <el-skeleton v-if="loading" :rows="8" animated />
    <el-empty v-else-if="!refund" description="未找到退款单，或无权查看" />
    <template v-else>
      <div class="detail-head">
        <div>
          <h1>
            <span class="mono">{{ refund.id }}</span>
            <span class="status-pill" :class="statusClass(refund.status)">
              {{ statusLabel(refund.status) }}
            </span>
          </h1>
          <p class="meta">
            商户 {{ refund.merchantId }} · {{ formatAmount(refund.amountMinor, refund.currency) }} ·
            {{ formatTime(refund.createdAt) }}
          </p>
        </div>
        <div class="page-head-actions">
          <el-button :icon="CopyDocument" @click="copyText(refund.id)">复制单号</el-button>
          <el-button :icon="Refresh" @click="load">刷新</el-button>
          <el-button @click="openPayment">查看支付单</el-button>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">金额概览</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">退款金额</div>
              <div class="value strong">
                {{ formatAmount(refund.amountMinor, refund.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">来源支付单金额</div>
              <div class="value">
                {{ formatAmount(refund.payment.amountMinor, refund.payment.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">该支付单累计退款</div>
              <div class="value">
                {{ formatAmount(refund.payment.refundedMinor, refund.payment.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">可退余额</div>
              <div class="value">{{ formatAmount(remainingMinor, refund.currency) }}</div>
            </div>
          </div>
        </div>

        <div class="section">
          <h3 class="section-title">退款信息</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">支付单号</div>
              <div class="value">
                <el-link type="primary" class="mono" @click="openPayment">
                  {{ shortId(refund.paymentOrderId) }}
                </el-link>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">商户订单号</div>
              <div class="value mono">{{ refund.merchantOrderNo }}</div>
            </div>
            <div class="detail-item">
              <div class="label">支付渠道</div>
              <div class="value">{{ refund.payment.provider || '-' }}</div>
            </div>
            <div class="detail-item">
              <div class="label">渠道退款号</div>
              <div class="value mono">{{ refund.channelRefundNo || '-' }}</div>
            </div>
            <div class="detail-item">
              <div class="label">失败原因</div>
              <div class="value" :class="refund.failureReason ? 'text-danger' : 'muted'">
                {{ refund.failureReason || '-' }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">创建时间</div>
              <div class="value time">{{ formatTime(refund.createdAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">最近更新</div>
              <div class="value time">{{ formatTime(refund.updatedAt) }}</div>
            </div>
          </div>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">记账凭证</h3>
          <div v-if="refund.ledger" class="detail-grid">
            <div class="detail-item">
              <div class="label">凭证号</div>
              <div class="value mono">{{ refund.ledger.entryNo }}</div>
            </div>
            <div class="detail-item">
              <div class="label">记账时间</div>
              <div class="value time">{{ formatTime(refund.ledger.occurredAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">借方合计</div>
              <div class="value mono">
                {{ formatAmount(refund.ledger.debitMinor, refund.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">贷方合计</div>
              <div class="value mono">
                {{ formatAmount(refund.ledger.creditMinor, refund.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">借贷平衡</div>
              <div class="value">
                <span class="status-pill" :class="ledgerBalanced ? 'is-success' : 'is-danger'">
                  {{ ledgerBalanced ? '平衡' : '不平' }}
                </span>
              </div>
            </div>
          </div>
          <div v-else class="ledger-empty">
            <p :class="statusTone">
              {{ emptyLedgerHint }}
            </p>
            <p class="hint">
              这里只呈现「有没有凭证」，不判定对错：只有退款成功才记账，处理中与失败本来就没有凭证。
              成功单据缺凭证属账本异常，交给账本巡检统一判断。
            </p>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
// 退款详情：本体 + 来源支付单摘要 + 凭证摘要（ADR 0065）。
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, CopyDocument, Refresh } from '@element-plus/icons-vue'

import { getRefundDetail } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { RefundOverview } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const refund = ref<RefundOverview | null>(null)
const loading = ref(false)

const remainingMinor = computed(() => {
  if (!refund.value) {
    return 0
  }
  return Math.max(refund.value.payment.amountMinor - refund.value.payment.refundedMinor, 0)
})

const ledgerBalanced = computed(
  () => refund.value?.ledger?.debitMinor === refund.value?.ledger?.creditMinor
)

/** 成功单据没有凭证才值得怀疑；处理中与失败本来就不入账。 */
const statusTone = computed(() => (refund.value?.status === 'SUCCEEDED' ? 'text-warning' : 'muted'))

const emptyLedgerHint = computed(() => {
  if (!refund.value) {
    return ''
  }
  return refund.value.status === 'SUCCEEDED'
    ? '这笔退款已成功，但没有找到对应凭证，可能是账本漏记。'
    : '这笔退款还没有入账：只有退款成功才会记账。'
})

async function load(): Promise<void> {
  loading.value = true
  try {
    refund.value = await getRefundDetail(String(route.params.id))
  } catch (e) {
    refund.value = null
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function goBack(): void {
  router.push({ name: 'refunds' })
}

function openPayment(): void {
  if (!refund.value) {
    return
  }
  router.push({ name: 'payment-detail', params: { id: refund.value.paymentOrderId } })
}

onMounted(load)
</script>
