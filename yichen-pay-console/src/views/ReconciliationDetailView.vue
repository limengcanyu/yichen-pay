<template>
  <div>
    <div class="back-link" @click="goBack">
      <el-icon><ArrowLeft /></el-icon>
      返回对账批次
    </div>

    <el-skeleton v-if="loading" :rows="8" animated />
    <el-empty v-else-if="!detail" description="未找到对账批次" />
    <template v-else>
      <div class="detail-head">
        <div>
          <h1>
            <span class="mono">{{ detail.batch.id }}</span>
            <span class="status-pill" :class="statusClass(detail.batch.status)">
              {{ statusLabel(detail.batch.status) }}
            </span>
          </h1>
          <p class="meta">
            业务日 {{ detail.batch.bizDate }} · 渠道 {{ detail.batch.provider }} · 创建于
            {{ formatTime(detail.batch.createdAt) }}
          </p>
        </div>
        <div class="page-head-actions">
          <el-button :icon="Download" @click="exportCsv">导出明细</el-button>
          <el-button v-if="auth.isAdmin" :icon="RefreshRight" :loading="rerunning" @click="rerun">
            重跑批次
          </el-button>
          <el-button :icon="CopyDocument" @click="copyText(detail.batch.id)">复制批次号</el-button>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">批次概览</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">总笔数</div>
              <div class="value strong">{{ detail.batch.totalCount }}</div>
            </div>
            <div class="detail-item">
              <div class="label">一致</div>
              <div class="value strong">{{ detail.batch.matchedCount }}</div>
            </div>
            <div class="detail-item">
              <div class="label">差异</div>
              <div class="value strong" :class="{ 'text-danger': detail.batch.diffCount > 0 }">
                {{ detail.batch.diffCount }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">渠道</div>
              <div class="value">{{ detail.batch.provider }}</div>
            </div>
            <div class="detail-item">
              <div class="label">业务日</div>
              <div class="value">{{ detail.batch.bizDate }}</div>
            </div>
            <div class="detail-item">
              <div class="label">完成时间</div>
              <div class="value">{{ formatTime(detail.batch.completedAt) }}</div>
            </div>
          </div>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">对账明细</h3>
          <el-table :data="detail.items" empty-text="暂无对账明细">
            <el-table-column label="渠道交易号" min-width="230">
              <template #default="{ row }">
                <span class="mono">{{ row.bizNo }}</span>
              </template>
            </el-table-column>
            <el-table-column label="类型" width="100">
              <template #default="{ row }">{{ row.kind === 'REFUND' ? '退款' : '支付' }}</template>
            </el-table-column>
            <el-table-column label="商户" min-width="180">
              <template #default="{ row }">
                <span v-if="row.merchantId" class="merchant-chip">{{ row.merchantId }}</span>
                <span v-else class="muted">平台</span>
              </template>
            </el-table-column>
            <el-table-column label="本地金额" min-width="130" align="right">
              <template #default="{ row }">
                <span class="amount">
                  {{ formatAmount(row.localAmountMinor, row.currency) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="渠道金额" min-width="130" align="right">
              <template #default="{ row }">
                <span class="amount">
                  {{ formatAmount(row.channelAmountMinor, row.currency) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="本地状态" min-width="110">
              <template #default="{ row }">
                <span class="muted">{{ statusLabel(row.localStatus) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="渠道状态" min-width="110">
              <template #default="{ row }">
                <span class="muted">{{ row.channelStatus || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="差异类型" width="140">
              <template #default="{ row }">
                <span class="status-pill" :class="statusClass(row.diffType)">
                  {{ statusLabel(row.diffType) }}
                </span>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">差错工单</h3>
          <el-table v-if="detail.tickets.length" :data="detail.tickets">
            <el-table-column label="工单号" min-width="240">
              <template #default="{ row }">
                <div class="id-cell">
                  <span class="mono">{{ row.id }}</span>
                  <button class="copy-btn" title="复制工单号" @click="copyText(row.id)">
                    <el-icon><CopyDocument /></el-icon>
                  </button>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="差异类型" width="140">
              <template #default="{ row }">
                <span class="status-pill" :class="statusClass(row.diffType)">
                  {{ statusLabel(row.diffType) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="120">
              <template #default="{ row }">
                <span class="status-pill" :class="statusClass(row.status)">
                  {{ statusLabel(row.status) }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="备注" min-width="200">
              <template #default="{ row }">
                <span :class="row.remark ? '' : 'muted'">{{ row.remark || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="创建时间" min-width="170">
              <template #default="{ row }">
                <span class="time">{{ formatTime(row.createdAt) }}</span>
              </template>
            </el-table-column>
            <el-table-column v-if="auth.isAdmin" label="操作" width="100" align="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 'OPEN'"
                  link
                  type="primary"
                  :loading="resolving === row.id"
                  @click="resolveTicketRow(row)"
                >
                  处理
                </el-button>
                <span v-else class="muted">-</span>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-else description="无差错工单" :image-size="64" />
        </div>
      </div>

      <!-- 重跑留痕（ADR 0080）：只存计数，批次号可能已不在表里，因此只展示短号 -->
      <div v-if="auth.isAdmin" class="panel">
        <div class="section">
          <h3 class="section-title">重跑记录</h3>
          <p class="hint">
            同一业务日的每次重跑都会留一条记录，倒序排列；批次号可能已被后续重跑删除。
          </p>
          <el-table v-if="rerunLogs.length" :data="rerunLogs" empty-text="暂无重跑记录">
            <el-table-column label="重跑时间" min-width="170">
              <template #default="{ row }">
                <span class="time">{{ formatTime(row.createdAt) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="operator" label="操作人" width="140" />
            <el-table-column label="重跑前差异" width="120" align="right">
              <template #default="{ row }">{{ row.previousDiffCount }}</template>
            </el-table-column>
            <el-table-column label="重跑后差异" width="120" align="right">
              <template #default="{ row }">
                <span :class="{ 'text-success': row.diffCount === 0 }">{{ row.diffCount }}</span>
              </template>
            </el-table-column>
            <el-table-column label="闭合 / 新开 / 变化 / 未变" min-width="200">
              <template #default="{ row }">
                <span class="mono">
                  {{ row.closedCount }} / {{ row.openedCount }} / {{ row.changedCount }} /
                  {{ row.unchangedCount }}
                </span>
                <span v-if="row.truncated" class="hint">明细曾截断</span>
              </template>
            </el-table-column>
            <el-table-column label="批次（旧 → 新）" min-width="240">
              <template #default="{ row }">
                <span class="mono muted">
                  {{ shortId(row.previousBatchId) }} → {{ shortId(row.newBatchId) }}
                </span>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-else description="本次业务日尚无重跑记录" :image-size="64" />
        </div>
      </div>
    </template>

    <RerunComparisonDialog v-model="comparisonVisible" :comparison="comparison" />
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, CopyDocument, Download, RefreshRight } from '@element-plus/icons-vue'

import RerunComparisonDialog from '@/components/RerunComparisonDialog.vue'
import {
  downloadBatchItemsCsv,
  getBatch,
  listRerunLogs,
  rerunBatch,
  resolveTicket
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type { BatchDetail, ReconRerunLog, ReconTicket, RerunComparison } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const detail = ref<BatchDetail | null>(null)
const loading = ref(false)
const rerunning = ref(false)
const comparisonVisible = ref(false)
const comparison = ref<RerunComparison | null>(null)
const resolving = ref<string | null>(null)
const rerunLogs = ref<ReconRerunLog[]>([])

async function load(): Promise<void> {
  const batchId = String(route.params.batchId)
  loading.value = true
  try {
    detail.value = await getBatch(batchId)
  } catch (e) {
    detail.value = null
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
  await loadRerunLogs()
}

/** 重跑记录是辅助信息：读不到不影响批次本体，静默退化为空表。 */
async function loadRerunLogs(): Promise<void> {
  if (!auth.isAdmin || !detail.value) {
    rerunLogs.value = []
    return
  }
  try {
    rerunLogs.value = await listRerunLogs(detail.value.batch.bizDate)
  } catch {
    rerunLogs.value = []
  }
}

function goBack(): void {
  router.push({ name: 'reconciliation' })
}

async function exportCsv(): Promise<void> {
  if (!detail.value) {
    return
  }
  try {
    await downloadBatchItemsCsv(detail.value.batch.id)
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

async function rerun(): Promise<void> {
  if (!detail.value) {
    return
  }
  try {
    await ElMessageBox.confirm(
      '重跑会删除当前批次并按其业务日重新对账，差异工单将重新生成。确认继续？',
      '重跑批次',
      { type: 'warning', confirmButtonText: '确认重跑', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  rerunning.value = true
  try {
    const result = await rerunBatch(detail.value.batch.id)
    // 先留在旧页面看对比，关掉对话框后再跟着新批次走（ADR 0079）
    comparison.value = result.comparison
    comparisonVisible.value = true
    await router.replace({ name: 'reconciliation-detail', params: { batchId: result.batch.id } })
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    rerunning.value = false
  }
}

async function resolveTicketRow(ticket: ReconTicket): Promise<void> {
  // 处理差错工单是平台管理员专属（操作列已按 isAdmin 隐藏，ADR 0158）
  if (!auth.isAdmin) {
    return
  }
  let remark = ''
  try {
    const { value } = await ElMessageBox.prompt(
      '可填写处理说明，留空表示仅标记已处理',
      '处理差错工单',
      {
        confirmButtonText: '确认处理',
        cancelButtonText: '取消',
        inputPlaceholder: '处理备注（可选）'
      }
    )
    remark = value ?? ''
  } catch {
    return
  }
  resolving.value = ticket.id
  try {
    await resolveTicket(ticket.id, remark)
    ElMessage.success('工单已处理')
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    resolving.value = null
  }
}

onMounted(load)
</script>

<style scoped>
.text-success {
  color: #2f9e44;
  font-weight: 600;
}
</style>
