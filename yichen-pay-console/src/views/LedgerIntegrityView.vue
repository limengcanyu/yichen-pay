<template>
  <div>
    <PageHeader
      title="账本巡检"
      description="取最近若干条成功的支付与退款单据，按凭证号比对复式凭证，只报差异、不自动补账"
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
              <el-link v-else type="primary" class="mono" @click="openRefund(row.orderId)">
                {{ shortId(row.orderId) }}
              </el-link>
            </div>
            <div class="cell-sub mono">{{ row.orderId }}</div>
          </template>
        </el-table-column>
        <el-table-column label="商户" min-width="150">
          <template #default="{ row }">
            <span class="mono muted">{{ row.merchantId || '-' }}</span>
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
        <el-table-column label="差异" width="120">
          <template #default="{ row }">
            <span class="status-pill" :class="issuePill(row.issue)">{{
              issueLabel(row.issue)
            }}</span>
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
          {{ limit }} 条 · 补账与改数需人工判断，页面不提供写操作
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
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { getLedgerIntegrity } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { LedgerIntegrityBucket, LedgerIntegrityIssue, LedgerIntegrityView } from '@/api/types'
import { formatAmount, formatTime, shortId } from '@/utils/format'

/** 扫描窗口：服务端 limit 上限 1000，这里只给几个够用的档位。 */
const LIMIT_OPTIONS = [100, 200, 500, 1000]

/** 四类差异固定顺序（与后端枚举一致）：前三项是单据侧判定顺序，孤儿凭证是反向扫描排最后（ADR 0089）。 */
const ISSUES: LedgerIntegrityIssue[] = [
  'MISSING_ENTRY',
  'UNBALANCED_ENTRY',
  'AMOUNT_MISMATCH',
  'ORPHAN_ENTRY'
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
  }
}

const router = useRouter()
const limit = ref(200)
const loading = ref(false)
const view = ref<LedgerIntegrityView | null>(null)

const rows = computed(() => view.value?.findings ?? [])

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
  return orderType === 'REFUND' ? '退款' : '支付'
}

function openPayment(orderId: string): void {
  router.push({ name: 'payment-detail', params: { id: orderId } })
}

/** 退款单详情由 ADR 0065 补上，差异可以直接落到退款本体与它的凭证。 */
function openRefund(orderId: string): void {
  router.push({ name: 'refund-detail', params: { id: orderId } })
}

async function load(): Promise<void> {
  loading.value = true
  try {
    view.value = await getLedgerIntegrity(limit.value)
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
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
