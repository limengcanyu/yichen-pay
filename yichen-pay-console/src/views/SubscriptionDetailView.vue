<template>
  <div>
    <div class="back-link" @click="goBack">
      <el-icon><ArrowLeft /></el-icon>
      返回订阅列表
    </div>

    <el-skeleton v-if="loading" :rows="8" animated />
    <el-empty v-else-if="!subscription" description="未找到订阅，或无权查看" />
    <template v-else>
      <div class="detail-head">
        <div>
          <h1>
            <span class="mono">{{ subscription.id }}</span>
            <span class="status-pill" :class="statusClass(subscription.status)">
              {{ statusLabel(subscription.status) }}
            </span>
            <span v-if="subscription.cancelAtPeriodEnd" class="status-pill is-warning"
              >到期取消</span
            >
          </h1>
          <p class="meta">
            客户 {{ subscription.customerId }} · 商户 {{ subscription.merchantId || '-' }} · 创建于
            {{ formatTime(subscription.createdAt) }}
          </p>
        </div>
        <div class="page-head-actions">
          <el-button :icon="CopyDocument" @click="copyText(subscription.id)">复制订阅号</el-button>
          <el-button :icon="Refresh" @click="load">刷新</el-button>
          <el-button type="primary" @click="openSubscriptionInvoices">查看全部账单</el-button>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">账单概览</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">账单总数</div>
              <div class="value strong">{{ subscription.stats.total }}</div>
            </div>
            <div class="detail-item">
              <div class="label">待支付</div>
              <div class="value strong">{{ subscription.stats.open }}</div>
            </div>
            <div class="detail-item">
              <div class="label">已支付</div>
              <div class="value strong">{{ subscription.stats.paid }}</div>
            </div>
            <div class="detail-item">
              <div class="label">已作废</div>
              <div class="value strong">{{ subscription.stats.voided }}</div>
            </div>
            <div class="detail-item">
              <div class="label">失败扣款</div>
              <div class="value strong">{{ subscription.stats.failedAttempts }}</div>
            </div>
          </div>
        </div>

        <div class="section">
          <h3 class="section-title">订阅信息</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">套餐</div>
              <div class="value">{{ subscription.planCode }}</div>
            </div>
            <div class="detail-item">
              <div class="label">订阅金额</div>
              <div class="value strong">
                {{ formatAmount(subscription.amountMinor, subscription.currency) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">当前账期</div>
              <div class="value time">
                {{ formatTime(subscription.currentPeriodStart) }} ~
                {{ formatTime(subscription.currentPeriodEnd) }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">试用结束</div>
              <div class="value time">{{ formatTime(subscription.trialEnd) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">商户</div>
              <div class="value mono">{{ subscription.merchantId || '-' }}</div>
            </div>
            <div class="detail-item">
              <div class="label">最近更新</div>
              <div class="value time">{{ formatTime(subscription.updatedAt) }}</div>
            </div>
          </div>
        </div>

        <div class="section">
          <h3 class="section-title">支付方式</h3>
          <template v-if="subscription.paymentMethod">
            <div class="detail-grid">
              <div class="detail-item">
                <div class="label">渠道</div>
                <div class="value">{{ subscription.paymentMethod.provider }}</div>
              </div>
              <div class="detail-item">
                <div class="label">卡信息</div>
                <div class="value">
                  {{ subscription.paymentMethod.brand || '卡' }} ****
                  {{ subscription.paymentMethod.last4 || '----' }}
                </div>
              </div>
              <div class="detail-item">
                <div class="label">有效期</div>
                <div class="value">{{ expiry(subscription.paymentMethod) }}</div>
              </div>
              <div class="detail-item">
                <div class="label">状态</div>
                <div class="value">{{ statusLabel(subscription.paymentMethod.status) }}</div>
              </div>
            </div>
          </template>
          <p v-else class="hint">尚未绑定支付方式，自动扣款会跳过该订阅，只能人工收款。</p>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">最近账单</h3>
          <el-table :data="subscription.recentInvoices" empty-text="暂无账单">
            <el-table-column label="账单号" min-width="230">
              <template #default="{ row }">
                <el-link type="primary" class="mono" @click="openInvoice(row.id)">
                  {{ shortId(row.id) }}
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
                  {{ invoiceStatusLabel(row.status) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="账期" min-width="200">
              <template #default="{ row }">
                <span class="time"
                  >{{ formatTime(row.periodStart) }} ~ {{ formatTime(row.periodEnd) }}</span
                >
              </template>
            </el-table-column>
            <el-table-column label="到期时间" min-width="160">
              <template #default="{ row }">
                <span class="time">{{ formatTime(row.dueAt) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="收款" min-width="160">
              <template #default="{ row }">
                <span v-if="row.paidAt" class="time">{{ formatTime(row.paidAt) }}</span>
                <span v-else class="muted">未收款</span>
              </template>
            </el-table-column>
          </el-table>
          <p class="hint">
            仅显示最近 {{ DETAIL_LIMIT }} 张账单，完整列表请用上方的「查看全部账单」。
          </p>
        </div>

        <div class="section">
          <h3 class="section-title">最近扣款尝试</h3>
          <el-table :data="subscription.recentChargeAttempts" empty-text="暂无扣款尝试">
            <el-table-column prop="attemptNo" label="#" width="60" />
            <el-table-column label="支付单" min-width="230">
              <template #default="{ row }">
                <el-link type="primary" class="mono" @click="openPayment(row.paymentOrderId)">
                  {{ shortId(row.paymentOrderId) }}
                </el-link>
                <div class="cell-sub mono">{{ shortId(row.invoiceId) }}</div>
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
            仅显示最近 {{ DETAIL_LIMIT }} 次尝试，按账单查看完整尝试链请进入账单详情。
          </p>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
// 订阅详情：一屏看清订阅状态、支付方式、账单统计与最近账单和扣款尝试（ADR 0045）。
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, CopyDocument, Refresh } from '@element-plus/icons-vue'

import { getSubscriptionDetail } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { PaymentMethodSummary, SubscriptionOverview } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

/** 与后端 `DETAIL_RECENT_LIMIT` 一致，只影响提示文案。 */
const DETAIL_LIMIT = 5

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

function expiry(method: PaymentMethodSummary): string {
  if (!method.expMonth || !method.expYear) {
    return '-'
  }
  return `${String(method.expMonth).padStart(2, '0')}/${method.expYear}`
}

const route = useRoute()
const router = useRouter()
const subscription = ref<SubscriptionOverview | null>(null)
const loading = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    subscription.value = await getSubscriptionDetail(String(route.params.subscriptionId))
  } catch (e) {
    subscription.value = null
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function goBack(): void {
  router.push({ name: 'subscriptions' })
}

function openSubscriptionInvoices(): void {
  router.push({ name: 'invoices', query: { subscriptionId: String(route.params.subscriptionId) } })
}

function openInvoice(invoiceId: string): void {
  router.push({ name: 'invoice-detail', params: { invoiceId } })
}

function openPayment(paymentOrderId: string): void {
  router.push({ name: 'payment-detail', params: { id: paymentOrderId } })
}

onMounted(load)
</script>
