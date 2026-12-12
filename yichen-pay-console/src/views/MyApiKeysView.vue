<template>
  <div>
    <PageHeader title="我的 API Key" description="查看本商户密钥，轮换或吊销后旧密钥立即失效">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div v-if="newKey" class="new-key-banner">
      <div class="new-key-text">
        <span class="new-key-label">新密钥仅显示一次，请立即保存</span>
        <code class="mono">{{ newKey }}</code>
      </div>
      <el-button size="small" type="primary" plain :icon="CopyDocument" @click="copyText(newKey)">
        复制
      </el-button>
    </div>

    <div class="panel">
      <el-table v-loading="loading" :data="keys" empty-text="暂无密钥，请联系平台管理员签发">
        <el-table-column prop="name" label="名称" min-width="160" />
        <el-table-column label="密钥前缀" min-width="200">
          <template #default="{ row }">
            <span class="mono">{{ row.keyPrefix }}…</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="180">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="过期时间" width="180">
          <template #default="{ row }">
            {{ row.expiresAt ? formatTime(row.expiresAt) : '长期有效' }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140">
          <template #default="{ row }">
            <template v-if="row.status === 'ACTIVE'">
              <el-button link type="primary" @click="rotate(row)">轮换</el-button>
              <el-button link type="danger" @click="revoke(row)">吊销</el-button>
            </template>
            <span v-else class="muted">已吊销</span>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CopyDocument, Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { listMyApiKeys, revokeApiKey, rotateApiKey } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { MerchantApiKey } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatTime, statusClass, statusLabel } from '@/utils/format'

const keys = ref<MerchantApiKey[]>([])
const loading = ref(false)
const newKey = ref('')

async function load(): Promise<void> {
  loading.value = true
  try {
    keys.value = await listMyApiKeys()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

async function rotate(row: MerchantApiKey): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `轮换后密钥「${row.name}」的旧值立即失效，需将新密钥同步到调用方，确认继续？`,
      '轮换 API Key',
      { type: 'warning', confirmButtonText: '确认轮换', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    const rotated = await rotateApiKey(row.id)
    newKey.value = rotated.key
    ElMessage.success('密钥已轮换，请立即保存新密钥')
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

async function revoke(row: MerchantApiKey): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `吊销后密钥「${row.name}」将立即失效且无法恢复，确认继续？`,
      '吊销 API Key',
      {
        type: 'warning',
        confirmButtonText: '确认吊销',
        cancelButtonText: '取消'
      }
    )
  } catch {
    return
  }
  try {
    await revokeApiKey(row.id)
    ElMessage.success('密钥已吊销')
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

onMounted(load)
</script>

<style scoped>
.new-key-banner {
  display: flex;
  gap: 16px;
  align-items: center;
  justify-content: space-between;
  padding: 12px 16px;
  margin-bottom: 16px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 8px;
}

.new-key-text {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.new-key-label {
  font-size: 12px;
  color: #b45309;
}

.new-key-text code {
  font-size: 13px;
  color: #92400e;
  word-break: break-all;
}
</style>
