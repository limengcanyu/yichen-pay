<template>
  <div>
    <PageHeader title="对账批次" description="查看日终对账结果与差错明细">
      <template #actions>
        <el-button v-if="auth.isAdmin" type="primary" :icon="Plus" @click="openTrigger">
          触发对账
        </el-button>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <el-table v-loading="loading" :data="rows" empty-text="暂无对账批次">
        <el-table-column label="批次号" min-width="220">
          <template #default="{ row }">
            <div class="id-cell">
              <el-link type="primary" class="mono" @click="openDetail(row.id)">{{
                row.id
              }}</el-link>
              <button class="copy-btn" title="复制批次号" @click="copyText(row.id)">
                <el-icon><CopyDocument /></el-icon>
              </button>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="bizDate" label="业务日" width="120" />
        <el-table-column label="渠道" width="100">
          <template #default="{ row }">
            <span class="merchant-chip">{{ row.provider }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="totalCount" label="总笔数" width="90" align="right" />
        <el-table-column prop="matchedCount" label="一致" width="80" align="right" />
        <el-table-column label="差异" width="80" align="right">
          <template #default="{ row }">
            <span :class="row.diffCount > 0 ? 'text-danger' : 'muted'">{{ row.diffCount }}</span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="" width="80" align="right" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row.id)">明细</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="hint">共 {{ total }} 个批次 · 第 {{ page + 1 }} 页 · 每页 {{ size }} 条</span>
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

    <el-dialog v-model="triggerVisible" title="触发对账" width="420px">
      <el-date-picker
        v-model="triggerDate"
        type="date"
        value-format="YYYY-MM-DD"
        placeholder="选择业务日"
        :clearable="false"
        style="width: 100%"
      />
      <p style="margin-top: 10px; font-size: 12px; color: var(--text-muted)">
        同一业务日重复触发会返回已有批次，不会重复计算。
      </p>
      <template #footer>
        <el-button @click="triggerVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="triggering"
          :disabled="!triggerDate"
          @click="submitTrigger"
        >
          确认
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CopyDocument, Plus, Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { listBatches, triggerReconciliation } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ReconBatch } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { copyText } from '@/utils/clipboard'
import { formatTime, statusClass, statusLabel, todayIso } from '@/utils/format'

const router = useRouter()
const auth = useAuthStore()
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<ReconBatch[]>([])
const loading = ref(false)
const triggerVisible = ref(false)
const triggerDate = ref(todayIso())
const triggering = ref(false)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listBatches({ page: page.value, size: size.value })
    rows.value = data.items
    total.value = data.total
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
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

function openDetail(id: string): void {
  router.push({ name: 'reconciliation-detail', params: { batchId: id } })
}

function openTrigger(): void {
  triggerDate.value = todayIso()
  triggerVisible.value = true
}

async function submitTrigger(): Promise<void> {
  triggering.value = true
  try {
    const batch = await triggerReconciliation(triggerDate.value)
    ElMessage.success(`批次 ${batch.id} 已完成`)
    triggerVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    triggering.value = false
  }
}

onMounted(load)
</script>
