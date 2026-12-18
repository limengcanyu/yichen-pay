<template>
  <div>
    <div class="back-link" @click="goBack">
      <el-icon><ArrowLeft /></el-icon>
      返回账单列表
    </div>

    <el-skeleton v-if="loading" :rows="8" animated />
    <el-empty v-else-if="!invoice" description="未找到账单，或无权查看" />
    <template v-else>
      <div class="detail-head">
        <div>
          <h1>
            <span class="mono">{{ invoice.id }}</span>
            <span class="status-pill" :class="statusClass(invoice.status)">
              {{ invoiceStatusLabel(invoice.status) }}
            </span>
          </h1>
          <p class="meta">
            {{ invoice.customerId || '-' }} · 商户 {{ invoice.merchantId || '-' }} ·
            {{ formatAmount(invoice.amountMinor, invoice.currency) }}
          </p>
        </div>
        <div class="page-head-actions">
          <el-button :icon="CopyDocument" @click="copyText(invoice.id)">复制账单号</el-button>
          <el-button :icon="Refresh" @click="load">刷新</el-button>
          <el-button @click="openSubscription">查看订阅</el-button>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">账单信息</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">账单金额</div>
              <div class="value strong">
                {{ formatAmount(invoice.amountMinor, invoice.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">账期</div>
              <div class="value time">
                {{ formatTime(invoice.periodStart) }} ~ {{ formatTime(invoice.periodEnd) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">到期时间</div>
              <div class="value time">{{ formatTime(invoice.dueAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">签发时间</div>
              <div class="value time">{{ formatTime(invoice.issuedAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">收款时间</div>
              <div class="value time">{{ formatTime(invoice.paidAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">关联支付单</div>
              <div class="value">
                <el-link
                  v-if="invoice.paymentOrderId"
                  type="primary"
                  class="mono"
                  @click="openPayment(invoice.paymentOrderId)"
                >
                  {{ shortId(invoice.paymentOrderId) }}
                </el-link>
                <span v-else class="muted">-</span>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">作废原因</div>
              <div class="value">{{ invoice.voidReason || '-' }}</div>
            </div>
            <div class="detail-item">
              <div class="label">创建时间</div>
              <div class="value time">{{ formatTime(invoice.createdAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">最近更新</div>
              <div class="value time">{{ formatTime(invoice.updatedAt) }}</div>
            </div>
          </div>
        </div>

        <div class="section">
          <h3 class="section-title">来源订阅</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">订阅号</div>
              <div class="value">
                <el-link type="primary" class="mono" @click="openSubscription">
                  {{ shortId(invoice.subscription.id) }}
                </el-link>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">套餐</div>
              <div class="value">{{ invoice.subscription.planCode }}</div>
            </div>
            <div class="detail-item">
              <div class="label">订阅状态</div>
              <div class="value">
                <span class="status-pill" :class="statusClass(invoice.subscription.status)">
                  {{ statusLabel(invoice.subscription.status) }}
                </span>
                <span v-if="invoice.subscription.cancelAtPeriodEnd" class="cell-sub">到期取消</span>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">订阅金额</div>
              <div class="value mono">
                {{ formatAmount(invoice.subscription.amountMinor, invoice.subscription.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">当前账期</div>
              <div class="value time">
                {{ formatTime(invoice.subscription.currentPeriodStart) }} ~
                {{ formatTime(invoice.subscription.currentPeriodEnd) }}
              </div>
            </div>
          </div>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">扣款尝试</h3>
          <el-table :data="invoice.chargeAttempts" empty-text="该账单还没有扣款尝试">
            <el-table-column prop="attemptNo" label="#" width="60" />
            <el-table-column label="支付单" min-width="230">
              <template #default="{ row }">
                <el-link type="primary" class="mono" @click="openPayment(row.paymentOrderId)">
                  {{ shortId(row.paymentOrderId) }}
                </el-link>
              </template>
            </el-table-column>
            <el-table-column label="金额" width="130" align="right">
              <template #default="{ row }">
                <span class="mono">{{ formatAmount(row.amountMinor, row.currency) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <span class="status-pill" :class="statusClass(row.status)">
                  {{ statusLabel(row.status) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="渠道" width="100">
              <template #default="{ row }">{{ row.provider || '-' }}</template>
            </el-table-column>
            <el-table-column label="渠道单号" min-width="180">
              <template #default="{ row }">
                <span class="mono muted">{{ row.channelTradeNo || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="失败原因" min-width="240">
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
          <p class="hint">
            按创建时间正序展示该账单的全部尝试；序号与自动阶梯、手动重扣的先后一致。
          </p>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
// 账单详情：账单本体 + 来源订阅摘要 + 该账单全部扣款尝试（ADR 0045）。
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, CopyDocument, Refresh } from '@element-plus/icons-vue'

import { getInvoiceDetail } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { InvoiceOverview } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

/** 账单语境下 OPEN 是「待支付」，与对账工单的「待处理」不同。 */
const INVOICE_STATUS_LABELS: Record<string, string> = {
  DRAFT: '草稿',
  OPEN: '待支付',
  PAID: '已支付',
  VOID: '已作废'
}

function invoiceStatusLabel(status?: string | null): string {
  if (!status) {
    return '-'
  }
  return INVOICE_STATUS_LABELS[status] ?? status
}

const route = useRoute()
const router = useRouter()
const invoice = ref<InvoiceOverview | null>(null)
const loading = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    invoice.value = await getInvoiceDetail(String(route.params.invoiceId))
  } catch (e) {
    invoice.value = null
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function goBack(): void {
  router.push({ name: 'invoices' })
}

function openSubscription(): void {
  if (!invoice.value) {
    return
  }
  router.push({
    name: 'subscription-detail',
    params: { subscriptionId: invoice.value.subscriptionId }
  })
}

function openPayment(paymentOrderId: string): void {
  router.push({ name: 'payment-detail', params: { id: paymentOrderId } })
}

onMounted(load)
</script>
