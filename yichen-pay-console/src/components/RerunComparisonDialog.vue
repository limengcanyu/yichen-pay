<template>
  <el-dialog
    :model-value="modelValue"
    title="重跑结果对比"
    width="880px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <template v-if="comparison">
      <p class="hint">
        业务日 {{ comparison.bizDate }} · 旧批次
        <span class="mono">{{ shortId(comparison.previousBatchId) }}</span>
        已删除，下面是这次重跑把差异改成了什么样。
      </p>

      <div class="detail-grid compare-grid">
        <div class="detail-item">
          <div class="label">已闭合</div>
          <div class="value strong text-success">{{ comparison.closed.length }}</div>
        </div>
        <div class="detail-item">
          <div class="label">新开差异</div>
          <div class="value strong" :class="comparison.opened.length > 0 ? 'text-danger' : ''">
            {{ comparison.opened.length }}
          </div>
        </div>
        <div class="detail-item">
          <div class="label">类型变化</div>
          <div class="value strong" :class="comparison.changed.length > 0 ? 'text-warning' : ''">
            {{ comparison.changed.length }}
          </div>
        </div>
        <div class="detail-item">
          <div class="label">仍然未变</div>
          <div class="value strong">{{ comparison.unchangedCount }}</div>
        </div>
      </div>

      <p class="equation">
        重跑前差异 {{ comparison.previousDiffCount }} = 闭合 {{ comparison.closed.length }} + 变化
        {{ comparison.changed.length }} + 未变 {{ comparison.unchangedCount }}；重跑后差异
        {{ comparison.diffCount }} = 新开 {{ comparison.opened.length }} + 变化
        {{ comparison.changed.length }} + 未变 {{ comparison.unchangedCount }}
      </p>

      <el-alert
        v-if="comparison.truncated"
        class="truncate-tip"
        type="info"
        :closable="false"
        show-icon
        title="明细已截断"
        description="每组最多列出 200 条，上面的计数仍是真实值；完整情况请到新批次的明细里看。"
      />

      <div v-for="group in groups" :key="group.key" class="compare-group">
        <h4 class="compare-title">
          {{ group.title }}（{{ group.rows.length }}）
          <span class="compare-note">{{ group.note }}</span>
        </h4>
        <el-table :data="group.rows" :empty-text="group.emptyText" size="small">
          <el-table-column label="渠道交易号" min-width="220">
            <template #default="{ row }">
              <span class="mono">{{ row.bizNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="90">
            <template #default="{ row }">{{ row.kind === 'REFUND' ? '退款' : '支付' }}</template>
          </el-table-column>
          <el-table-column label="重跑前" width="140">
            <template #default="{ row }">{{ fromLabel(row) }}</template>
          </el-table-column>
          <el-table-column label="重跑后" width="160">
            <template #default="{ row }">{{ toLabel(row) }}</template>
          </el-table-column>
        </el-table>
      </div>
    </template>

    <template #footer>
      <el-button type="primary" @click="emit('update:modelValue', false)">知道了</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { RerunComparison, RerunDiffChange } from '@/api/types'
import { shortId, statusLabel } from '@/utils/format'

const props = defineProps<{
  modelValue: boolean
  comparison: RerunComparison | null
}>()

const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean): void
}>()

const groups = computed(() => {
  const comparison = props.comparison
  if (!comparison) {
    return []
  }
  return [
    {
      key: 'closed',
      title: '已闭合',
      note: '重跑前有差异，重跑后对平或该项已不在本次范围',
      emptyText: '这次没有闭合任何差异',
      rows: comparison.closed
    },
    {
      key: 'opened',
      title: '新开差异',
      note: '重跑后才出现，需要继续排查',
      emptyText: '没有新开差异',
      rows: comparison.opened
    },
    {
      key: 'changed',
      title: '类型变化',
      note: '仍是差异，但性质变了（例如本地独有变成金额不一致）',
      emptyText: '没有类型变化',
      rows: comparison.changed
    }
  ]
})

function fromLabel(row: RerunDiffChange): string {
  return row.fromDiffType ? statusLabel(row.fromDiffType) : '不在旧批次'
}

function toLabel(row: RerunDiffChange): string {
  if (!row.toDiffType) {
    return '不在本次范围'
  }
  return statusLabel(row.toDiffType)
}
</script>

<style scoped>
.compare-grid {
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-bottom: 8px;
}

.equation {
  margin: 0 0 16px;
  font-size: 12px;
  color: var(--muted, #6b7280);
  line-height: 1.6;
}

.truncate-tip {
  margin-bottom: 16px;
}

.compare-group {
  margin-top: 12px;
}

.compare-title {
  margin: 0 0 8px;
  font-size: 13px;
  font-weight: 600;
}

.compare-note {
  margin-left: 8px;
  font-size: 12px;
  font-weight: 400;
  color: var(--muted, #6b7280);
}

.text-success {
  color: #16a34a;
}
</style>
