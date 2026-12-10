<template>
  <div>
    <PageHeader title="审计日志" description="平台管理操作留痕，仅平台管理员可见">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filters">
        <el-input
          v-model="actor"
          placeholder="操作人（可选）"
          clearable
          style="width: 180px"
          @keyup.enter="search"
        />
        <el-select
          v-model="action"
          placeholder="动作（可选）"
          clearable
          style="width: 180px"
          @change="search"
        >
          <el-option
            v-for="item in ACTION_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-input
          v-model="merchantId"
          placeholder="商户 ID（可选）"
          clearable
          style="width: 220px"
          @keyup.enter="search"
        />
        <el-button type="primary" @click="search">查询</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无审计记录">
        <el-table-column label="时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="actor" label="操作人" width="140" />
        <el-table-column label="动作" width="150">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ actionLabel(row.action) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="对象" min-width="240">
          <template #default="{ row }">
            <span class="mono">{{ row.targetType }} · {{ row.targetId }}</span>
          </template>
        </el-table-column>
        <el-table-column label="商户" min-width="220">
          <template #default="{ row }">
            <span class="mono">{{ row.merchantId || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="详情" min-width="240" show-overflow-tooltip>
          <template #default="{ row }">{{ row.detail || '-' }}</template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">共 {{ total }} 条 · 第 {{ page + 1 }} 页 · 每页 {{ size }} 条</span>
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
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { listAuditLogs } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { AuditLogRow } from '@/api/types'
import { formatTime } from '@/utils/format'

const ACTION_OPTIONS = [
  { value: 'RECON_BATCH_TRIGGER', label: '触发对账' },
  { value: 'RECON_BATCH_RERUN', label: '重跑批次' },
  { value: 'RECON_TICKET_RESOLVE', label: '处理工单' },
  { value: 'RECON_STATEMENT_IMPORT', label: '导入流水' },
  { value: 'API_KEY_ISSUE', label: '签发密钥' },
  { value: 'API_KEY_REVOKE', label: '吊销密钥' },
  { value: 'WEBHOOK_CONFIG_UPDATE', label: '更新 Webhook' }
]

const actor = ref('')
const action = ref('')
const merchantId = ref('')
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<AuditLogRow[]>([])
const loading = ref(false)

function actionLabel(value: string): string {
  return ACTION_OPTIONS.find((item) => item.value === value)?.label ?? value
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listAuditLogs({
      page: page.value,
      size: size.value,
      actor: actor.value.trim() || undefined,
      action: action.value || undefined,
      merchantId: merchantId.value.trim() || undefined
    })
    rows.value = data.items
    total.value = data.total
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function search(): void {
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

onMounted(load)
</script>

<style scoped>
.filters {
  display: flex;
  gap: 12px;
  align-items: center;
  margin-bottom: 16px;
}
</style>
