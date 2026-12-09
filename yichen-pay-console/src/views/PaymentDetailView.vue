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
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, CopyDocument } from '@element-plus/icons-vue'

import { getPayment } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ConsolePayment } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, statusClass, statusLabel } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const payment = ref<ConsolePayment | null>(null)
const loading = ref(false)

const remainingMinor = computed(() => {
  if (!payment.value) {
    return 0
  }
  return Math.max(payment.value.amountMinor - payment.value.refundedMinor, 0)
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

onMounted(load)
</script>
