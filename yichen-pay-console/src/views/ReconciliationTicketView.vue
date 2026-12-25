<template>
  <div>
    <PageHeader title="差异工单" description="跨批次看待处理的对账差异，可勾选当前页批量处理">
      <template #actions>
        <el-button
          v-if="isAdmin"
          type="primary"
          :icon="Check"
          :disabled="selected.length === 0"
          @click="openResolve"
        >
          批量处理{{ selected.length ? ` (${selected.length})` : '' }}
        </el-button>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="section aging-section">
        <div class="detail-grid">
          <div class="detail-item">
            <div class="label">待处理</div>
            <div class="value strong">{{ aging?.openTickets ?? 0 }} 张</div>
            <div class="cell-sub">{{ oldestText }}</div>
          </div>
          <div v-for="card in agingCards" :key="card.bucket" class="detail-item">
            <div class="label">{{ card.label }}</div>
            <div class="value strong">{{ card.tickets }} 张</div>
            <div class="cell-sub">{{ formatAmount(card.amountMinor) }}</div>
          </div>
        </div>
      </div>
      <div class="filter-bar">
        <el-select
          v-model="status"
          placeholder="全部状态"
          clearable
          style="width: 150px"
          @change="reload"
        >
          <el-option label="待处理" value="OPEN" />
          <el-option label="已处理" value="RESOLVED" />
        </el-select>
        <el-select
          v-model="diffType"
          placeholder="全部差异类型"
          clearable
          style="width: 180px"
          @change="reload"
        >
          <el-option
            v-for="item in diffTypes"
            :key="item"
            :label="statusLabel(item)"
            :value="item"
          />
        </el-select>
        <el-input
          v-model="resolvedBy"
          placeholder="按处理人筛选"
          clearable
          style="width: 160px"
          @change="reload"
        />
        <span class="hint">待处理的排在最前 · 只有待处理的能勾选 · 点工单号 / 批次号进详情</span>
      </div>

      <el-table
        v-loading="loading"
        :data="rows"
        row-key="id"
        empty-text="暂无差异工单"
        @selection-change="onSelectionChange"
      >
        <el-table-column type="selection" width="46" :selectable="canSelect" />
        <el-table-column prop="bizDate" label="业务日" width="120" />
        <el-table-column label="工单号" min-width="160">
          <template #default="{ row }">
            <div class="id-cell">
              <el-link type="primary" class="mono" @click="openTicket(row.id)">{{
                shortId(row.id)
              }}</el-link>
              <button class="copy-btn" title="复制工单号" @click="copyText(row.id)">
                <el-icon><CopyDocument /></el-icon>
              </button>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="批次号" min-width="220">
          <template #default="{ row }">
            <el-link type="primary" class="mono" @click="openBatch(row.batchId)">{{
              row.batchId
            }}</el-link>
          </template>
        </el-table-column>
        <el-table-column label="渠道" width="100">
          <template #default="{ row }">
            <span class="merchant-chip">{{ row.provider }}</span>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="80">
          <template #default="{ row }">{{ kindLabel(row.kind) }}</template>
        </el-table-column>
        <el-table-column label="单号" min-width="220">
          <template #default="{ row }">
            <div class="id-cell">
              <span class="mono">{{ row.bizNo }}</span>
              <button class="copy-btn" title="复制单号" @click="copyText(row.bizNo)">
                <el-icon><CopyDocument /></el-icon>
              </button>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="差异类型" width="130">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.diffType)">
              {{ statusLabel(row.diffType) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="本地 / 渠道金额" min-width="180">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.localAmountMinor, row.currency) }}</span>
            <span class="muted"> / </span>
            <span class="mono">{{ formatAmount(row.channelAmountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="工单状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="备注" min-width="140">
          <template #default="{ row }">
            <span v-if="row.remark">{{ row.remark }}</span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="处置" min-width="170">
          <template #default="{ row }">
            <template v-if="row.resolvedBy || row.resolvedAt">
              <div>{{ row.resolvedBy || '未知处理人' }}</div>
              <div class="cell-sub">{{ formatTime(row.resolvedAt) }}</div>
            </template>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">共 {{ total }} 张工单 · 第 {{ page + 1 }} 页 · 每页 {{ size }} 条</span>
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

    <el-dialog v-model="resolveVisible" title="批量处理工单" width="520px">
      <p class="dialog-lead">
        将处理 <strong>{{ selected.length }}</strong> 张工单，统一填一条处理说明。
        已处理过的会跳过，不存在的会单独列出来。
      </p>
      <el-input
        v-model="remark"
        type="textarea"
        :rows="3"
        maxlength="200"
        show-word-limit
        placeholder="必填，例如：渠道账单已核对，本地补单"
      />
      <template #footer>
        <el-button @click="resolveVisible = false">取消</el-button>
        <el-button type="primary" :loading="resolving" @click="submitResolve">确认处理</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Check, CopyDocument, Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { getTicketAging, listTickets, resolveTickets } from '@/api/console'
import { errorMessage } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import type { ReconTicketAgingView, ReconTicketRow } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, statusClass, statusLabel } from '@/utils/format'

/** 差异类型：MATCHED 不会生成工单，所以不在筛选里。 */
const diffTypes = ['LOCAL_ONLY', 'CHANNEL_ONLY', 'AMOUNT_MISMATCH', 'STATUS_MISMATCH']

const route = useRoute()
const router = useRouter()
/**
 * 批量处理工单是平台管理员专属：勾几行一次关掉，等于替商户认可差异，
 * 后端 `POST /api/console/reconciliation/tickets/resolve` 只给 PLATFORM_ADMIN（ADR 0073）。
 * 这个页面对商户开放（单条工单详情仍可看），所以入口按钮要按 isAdmin 收起（ADR 0158）。
 */
const auth = useAuthStore()
const isAdmin = computed(() => auth.isAdmin)
/** 状态初值来自 URL（ADR 0078）：运营总览的「对账积压」带 `status=OPEN` 进来。 */
const status = ref(typeof route.query.status === 'string' ? route.query.status : '')
const diffType = ref('')
const resolvedBy = ref('')
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<ReconTicketRow[]>([])
const loading = ref(false)
const selected = ref<ReconTicketRow[]>([])
const resolveVisible = ref(false)
const resolving = ref(false)
const remark = ref('')
const aging = ref<ReconTicketAgingView | null>(null)

/** 四档文案固定，顺序由服务端给（0 也在），前端只做展示不排序。 */
const AGING_LABELS: Record<string, string> = {
  LT_1D: '不足 1 天',
  D1_3: '1–3 天',
  D3_7: '3–7 天',
  GT_7: '超过 7 天'
}

const agingCards = computed(() =>
  (aging.value?.buckets ?? []).map((item) => ({
    ...item,
    label: AGING_LABELS[item.bucket] ?? item.bucket
  }))
)

/** `oldestOpenSeconds` 为 null 表示没有待处理，不能显示成「0 天」。 */
const oldestText = computed(() => {
  const seconds = aging.value?.oldestOpenSeconds
  if (seconds === null || seconds === undefined) {
    return '当前没有待处理工单'
  }
  if (seconds < 86400) {
    return '最老不足 1 天'
  }
  return `最老等待 ${Math.floor(seconds / 86400)} 天`
})

async function load(): Promise<void> {
  loading.value = true
  try {
    const [data, agingData] = await Promise.all([
      listTickets({
        page: page.value,
        size: size.value,
        status: status.value || undefined,
        diffType: diffType.value || undefined,
        resolvedBy: resolvedBy.value.trim() || undefined
      }),
      getTicketAging()
    ])
    rows.value = data.items
    total.value = data.total
    // 账龄不受列表筛选影响：它是「全部待处理」的积压快照，按状态筛出来的是子集
    aging.value = agingData
    // 翻页 / 换筛选后旧勾选已不在当前页，留着会让人以为选中的是眼前的行
    selected.value = []
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function reload(): void {
  page.value = 0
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

/** 只有待处理的能勾选：已处理再提交只会被跳过，让用户点得动纯属误导。 */
function canSelect(row: ReconTicketRow): boolean {
  return row.status === 'OPEN'
}

function onSelectionChange(rows: ReconTicketRow[]): void {
  selected.value = rows
}

function openResolve(): void {
  remark.value = ''
  resolveVisible.value = true
}

async function submitResolve(): Promise<void> {
  // 与后端 PLATFORM_ADMIN 对齐：按钮已按 isAdmin 收起，这里再挡一层，
  // 否则绕过按钮就是一个只有后端才拦得住的 403（ADR 0158）
  if (!auth.isAdmin) {
    return
  }
  const text = remark.value.trim()
  if (!text) {
    ElMessage.warning('处理说明必填')
    return
  }
  if (text.length > 200) {
    ElMessage.warning('处理说明不能超过 200 字')
    return
  }
  const ids = selected.value.map((row) => row.id)
  if (ids.length === 0) {
    return
  }
  resolving.value = true
  try {
    const result = await resolveTickets(ids, text)
    const parts = [`已处理 ${result.resolved.length} 张`]
    if (result.skipped.length) {
      parts.push(`跳过 ${result.skipped.length} 张（已处理过）`)
    }
    if (result.missing.length) {
      parts.push(`未找到 ${result.missing.length} 张`)
    }
    ElMessage.success(parts.join('，'))
    resolveVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    resolving.value = false
  }
}

function openBatch(batchId: string): void {
  router.push({ name: 'reconciliation-detail', params: { batchId } })
}

function openTicket(ticketId: string): void {
  router.push({ name: 'reconciliation-ticket-detail', params: { ticketId } })
}

/** 工单号是 `RT-<uuid>`，整串放进列里会把表格撑开；列表只给前 8 位，复制拿全号。 */
function shortId(id: string): string {
  const body = id.startsWith('RT-') ? id.slice(3) : id
  return `RT-${body.slice(0, 8)}`
}

function kindLabel(kind: string): string {
  if (kind === 'PAYMENT') {
    return '支付'
  }
  if (kind === 'REFUND') {
    return '退款'
  }
  return kind
}

onMounted(load)
</script>

<style scoped>
.dialog-lead {
  margin: 0 0 12px;
  color: var(--text-muted);
  line-height: 1.6;
}
</style>
