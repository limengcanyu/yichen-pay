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
          <el-button v-if="canChangePlan" @click="openChangePlan">换套餐</el-button>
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
            <div v-if="subscription.pendingPlanCode" class="detail-item">
              <div class="label">待生效套餐</div>
              <div class="value">
                <span class="status-pill is-warning">{{ subscription.pendingPlanCode }}</span>
                {{ pendingAmountLabel }}
                <div class="cell-sub time">
                  生效时间 {{ formatTime(subscription.pendingEffectiveAt) }}
                  <el-button
                    link
                    type="danger"
                    :loading="cancellingPlan"
                    @click="cancelPendingPlan"
                  >
                    撤销
                  </el-button>
                </div>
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
              <div class="label">计费周期</div>
              <div class="value">{{ periodLabel }}</div>
            </div>
            <div class="detail-item">
              <div class="label">试用结束</div>
              <div class="value time">{{ formatTime(subscription.trialEnd) }}</div>
            </div>
            <div v-if="subscription.pausedAt" class="detail-item">
              <div class="label">暂停于</div>
              <div class="value time">{{ formatTime(subscription.pausedAt) }}</div>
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

        <div v-if="subscription.status === 'PAUSED'" class="section">
          <el-alert
            type="warning"
            :closable="false"
            title="订阅已暂停：恢复前不会发起扣款，恢复后账期按暂停时长顺延"
          />
        </div>

        <div class="section">
          <div class="section-head">
            <h3 class="section-title">支付方式</h3>
            <el-button size="small" @click="openRebind">
              {{ subscription.paymentMethod ? '换卡' : '绑定支付方式' }}
            </el-button>
          </div>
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

      <!-- 换卡：绑定即替换，token 由渠道侧签发（ADR 0048） -->
      <el-dialog v-model="rebindVisible" title="换卡" width="480px">
        <el-form label-width="96px">
          <el-form-item label="渠道">
            <el-select
              v-model="rebindForm.provider"
              filterable
              allow-create
              default-first-option
              style="width: 100%"
            >
              <el-option label="fake" value="fake" />
              <el-option label="stripe" value="stripe" />
            </el-select>
          </el-form-item>
          <el-form-item label="支付方式 token">
            <el-input
              v-model="rebindForm.token"
              type="password"
              show-password
              placeholder="渠道签发的 token，例如 tok_visa"
            />
          </el-form-item>
          <el-form-item label="卡组织">
            <el-input v-model="rebindForm.brand" placeholder="visa / mastercard" />
          </el-form-item>
          <el-form-item label="后四位">
            <el-input v-model="rebindForm.last4" maxlength="4" placeholder="4242" />
          </el-form-item>
          <el-form-item label="有效期">
            <div class="rebind-expiry">
              <el-input-number
                v-model="rebindForm.expMonth"
                :min="1"
                :max="12"
                controls-position="right"
              />
              <span class="muted">月</span>
              <el-input-number
                v-model="rebindForm.expYear"
                :min="2000"
                :max="2100"
                controls-position="right"
              />
              <span class="muted">年</span>
            </div>
          </el-form-item>
        </el-form>
        <p class="hint">
          绑定成功后旧的支付方式立即失效；平台不接触卡号，token 由渠道 SDK 或渠道后台签发。
        </p>
        <template #footer>
          <el-button @click="rebindVisible = false">取消</el-button>
          <el-button type="primary" :loading="rebinding" @click="submitRebind">确认换卡</el-button>
        </template>
      </el-dialog>

      <!-- 换套餐：试用期立即生效，正常计费中登记到下一账期（ADR 0051） -->
      <el-dialog v-model="changePlanVisible" title="换套餐" width="480px">
        <el-form label-width="96px">
          <el-form-item label="目标套餐">
            <el-select
              v-model="changePlanForm.planId"
              filterable
              placeholder="选择在售套餐"
              style="width: 100%"
            >
              <el-option
                v-for="plan in planOptions"
                :key="plan.id"
                :label="`${plan.code} · ${plan.name}`"
                :value="plan.id"
              />
            </el-select>
          </el-form-item>
        </el-form>
        <el-alert
          v-if="changePlanQuote"
          :type="changePlanQuote.effective === 'NEXT_PERIOD' ? 'info' : 'warning'"
          :closable="false"
          show-icon
        >
          <template #title>
            <template v-if="changePlanQuote.effective === 'NOW'">
              立即生效：{{
                formatAmount(changePlanQuote.currentAmountMinor, changePlanQuote.currency)
              }}
              → {{ formatAmount(changePlanQuote.newAmountMinor, changePlanQuote.currency) }}
              <template v-if="changePlanQuote.prorationAmountMinor > 0">
                ，按剩余时间补差
                {{ formatAmount(changePlanQuote.prorationAmountMinor, changePlanQuote.currency) }}
              </template>
            </template>
            <template v-else-if="changePlanQuote.effective === 'NOW_REFUND'">
              立即生效：{{
                formatAmount(changePlanQuote.currentAmountMinor, changePlanQuote.currency)
              }}
              → {{ formatAmount(changePlanQuote.newAmountMinor, changePlanQuote.currency) }}
              <template v-if="changePlanQuote.refundAmountMinor > 0">
                ，按剩余时间退
                {{ formatAmount(changePlanQuote.refundAmountMinor, changePlanQuote.currency) }}
              </template>
              <template v-else>，剩余时间不足 1 分，不产生退款</template>
            </template>
            <template v-else>
              下一账期生效：{{ formatTime(changePlanQuote.effectiveAt) }} 起按
              {{ formatAmount(changePlanQuote.newAmountMinor, changePlanQuote.currency) }}
              计费，不补差
            </template>
          </template>
        </el-alert>
        <p class="hint">
          试用期内立即生效；正常计费中升级立即生效并补差；降级在当期账单已支付时立即生效并退差价，
          未支付则登记到下一账期。已有账单不重开、不修改金额。
        </p>
        <template #footer>
          <el-button @click="changePlanVisible = false">取消</el-button>
          <el-button type="primary" :loading="changingPlan" @click="submitChangePlan">
            确认换套餐
          </el-button>
        </template>
      </el-dialog>
    </template>
  </div>
