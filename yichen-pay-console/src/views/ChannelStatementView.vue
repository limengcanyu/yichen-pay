<template>
  <div>
    <PageHeader title="渠道流水" description="查看与导入参与日终对账的渠道资金流水">
      <template #actions>
        <el-button type="primary" :icon="Upload" @click="openImport">导入流水</el-button>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filters">
        <el-date-picker
          v-model="bizDate"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="业务日"
          :clearable="false"
        />
        <el-input
          v-model="provider"
          placeholder="渠道（可选，如 fake）"
          clearable
          style="width: 200px"
          @keyup.enter="search"
        />
        <el-button type="primary" @click="search">查询</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="当日暂无渠道流水">
        <el-table-column label="渠道" width="110">
          <template #default="{ row }">
            <span class="merchant-chip">{{ row.provider }}</span>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="90">
          <template #default="{ row }">{{ row.kind === 'REFUND' ? '退款' : '支付' }}</template>
        </el-table-column>
        <el-table-column label="渠道交易号" min-width="220">
          <template #default="{ row }">
            <span class="mono">{{ row.bizNo }}</span>
          </template>
        </el-table-column>
        <el-table-column label="金额" min-width="130" align="right">
          <template #default="{ row }">
            <span class="amount">{{ formatAmount(row.amountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="currency" label="币种" width="80" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="发生时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.occurredAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="入账时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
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

    <el-dialog v-model="importVisible" title="导入渠道流水" width="620px">
      <div class="import-bar">
        <el-upload
          :auto-upload="false"
          :show-file-list="false"
          accept=".json,application/json"
          :on-change="onFileChange"
        >
          <el-button :icon="Document">选择 JSON 文件</el-button>
        </el-upload>
        <span class="muted">或直接粘贴 JSON 数组</span>
      </div>
      <el-input
        v-model="importText"
        type="textarea"
        :rows="10"
        placeholder='[{"kind":"PAYMENT","bizNo":"fake-PO-xxx","amountMinor":1000,"currency":"CNY","status":"SUCCEEDED","occurredAt":"2026-12-04T10:00:00Z"}]'
      />
      <p style="margin-top: 10px; font-size: 12px; color: var(--text-muted)">
        以（渠道、类型、渠道交易号）幂等，重复导入会跳过；导入后可重跑对应批次闭合差异。
      </p>
      <template #footer>
        <el-button @click="importVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="importing"
          :disabled="!importText.trim()"
          @click="submitImport"
        >
          导入
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Document, Refresh, Upload } from '@element-plus/icons-vue'
import type { UploadFile } from 'element-plus'

import PageHeader from '@/components/PageHeader.vue'
import { importChannelStatements, listChannelStatements } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ChannelStatement, StatementImportInput } from '@/api/types'
import { formatAmount, formatTime, statusClass, statusLabel, todayIso } from '@/utils/format'

const bizDate = ref(todayIso())
const provider = ref('')
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<ChannelStatement[]>([])
const loading = ref(false)
const importVisible = ref(false)
const importText = ref('')
const importing = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listChannelStatements({
      bizDate: bizDate.value,
      provider: provider.value.trim() || undefined,
      page: page.value,
      size: size.value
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

function openImport(): void {
  importText.value = ''
  importVisible.value = true
}

async function onFileChange(file: UploadFile): Promise<void> {
  if (!file.raw) {
    return
  }
  importText.value = await file.raw.text()
}

async function submitImport(): Promise<void> {
  let inputs: StatementImportInput[]
  try {
    const parsed: unknown = JSON.parse(importText.value)
    if (!Array.isArray(parsed)) {
      throw new Error('JSON 顶层必须是数组')
    }
    inputs = parsed as StatementImportInput[]
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : 'JSON 解析失败')
    return
  }
  importing.value = true
  try {
    const result = await importChannelStatements(inputs, provider.value.trim() || undefined)
    ElMessage.success(`新增 ${result.imported} 条，跳过 ${result.skipped} 条`)
    importVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    importing.value = false
  }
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

.import-bar {
  display: flex;
  gap: 12px;
  align-items: center;
  margin-bottom: 12px;
}
</style>
