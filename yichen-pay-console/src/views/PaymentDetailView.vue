<template>
  <div>
    <div class="back-link" @click="goBack">
      <el-icon><ArrowLeft /></el-icon>
      返回支付单列表
    </div>

    <el-skeleton v-if="loading" :rows="8" animated />
    <el-empty v-else-if="!payment" description="未找到支付单" />
    <template v-else>
      <div class="detail-head">
        <div>
          <h1>
            <span class="mono">{{ payment.id }}</span>
            <span class="status-pill" :class="statusClass(payment.status)">
              {{ statusLabel(payment.status) }}
            </span>
          </h1>
          <p class="meta">
            商户 {{ payment.merchantId }} · 创建于 {{ formatTime(payment.createdAt) }}
          </p>
        </div>
        <div class="page-head-actions">
          <el-button :icon="CopyDocument" @click="copyText(payment.id)">复制单号</el-button>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">金额概览</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">支付金额</div>
              <div class="value strong">
                {{ formatAmount(payment.amountMinor, payment.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">累计退款</div>
              <div class="value strong">
                {{ formatAmount(payment.refundedMinor, payment.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">可退余额</div>
              <div class="value strong">
                {{ formatAmount(remainingMinor, payment.currency) }}
              </div>
            </div>
          </div>
        </div>

        <div class="section">
          <h3 class="section-title">交易信息</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">支付单号</div>
              <div class="value mono">{{ payment.id }}</div>
            </div>
            <div class="detail-item">
              <div class="label">商户订单号</div>
              <div class="value mono">{{ payment.merchantOrderNo }}</div>
            </div>
            <div class="detail-item">
              <div class="label">商户</div>
              <div class="value mono">{{ payment.merchantId }}</div>
            </div>
            <div class="detail-item">
              <div class="label">支付渠道</div>
              <div class="value">{{ payment.provider || '-' }}</div>
            </div>
            <div class="detail-item">
              <div class="label">渠道交易号</div>
              <div class="value mono">{{ payment.channelTradeNo || '-' }}</div>
            </div>
            <div class="detail-item">
              <div class="label">状态</div>
              <div class="value">{{ statusLabel(payment.status) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">创建时间</div>
              <div class="value">{{ formatTime(payment.createdAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">最近更新</div>
              <div class="value">{{ formatTime(payment.updatedAt) }}</div>
            </div>
          </div>
        </div>

        <div class="section">
          <h3 class="section-title">退款记录</h3>
          <el-table :data="payment.refunds" :empty-text="refundsEmptyText">
            <el-table-column label="退款单号" min-width="230">
              <template #default="{ row }">
                <el-link type="primary" class="mono" @click="openRefund(row.id)">
                  {{ row.id }}
                </el-link>
              </template>
            </el-table-column>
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
            <el-table-column label="渠道退款号" min-width="200">
              <template #default="{ row }">
                <span class="mono muted">{{ row.channelRefundNo || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="失败原因" min-width="200">
              <template #default="{ row }">
                <span class="muted">{{ row.failureReason || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="创建时间" min-width="160">
              <template #default="{ row }">
                <span class="time">{{ formatTime(row.createdAt) }}</span>
              </template>
            </el-table-column>
          </el-table>
          <p class="muted">
            按创建时间倒序，最多 {{ REFUND_LIMIT }} 条；点退款单号可看该笔退款的凭证。
            <el-link type="primary" @click="openRefundList">在退款列表中查看</el-link>
          </p>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, CopyDocument } from '@element-plus/icons-vue'

// 支付详情：金额概览 + 交易信息 + 本单退款记录（ADR 0066）。
import { getPayment } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { PaymentDetail } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, statusClass, statusLabel } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const payment = ref<PaymentDetail | null>(null)
const loading = ref(false)
/** 与后端 ConsoleQueryRepository.REFUND_DETAIL_LIMIT 对齐，只用于文案（ADR 0066）。 */
const REFUND_LIMIT = 200

const remainingMinor = computed(() => {
  if (!payment.value) {
    return 0
  }
  return Math.max(payment.value.amountMinor - payment.value.refundedMinor, 0)
})

/**
 * 空态分两种：没退过款是常态；累计退款大于 0 却没有行只可能是被上限截断，
 * 提示去退款列表，避免把「被截断」读成「没退过」。
 */
const refundsEmptyText = computed(() => {
  if (!payment.value || payment.value.refundedMinor <= 0) {
    return '这笔支付还没有退款'
  }
  return '退款记录未在详情里展示，请到退款列表按商户查看'
})

async function load(): Promise<void> {
  const id = String(route.params.id)
  loading.value = true
  try {
    payment.value = await getPayment(id)
  } catch (e) {
    payment.value = null
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function goBack(): void {
  router.push({ name: 'payments' })
}

function openRefund(id: string): void {
  router.push({ name: 'refund-detail', params: { id } })
}

/** 回程入口（ADR 0067）：退款列表按 paymentId 收窄到这一笔，超过上限被截断时也能看全。 */
function openRefundList(): void {
  router.push({ name: 'refunds', query: { paymentId: payment.value?.id } })
}

onMounted(load)
</script>