</template>

<script setup lang="ts">
// 订阅详情：一屏看清订阅状态、支付方式、账单统计与最近账单和扣款尝试（ADR 0045）。
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, CopyDocument, Refresh } from '@element-plus/icons-vue'

import {
  bindSubscriptionPaymentMethod,
  cancelSubscriptionPlanChange,
  changeSubscriptionPlan,
  getSubscriptionDetail,
  quoteSubscriptionPlanChange,
  listPlans
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type { PaymentMethodSummary, Plan, PlanChangeQuote, SubscriptionOverview } from '@/api/types'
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

/**
 * 计费周期：自然月显示「N 个月（每月 X 日）」，按天显示「N 天」；存量订阅没有快照时给出说明（ADR 0049）。
 */
const periodLabel = computed(() => {
  const detail = subscription.value
  if (!detail || !detail.periodUnit || !detail.periodLength) {
    return '按当前账期长度滚动（存量订阅）'
  }
  if (detail.periodUnit === 'MONTH') {
    const anchor = detail.periodAnchorDay ? `（每月 ${detail.periodAnchorDay} 日）` : ''
    return `${detail.periodLength} 个月${anchor}`
  }
  return `${detail.periodLength} 天`
})
const loading = ref(false)

const rebindVisible = ref(false)
const rebinding = ref(false)
const rebindForm = reactive({
  provider: 'fake',
  token: '',
  brand: 'visa',
  last4: '',
  expMonth: 12,
  expYear: new Date().getFullYear() + 3
})

/** 只有试用中与正常计费可以换套餐；逾期与已取消先收口状态（ADR 0051）。 */
const canChangePlan = computed(() =>
  ['TRIALING', 'ACTIVE'].includes(subscription.value?.status ?? '')
)

const pendingAmountLabel = computed(() => {
  const detail = subscription.value
  if (!detail || detail.pendingAmountMinor == null) {
    return ''
  }
  return formatAmount(detail.pendingAmountMinor, detail.currency)
})

const changePlanVisible = ref(false)
const changingPlan = ref(false)
const planOptions = ref<Plan[]>([])
const changePlanForm = reactive({ planId: '' })
const changePlanQuote = ref<PlanChangeQuote | null>(null)
const quotingPlan = ref(false)
const cancellingPlan = ref(false)

async function openChangePlan(): Promise<void> {
  changePlanForm.planId = ''
  changePlanQuote.value = null
  changePlanVisible.value = true
  try {
    const page = await listPlans({ page: 0, size: 50, status: 'ACTIVE' })
    // 当前套餐不可选：没有任何变化会被后端拒成 400
    planOptions.value = page.items.filter((plan) => plan.code !== subscription.value?.planCode)
  } catch (e) {
    planOptions.value = []
    ElMessage.error(errorMessage(e))
  }
}

async function cancelPendingPlan(): Promise<void> {
  const current = subscription.value
  if (!current) {
    return
  }
  try {
    await ElMessageBox.confirm(
      `撤销待生效的套餐 ${current.pendingPlanCode}？撤销后当前账期结束仍按 ${current.planCode} 续费。`,
      '撤销待生效换套餐',
      { type: 'warning' }
    )
  } catch {
    return
  }
  cancellingPlan.value = true
  try {
    await cancelSubscriptionPlanChange(current.id)
    ElMessage.success('已撤销待生效的换套餐')
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    cancellingPlan.value = false
  }
}

watch(
  () => changePlanForm.planId,
  async (planId) => {
    changePlanQuote.value = null
    const current = subscription.value
    if (!planId || !current) {
      return
    }
    quotingPlan.value = true
    try {
      changePlanQuote.value = await quoteSubscriptionPlanChange(current.id, planId)
    } catch (e) {
      changePlanQuote.value = null
      ElMessage.error(errorMessage(e))
    } finally {
      quotingPlan.value = false
    }
  }
)

async function submitChangePlan(): Promise<void> {
  const current = subscription.value
  if (!current) {
    return
  }
  if (!changePlanForm.planId) {
    ElMessage.error('请选择目标套餐')
    return
  }
  changingPlan.value = true
  try {
    const quote = changePlanQuote.value
    const detail = await changeSubscriptionPlan(current.id, changePlanForm.planId)
    if (detail.pendingPlanCode) {
      ElMessage.success(`已登记换套餐，${formatTime(detail.pendingEffectiveAt)} 生效`)
    } else if (quote?.effective === 'NOW' && quote.prorationAmountMinor > 0) {
      ElMessage.success(
        `已切换到套餐 ${detail.planCode}，补差 ${formatAmount(quote.prorationAmountMinor, quote.currency)} 已出账单`
      )
    } else {
      ElMessage.success(`已切换到套餐 ${detail.planCode}`)
    }
    changePlanVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    changingPlan.value = false
  }
}

function openRebind(): void {
  const method = subscription.value?.paymentMethod
  rebindForm.provider = method?.provider || 'fake'
  rebindForm.token = ''
  rebindForm.brand = method?.brand || 'visa'
  rebindForm.last4 = ''
  rebindForm.expMonth = method?.expMonth || 12
  rebindForm.expYear = method?.expYear || new Date().getFullYear() + 3
  rebindVisible.value = true
}

async function submitRebind(): Promise<void> {
  const current = subscription.value
  if (!current) {
    return
  }
  if (!rebindForm.token.trim()) {
    ElMessage.error('请填写渠道签发的支付方式 token')
    return
  }
  if (!/^\d{4}$/.test(rebindForm.last4)) {
    ElMessage.error('后四位必须是 4 位数字')
    return
  }
  rebinding.value = true
  try {
    const method = await bindSubscriptionPaymentMethod(current.id, {
      provider: rebindForm.provider.trim(),
      token: rebindForm.token.trim(),
      brand: rebindForm.brand.trim(),
      last4: rebindForm.last4,
      expMonth: rebindForm.expMonth,
      expYear: rebindForm.expYear
    })
    ElMessage.success(`支付方式已更新：${method.brand || '卡'} **** ${method.last4 || '----'}`)
    rebindVisible.value = false
    // token 不留在内存的表单里
    rebindForm.token = ''
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    rebinding.value = false
  }
}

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

onMounted(async () => {
  await load()
  // 从扣款尝试页「去绑卡」跳进来时直接开对话框预填，token 仍要人工输入（ADR 0061）
  if (route.query.rebind === '1' && subscription.value) {
    openRebind()
  }
})
</script>
