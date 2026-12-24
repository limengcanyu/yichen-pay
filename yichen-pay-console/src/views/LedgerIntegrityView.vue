<template>
  <div>
    <PageHeader
      title="账本巡检"
      description="窗口内按凭证号逐笔比对单据与凭证，窗口外靠全账试算平衡兜底，并按商户给出待结算净额；只报差异、不自动补账"
    >
      <template #actions>
        <el-select v-model="limit" style="width: 130px" @change="load">
          <el-option
            v-for="item in LIMIT_OPTIONS"
            :key="item"
            :label="`最近 ${item} 条`"
            :value="item"
          />
        </el-select>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="section">
        <div class="section-head">
          <span class="section-title">巡检覆盖与差异</span>
          <span class="cell-sub">扫描条数非 0 才说明巡检真的跑了</span>
        </div>
        <div class="detail-grid">
          <div class="detail-item">
            <div class="label">已巡检支付单</div>
            <div class="value strong">{{ view?.checkedPayments ?? 0 }}</div>
            <div class="cell-sub">状态含成功、部分退款、全额退款</div>
          </div>
          <div class="detail-item">
            <div class="label">已巡检退款单</div>
            <div class="value strong">{{ view?.checkedRefunds ?? 0 }}</div>
            <div class="cell-sub">仅退款成功的单</div>
          </div>
          <div class="detail-item">
            <div class="label">已巡检结算批次</div>
            <div class="value strong">{{ view?.checkedSettlements ?? 0 }}</div>
            <div class="cell-sub">净额大于 0 的已出账批次</div>
          </div>
          <div class="detail-item">
            <div class="label">已巡检凭证</div>
            <div class="value strong">{{ view?.checkedEntries ?? 0 }}</div>
            <div class="cell-sub">孤儿扫描看过的凭证条数</div>
          </div>
          <div class="detail-item">
            <div class="label">差异总数</div>
            <div class="value strong" :class="totalTone">{{ view?.totalFindings ?? 0 }}</div>
            <div class="cell-sub">
              {{ totalTone === 'muted' ? '账本与单据一致' : '需要人工核对' }}
            </div>
          </div>
          <div v-for="bucket in issueBuckets" :key="bucket.issue" class="detail-item">
            <div class="label">{{ issueLabel(bucket.issue) }}</div>
            <div class="value strong" :class="bucket.count > 0 ? issueTone(bucket.issue) : ''">
              {{ bucket.count }}
            </div>
            <div class="cell-sub">{{ issueHint(bucket.issue) }}</div>
          </div>
        </div>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="最近这批单据与凭证都对得上">
        <el-table-column label="单据" min-width="240">
          <template #default="{ row }">
            <div class="id-cell">
              <span class="type-tag">{{ orderTypeLabel(row.orderType) }}</span>
              <!-- 孤儿凭证指向的单据已经不存在，跳详情必然 404，只给文本（ADR 0089 决策 7） -->
              <span
                v-if="row.issue === 'ORPHAN_ENTRY'"
                class="mono muted"
                title="业务单不存在，无法跳转"
              >
                {{ shortId(row.orderId) }}
              </span>
              <el-link
                v-else-if="row.orderType === 'PAYMENT'"
                type="primary"
                class="mono"
                @click="openPayment(row.orderId)"
              >
                {{ shortId(row.orderId) }}
              </el-link>
              <el-link
                v-else-if="row.orderType === 'REFUND'"
                type="primary"
                class="mono"
                @click="openRefund(row.orderId)"
              >
                {{ shortId(row.orderId) }}
              </el-link>
              <!-- 结算批次没有独立详情路由（只有 /settlements 页的抽屉），点过去由运营自己找批次 -->
              <el-link v-else type="primary" class="mono" @click="openSettlements()">
                {{ shortId(row.orderId) }}
              </el-link>
            </div>
            <div class="cell-sub mono">{{ row.orderId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="商户" min-width="180">
          <template #default="{ row }">
            <span class="mono muted">{{ row.merchantId || '-' }}</span>
            <div v-if="row.merchantId" class="cell-sub">
              {{ merchantBalanceLabel(row.merchantId, row.currency) }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="应记金额" width="140" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.expectedAmountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="凭证借方合计" width="160" align="right">
          <template #default="{ row }">
            <span
              class="mono"
              :class="row.actualAmountMinor === row.expectedAmountMinor ? '' : 'text-danger'"
            >
              {{ formatAmount(row.actualAmountMinor, row.currency) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="差异" width="190">
          <template #default="{ row }">
            <span class="status-pill" :class="issuePill(row.issue)">{{
              issueLabel(row.issue)
            }}</span>
            <div v-if="row.detail" class="cell-sub">{{ row.detail }}</div>
            <!-- 重复入账是唯一给出写操作的差异：多余的那张由服务端判定，人只需确认并说明原因（ADR 0130 决策 4） -->
            <el-button
              v-if="row.issue === 'DUPLICATE_ENTRY' && row.redundantEntryNo"
              link
              type="danger"
              class="cell-sub reverse-action"
              :loading="reversingEntryNo === row.redundantEntryNo"
              @click="reverseRedundant(row)"
            >
              红冲 {{ row.redundantEntryNo }}
            </el-button>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.occurredAt) }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">
          共 {{ rows.length }} 条差异 · 单据两条链各扫最近 {{ limit }} 条、孤儿凭证同样
          {{ limit }} 条 ·
          除「重复入账」可一键红冲多余的补账凭证外，其余差异的处置需人工判断，页面不提供写操作
        </span>
      </div>
    </div>
    <div class="panel">
      <div class="section">
        <div class="section-head">
          <span class="section-title">全账试算平衡</span>
          <span class="cell-sub">全表聚合，不受上面「最近 N 条」的窗口限制</span>
        </div>
        <div class="detail-grid">
          <div class="detail-item">
            <div class="label">全表凭证</div>
            <div class="value strong">{{ balance?.checkedEntries ?? 0 }}</div>
            <div class="cell-sub">journal_entry 总条数</div>
          </div>
          <div class="detail-item">
            <div class="label">全表分录</div>
            <div class="value strong">{{ balance?.checkedLines ?? 0 }}</div>
            <div class="cell-sub">journal_line 总条数</div>
          </div>
          <div v-for="total in balanceTotals" :key="total.currency" class="detail-item">
            <div class="label">{{ total.currency }} 借方 / 贷方</div>
            <div class="value strong" :class="total.differenceMinor === 0 ? '' : 'text-danger'">
              {{ formatAmount(total.debitMinor, total.currency) }} /
              {{ formatAmount(total.creditMinor, total.currency) }}
            </div>
            <div class="cell-sub">
              {{
                total.differenceMinor === 0
                  ? '借贷相等'
                  : `差额 ${formatAmount(total.differenceMinor, total.currency)}`
              }}
            </div>
          </div>
          <div class="detail-item">
            <div class="label">不平凭证</div>
            <div class="value strong" :class="imbalancedTone">
              {{ balance?.imbalancedEntries ?? 0 }}
            </div>
            <div class="cell-sub">
              {{ imbalancedTone === 'muted' ? '每张凭证内部借贷相等' : '全表任一处借贷不等' }}
            </div>
          </div>
        </div>
      </div>

      <el-table
        :data="accountRows"
        empty-text="账本还没有任何分录"
        max-height="320"
        class="trial-table"
      >
        <el-table-column label="科目" min-width="180">
          <template #default="{ row }">
            <span class="mono">{{ row.accountCode }}</span>
            <span class="cell-sub" style="margin-left: 8px">{{
              row.accountName ?? '未知科目'
            }}</span>
          </template>
        </el-table-column>
        <el-table-column label="币种" width="90">
          <template #default="{ row }">
            <span class="mono muted">{{ row.currency }}</span>
          </template>
        </el-table-column>
        <el-table-column label="借方合计" width="150" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.debitMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="贷方合计" width="150" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.creditMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="净额（余额）" width="160" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.netMinor, row.currency) }}</span>
          </template>
        </el-table-column>
      </el-table>

      <el-table
        v-if="imbalanceRows.length > 0"
        :data="imbalanceRows"
        class="trial-table imbalance-table"
      >
        <el-table-column label="不平凭证" min-width="240">
          <template #default="{ row }">
            <span class="mono">{{ row.entryNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="币种" width="90">
          <template #default="{ row }">
            <span class="mono muted">{{ row.currency || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="借方合计" width="150" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.debitMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="贷方合计" width="150" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.creditMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="发生时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.occurredAt) }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">
          科目净额就是余额：1101 借减贷为应收未结算、2201 贷减借为应付商户，两者互为相反数属正常 ·
          跨币种不折算，逐币种各自校验
        </span>
      </div>
    </div>
    <div class="panel">
      <div class="section">
        <div class="section-head">
          <span class="section-title">商户待结算净额</span>
          <span class="cell-sub">账本没有商户维度，商户由凭证号反查业务单</span>
        </div>
        <div class="detail-grid">
          <div class="detail-item">
            <div class="label">有账的商户</div>
            <div class="value strong">{{ merchantView?.checkedMerchants ?? 0 }}</div>
            <div class="cell-sub">至少有一张凭证的商户数</div>
          </div>
        </div>
      </div>

      <el-table :data="merchantRows" empty-text="账本还没有可以归属到商户的凭证" max-height="360">
        <el-table-column label="商户" min-width="200">
          <template #default="{ row }">
            <span class="mono">{{ row.merchantId }}</span>
            <div class="cell-sub">{{ row.merchantName ?? '未知商户' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="币种" width="90">
          <template #default="{ row }">
            <span class="mono muted">{{ row.currency }}</span>
          </template>
        </el-table-column>
        <el-table-column label="累计收款" width="150" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.paidMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="累计退款" width="150" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.refundedMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="已出账" width="150" align="right">
          <template #default="{ row }">
            <span class="mono muted">{{ formatAmount(row.settledMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="待结算净额" width="160" align="right">
          <template #default="{ row }">
            <span class="mono strong">{{ formatAmount(row.payableMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="凭证数" width="100" align="right">
          <template #default="{ row }">
            <span class="mono muted">{{ row.entryCount }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">
          净额 = 收款 − 退款 − 已出账；各行净额之和可能小于全表 2201
          净额：业务单被删的孤儿凭证归不了商户，单独由「孤儿凭证」报出 ·
          按净额绝对值倒序，只为排优先级；累计口径，不按区间切
        </span>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
// 账本一致性巡检（ADR 0064）：只读页面，后端按凭证号比对三类差异（ADR 0063）。
// 差异类型的文案与配色留在展示层，后端只给枚举。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import {
  getLedgerIntegrity,
  getLedgerTrialBalance,
  getMerchantBalances,
  reverseLedgerEntry
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type {
  LedgerIntegrityBucket,
  LedgerIntegrityFinding,
  LedgerIntegrityIssue,
  LedgerIntegrityView,
  LedgerTrialBalanceView,
  MerchantBalanceView
} from '@/api/types'
import { formatAmount, formatTime, shortId } from '@/utils/format'

/** 扫描窗口：服务端 limit 上限 1000，这里只给几个够用的档位。 */
const LIMIT_OPTIONS = [100, 200, 500, 1000]

/** 七类差异固定顺序（与后端枚举一致）：前三项是单据侧判定顺序，孤儿、结算差异复核、已红冲与重复入账不参与该顺序，排后面。 */
const ISSUES: LedgerIntegrityIssue[] = [
  'MISSING_ENTRY',
  'UNBALANCED_ENTRY',
  'AMOUNT_MISMATCH',
  'ORPHAN_ENTRY',
  'SETTLED_WITH_DIFFS',
  'REVERSED_ENTRY',
  'DUPLICATE_ENTRY'
]

const ISSUE_META: Record<
  LedgerIntegrityIssue,
  { label: string; hint: string; tone: string; pill: string }
> = {
  MISSING_ENTRY: {
    label: '凭证缺失',
    hint: '钱收了没记账',
    tone: 'text-danger',
    pill: 'is-danger'
  },
  UNBALANCED_ENTRY: {
    label: '借贷不平',
    hint: '凭证本身坏了',
    tone: 'text-danger',
    pill: 'is-danger'
  },
  AMOUNT_MISMATCH: {
    label: '金额不符',
    hint: '记了但记错数',
    tone: 'text-warning',
    pill: 'is-warning'
  },
  ORPHAN_ENTRY: {
    label: '孤儿凭证',
    hint: '钱记了没单据',
    tone: 'text-danger',
    pill: 'is-danger'
  },
  SETTLED_WITH_DIFFS: {
    label: '结算差异',
    hint: '已出账但数没核干净',
    tone: 'text-warning',
    pill: 'is-warning'
  },
  REVERSED_ENTRY: {
    label: '已红冲',
    hint: '补过账又被冲回，账上归零',
    tone: 'text-warning',
    pill: 'is-warning'
  },
  DUPLICATE_ENTRY: {
    label: '重复入账',
    hint: '同一笔钱记了两次',
    tone: 'text-danger',
    pill: 'is-danger'
  }
}

const router = useRouter()
const limit = ref(200)
const loading = ref(false)
const view = ref<LedgerIntegrityView | null>(null)

const balance = ref<LedgerTrialBalanceView | null>(null)

const rows = computed(() => view.value?.findings ?? [])

const balanceTotals = computed(() => balance.value?.totals ?? [])

const accountRows = computed(() => balance.value?.accounts ?? [])

const imbalanceRows = computed(() => balance.value?.imbalances ?? [])

const imbalancedTone = computed(() =>
  (balance.value?.imbalancedEntries ?? 0) > 0 ? 'text-danger' : 'muted'
)

const merchantView = ref<MerchantBalanceView | null>(null)

const merchantRows = computed(() => merchantView.value?.rows ?? [])

/** 商户编码 + 币种 → 净额，供差异行就地显示（ADR 0091 决策 6）。 */
const merchantBalanceIndex = computed(() => {
  const index = new Map<string, number>()
  for (const row of merchantView.value?.rows ?? []) {
    index.set(`${row.merchantId}|${row.currency}`, row.payableMinor)
  }
  return index
})

/** 查不到就显示「-」：0 与「不知道」在运营语境里是两件事，不编造。 */
function merchantBalanceLabel(merchantId: string, currency: string): string {
  const payable = merchantBalanceIndex.value.get(`${merchantId}|${currency}`)
  if (payable === undefined) {
    return '待结算未知'
  }
  return `待结算 ${formatAmount(payable, currency)}`
}

/** 后端固定全量返回三类，这里再兜一次缺失，避免字段漂移时页面空白。 */
const issueBuckets = computed<LedgerIntegrityBucket[]>(() =>
  ISSUES.map(
    (issue) => view.value?.byIssue.find((bucket) => bucket.issue === issue) ?? { issue, count: 0 }
  )
)

const totalTone = computed(() => ((view.value?.totalFindings ?? 0) > 0 ? 'text-danger' : 'muted'))

function issueLabel(issue: string): string {
  return ISSUE_META[issue as LedgerIntegrityIssue]?.label ?? issue
}

function issueHint(issue: string): string {
  return ISSUE_META[issue as LedgerIntegrityIssue]?.hint ?? ''
}

function issueTone(issue: string): string {
  return ISSUE_META[issue as LedgerIntegrityIssue]?.tone ?? ''
}

function issuePill(issue: string): string {
  return ISSUE_META[issue as LedgerIntegrityIssue]?.pill ?? 'is-info'
}

function orderTypeLabel(orderType: string): string {
  if (orderType === 'REFUND') {
    return '退款'
  }
  if (orderType === 'MANUAL') {
    return '补账'
  }
  if (orderType === 'REVERSAL') {
    return '红冲'
  }
  return orderType === 'SETTLEMENT' ? '结算' : '支付'
}

function openPayment(orderId: string): void {
  router.push({ name: 'payment-detail', params: { id: orderId } })
}

/** 退款单详情由 ADR 0065 补上，差异可以直接落到退款本体与它的凭证。 */
function openRefund(orderId: string): void {
  router.push({ name: 'refund-detail', params: { id: orderId } })
}

function openSettlements(): void {
  router.push({ name: 'settlements' })
}

const reversingEntryNo = ref('')

/**
 * 红冲多余的那张人工补账凭证（ADR 0130 决策 4）：自动凭证是渠道回调的事实，人不能冲；
 * 人工补账是在「这笔钱没有自动记账」的错误前提下补的，前提被推翻后它就是多余的那张。
 * 原因必填——冲销不是日常操作，得留下「为什么」。
 */
async function reverseRedundant(row: LedgerIntegrityFinding): Promise<void> {
  const entryNo = row.redundantEntryNo ?? ''
  if (!entryNo) return
  let reason = ''
  try {
    const result = await ElMessageBox.prompt(
      `将红冲多余的人工补账凭证「${entryNo}」（${formatAmount(row.expectedAmountMinor, row.currency)}）：金额与科目照抄后借贷反向，原凭证保留不删。请填写原因。`,
      '红冲多余的补账凭证',
      {
        confirmButtonText: '红冲',
        cancelButtonText: '取消',
        type: 'warning',
        inputPlaceholder: '例如：回调已自动记账，这张补账重复',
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
  reversingEntryNo.value = entryNo
  try {
    const result = await reverseLedgerEntry(entryNo, reason)
    ElMessage.success(`已红冲：${result.entryNo}`)
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    reversingEntryNo.value = ''
  }
}

async function load(): Promise<void> {
  loading.value = true
  try {
    // 试算平衡与商户净额都是全表聚合，与窗口无关，所以同样按 limit 取明细就够了
    const [integrity, trial, merchants] = await Promise.all([
      getLedgerIntegrity(limit.value),
      getLedgerTrialBalance(limit.value),
      getMerchantBalances(limit.value)
    ])
    view.value = integrity
    balance.value = trial
    merchantView.value = merchants
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.trial-table {
  margin-top: 16px;
}

.imbalance-table {
  margin-top: 12px;
}

.reverse-action {
  justify-content: flex-start;
  padding: 0;
  margin-top: 2px;
  font-family: var(--el-font-family-mono, monospace);
  font-size: 12px;
}

.type-tag {
  display: inline-block;
  padding: 1px 6px;
  margin-right: 8px;
  font-size: 12px;
  color: #94a3b8;
  background: rgba(148, 163, 184, 0.12);
  border-radius: 4px;
}
</style>
