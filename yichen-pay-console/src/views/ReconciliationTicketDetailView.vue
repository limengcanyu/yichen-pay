<template>
  <div>
    <div class="back-link" @click="goBack">
      <el-icon><ArrowLeft /></el-icon>
      返回差异工单
    </div>

    <el-skeleton v-if="loading" :rows="8" animated />
    <el-empty v-else-if="!detail" description="未找到差异工单" />
    <template v-else>
      <div class="detail-head">
        <div>
          <h1>
            <span class="mono">{{ detail.ticket.id }}</span>
            <span class="status-pill" :class="statusClass(detail.ticket.status)">
              {{ statusLabel(detail.ticket.status) }}
            </span>
          </h1>
          <p class="meta">
            业务日 {{ detail.ticket.bizDate }} · 渠道 {{ detail.ticket.provider }} ·
            {{ kindLabel(detail.ticket.kind) }}单号 {{ detail.ticket.bizNo }}
          </p>
        </div>
        <div class="page-head-actions">
          <el-button :icon="CopyDocument" @click="copyText(detail.ticket.id)">复制工单号</el-button>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">工单概览</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">差异类型</div>
              <div class="value">
                <span class="status-pill" :class="statusClass(detail.ticket.diffType)">
                  {{ statusLabel(detail.ticket.diffType) }}
                </span>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">本地金额</div>
              <div class="value strong mono">
                {{ formatAmount(detail.ticket.localAmountMinor, detail.ticket.currency) }}
              </div>
              <div class="cell-sub">{{ statusLabel(detail.ticket.localStatus) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">渠道金额</div>
              <div class="value strong mono">
                {{ formatAmount(detail.ticket.channelAmountMinor, detail.ticket.currency) }}
              </div>
              <div class="cell-sub">{{ detail.ticket.channelStatus || '-' }}</div>
            </div>
            <div class="detail-item">
              <div class="label">本地单号</div>
              <div v-if="detail.localOrder" class="value">
                <div class="id-cell">
                  <el-link type="primary" class="mono" @click="openLocalOrder()">{{
                    detail.localOrder.orderNo
                  }}</el-link>
                  <button
                    class="copy-btn"
                    title="复制单号"
                    @click="copyText(detail.localOrder.orderNo)"
                  >
                    <el-icon><CopyDocument /></el-icon>
                  </button>
                </div>
                <div class="cell-sub">{{ statusLabel(detail.localOrder.status) }}</div>
              </div>
              <div v-else class="value">
                <span class="muted">无本地单（渠道独有）</span>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">商户</div>
              <div class="value">
                <span v-if="detail.ticket.merchantId" class="merchant-chip">{{
                  detail.ticket.merchantId
                }}</span>
                <span v-else class="muted">平台</span>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">创建时间</div>
              <div class="value">{{ formatTime(detail.ticket.createdAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">更新时间</div>
              <div class="value">{{ formatTime(detail.ticket.updatedAt) }}</div>
            </div>
            <div class="detail-item">
              <div class="label">处理人</div>
              <div class="value">
                <span v-if="detail.ticket.resolvedBy">{{ detail.ticket.resolvedBy }}</span>
                <span v-else-if="detail.ticket.status === 'RESOLVED'" class="muted">历史工单</span>
                <span v-else class="muted">-</span>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">处置时间</div>
              <div class="value">
                {{ detail.ticket.resolvedAt ? formatTime(detail.ticket.resolvedAt) : '-' }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">处理说明</div>
              <div class="value">{{ detail.ticket.remark || '-' }}</div>
            </div>
          </div>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">来源批次</h3>
          <div class="detail-grid">
            <div class="detail-item">
              <div class="label">批次号</div>
              <div class="value">
                <el-link type="primary" class="mono" @click="openBatch()">{{
                  detail.batch.id
                }}</el-link>
              </div>
            </div>
            <div class="detail-item">
              <div class="label">业务日</div>
              <div class="value">{{ detail.batch.bizDate }}</div>
            </div>
            <div class="detail-item">
              <div class="label">渠道</div>
              <div class="value">{{ detail.batch.provider }}</div>
            </div>
            <div class="detail-item">
              <div class="label">批次总笔数</div>
              <div class="value strong">{{ detail.batch.totalCount }}</div>
              <div class="cell-sub">
                一致 {{ detail.batch.matchedCount }} · 差异 {{ detail.batch.diffCount }}
              </div>
            </div>
            <div class="detail-item">
              <div class="label">批次完成时间</div>
              <div class="value">{{ formatTime(detail.batch.completedAt) }}</div>
            </div>
          </div>
          <p class="hint">批次汇总是全批次的，不是本商户切片；商户视角的切片在批次列表里。</p>
        </div>
      </div>

      <div class="panel">
        <div class="section">
          <h3 class="section-title">处置时间线</h3>
          <el-timeline v-if="detail.timeline.length">
            <el-timeline-item
              v-for="(entry, index) in detail.timeline"
              :key="index"
              :timestamp="formatTime(entry.createdAt)"
              placement="top"
            >
              <div class="entry-head">
                <span class="entry-action">{{ actionLabel(entry.action) }}</span>
                <span class="muted">· {{ entry.actor || '系统' }}</span>
              </div>
              <div class="entry-detail">{{ displayDetail(entry.detail) }}</div>
            </el-timeline-item>
          </el-timeline>
          <el-empty v-else description="尚未处理，处理后在这里留痕" :image-size="64" />
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, CopyDocument } from '@element-plus/icons-vue'

import { getTicketDetail } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ReconTicketDetail } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatAmount, formatTime, statusClass, statusLabel } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const detail = ref<ReconTicketDetail | null>(null)
const loading = ref(false)

async function load(): Promise<void> {
  const ticketId = String(route.params.ticketId)
  loading.value = true
  try {
    detail.value = await getTicketDetail(ticketId)
  } catch (e) {
    detail.value = null
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function goBack(): void {
  router.push({ name: 'reconciliation-tickets' })
}

/** 本地单按类型跳到支付/退款详情（ADR 0076）；没有本地单时按钮不出现。 */
function openLocalOrder(): void {
  const local = detail.value?.localOrder
  if (!local) {
    return
  }
  const name = local.kind === 'REFUND' ? 'refund-detail' : 'payment-detail'
  router.push({ name, params: { id: local.orderNo } })
}

function openBatch(): void {
  if (!detail.value) {
    return
  }
  router.push({ name: 'reconciliation-detail', params: { batchId: detail.value.batch.id } })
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

/** 目前只有一种动作；未知动作原样显示，避免审计新增动作时前端吞掉信息。 */
function actionLabel(action: string): string {
  if (action === 'RECON_TICKET_RESOLVE') {
    return '处理工单'
  }
  return action
}

/** 批量处理的 detail 带 `batch:` 前缀，展示时去掉，人看的是说明本身。 */
function displayDetail(detail?: string | null): string {
  if (!detail) {
    return '未填写说明'
  }
  return detail.startsWith('batch:') ? detail.slice('batch:'.length) : detail
}

onMounted(load)
</script>

<style scoped>
.entry-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 500;
}

.entry-action {
  color: var(--text-strong, inherit);
}

.entry-detail {
  margin-top: 4px;
  color: var(--text-muted);
  line-height: 1.6;
  word-break: break-word;
}
</style>
