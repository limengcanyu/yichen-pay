<template>
  <div>
    <PageHeader title="商户管理" description="管理平台下接入的商户主体">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">开通商户</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <el-table v-loading="loading" :data="rows" empty-text="暂无商户">
        <el-table-column label="商户 ID" min-width="260">
          <template #default="{ row }">
            <div class="id-cell">
              <span class="mono">{{ row.id }}</span>
              <button class="copy-btn" title="复制商户 ID" @click="copyText(row.id)">
                <el-icon><CopyDocument /></el-icon>
              </button>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="商户编码" min-width="150">
          <template #default="{ row }">
            <span class="merchant-chip">{{ row.code }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="name" label="商户名称" min-width="220" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="配额" width="130">
          <template #default="{ row }">
            {{ row.rateLimitPerMinute ? `${row.rateLimitPerMinute}/分钟` : '跟随全局' }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="390" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :icon="Key" @click="openKeys(row)">API Key</el-button>
            <el-button link type="primary" :icon="Connection" @click="openWebhook(row)">
              Webhook
            </el-button>
            <el-button link type="primary" :icon="Odometer" @click="openQuota(row)">配额</el-button>
            <el-button
              link
              :type="row.status === 'ACTIVE' ? 'danger' : 'success'"
              @click="toggleStatus(row)"
            >
              {{ row.status === 'ACTIVE' ? '停用' : '恢复' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="keyDialogVisible"
      :title="currentMerchant ? `API Key · ${currentMerchant.name}` : 'API Key'"
      width="720px"
      @closed="resetKeys"
    >
      <div class="key-create">
        <el-input
          v-model="keyName"
          class="key-name-input"
          maxlength="64"
          placeholder="密钥名称，如：生产环境"
          @keyup.enter="submitKey"
        />
        <el-date-picker
          v-model="keyExpiresAt"
          type="datetime"
          placeholder="过期时间（留空长期有效）"
          class="key-expiry"
        />
        <el-button type="primary" :loading="keySubmitting" @click="submitKey">签发密钥</el-button>
      </div>

      <div v-if="newKey" class="new-key-banner">
        <div class="new-key-text">
          <span class="new-key-label">新密钥仅显示一次，请立即保存</span>
          <code class="mono">{{ newKey }}</code>
        </div>
        <el-button size="small" type="primary" plain :icon="CopyDocument" @click="copyText(newKey)">
          复制
        </el-button>
      </div>

      <el-table v-loading="keyLoading" :data="keys" empty-text="暂无密钥" max-height="320">
        <el-table-column prop="name" label="名称" min-width="120" />
        <el-table-column label="密钥前缀" min-width="160">
          <template #default="{ row }">
            <span class="mono">{{ row.keyPrefix }}…</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="170">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="过期时间" width="170">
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
    </el-dialog>

    <el-dialog
      v-model="webhookDialogVisible"
      :title="webhookMerchant ? `Webhook · ${webhookMerchant.name}` : 'Webhook'"
      width="560px"
      @closed="resetWebhook"
    >
      <el-form v-loading="webhookLoading" label-width="110px">
        <el-form-item label="投递地址">
          <el-input
            v-model="webhookForm.endpoint"
            placeholder="https://example.com/webhooks/yichen"
          />
        </el-form-item>
        <el-form-item label="签名密钥">
          <el-input
            v-model="webhookForm.secret"
            type="password"
            show-password
            :placeholder="
              webhook.secretConfigured ? '已配置，留空表示沿用原密钥' : '首次配置必须填写'
            "
          />
        </el-form-item>
        <el-form-item label="启用投递">
          <el-switch v-model="webhookForm.enabled" />
        </el-form-item>
        <el-form-item v-if="webhook.updatedAt" label="最近更新">
          <span class="muted">{{ formatTime(webhook.updatedAt) }}</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="webhookDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="webhookSubmitting" @click="submitWebhook">
          保存
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="quotaDialogVisible"
      :title="quotaMerchant ? `配额 · ${quotaMerchant.name}` : '配额'"
      width="420px"
      @closed="resetQuota"
    >
      <el-form label-width="110px">
        <el-form-item label="每分钟上限">
          <el-input-number
            v-model="quotaValue"
            :min="0"
            :max="1000000"
            :step="60"
            controls-position="right"
          />
        </el-form-item>
      </el-form>
      <div class="quota-hint">0 表示跟随全局配置；修改后新请求立即按新配额计数。</div>
      <template #footer>
        <el-button @click="quotaDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="quotaSubmitting" @click="submitQuota">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dialogVisible" title="开通商户" width="460px" @closed="resetForm">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="商户编码" prop="code">
          <el-input v-model="form.code" placeholder="如 acme" />
        </el-form-item>
        <el-form-item label="商户名称" prop="name">
          <el-input v-model="form.name" placeholder="如 ACME 商城" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">确认开通</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CopyDocument, Connection, Key, Odometer, Plus, Refresh } from '@element-plus/icons-vue'
import type { FormInstance, FormRules } from 'element-plus'

import PageHeader from '@/components/PageHeader.vue'
import {
  createApiKey,
  createMerchant,
  getMerchantWebhook,
  listApiKeys,
  listMerchants,
  revokeApiKey,
  rotateApiKey,
  updateMerchantQuota,
  updateMerchantStatus,
  updateMerchantWebhook
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type { Merchant, MerchantApiKey, MerchantWebhookConfig } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatTime, statusClass, statusLabel } from '@/utils/format'

const rows = ref<Merchant[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ code: '', name: '' })

const keyDialogVisible = ref(false)
const currentMerchant = ref<Merchant | null>(null)
const keys = ref<MerchantApiKey[]>([])
const keyLoading = ref(false)
const keySubmitting = ref(false)
const keyName = ref('')
const keyExpiresAt = ref<Date | null>(null)
const newKey = ref('')

const webhookDialogVisible = ref(false)
const webhookMerchant = ref<Merchant | null>(null)
const webhookLoading = ref(false)
const webhookSubmitting = ref(false)
const webhook = reactive<MerchantWebhookConfig>({
  merchantId: '',
  endpoint: null,
  enabled: false,
  secretConfigured: false,
  createdAt: null,
  updatedAt: null
})
const webhookForm = reactive({ endpoint: '', secret: '', enabled: true })

const quotaDialogVisible = ref(false)
const quotaMerchant = ref<Merchant | null>(null)
const quotaSubmitting = ref(false)
const quotaValue = ref(0)

const rules: FormRules = {
  code: [{ required: true, message: '请输入商户编码', trigger: 'blur' }],
  name: [{ required: true, message: '请输入商户名称', trigger: 'blur' }]
}

async function load(): Promise<void> {
  loading.value = true
  try {
    rows.value = await listMerchants()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  dialogVisible.value = true
}

function resetForm(): void {
  form.code = ''
  form.name = ''
  formRef.value?.clearValidate()
}

async function submit(): Promise<void> {
  if (!formRef.value) {
    return
  }
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) {
    return
  }
  submitting.value = true
  try {
    await createMerchant({ code: form.code.trim(), name: form.name.trim() })
    ElMessage.success('商户已开通')
    dialogVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    submitting.value = false
  }
}

async function toggleStatus(merchant: Merchant): Promise<void> {
  const suspend = merchant.status === 'ACTIVE'
  const label = suspend ? '停用' : '恢复'
  try {
    await ElMessageBox.confirm(
      suspend
        ? `停用后商户「${merchant.name}」的 API Key 将立即无法调用开放接口，确认继续？`
        : `恢复后商户「${merchant.name}」的 API Key 可继续调用开放接口，确认继续？`,
      `${label}商户`,
      { type: 'warning', confirmButtonText: `确认${label}`, cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await updateMerchantStatus(merchant.id, suspend ? 'SUSPENDED' : 'ACTIVE')
    ElMessage.success(`商户已${label}`)
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

onMounted(load)

function openQuota(merchant: Merchant): void {
  quotaMerchant.value = merchant
  quotaValue.value = merchant.rateLimitPerMinute ?? 0
  quotaDialogVisible.value = true
}

async function submitQuota(): Promise<void> {
  if (!quotaMerchant.value) {
    return
  }
  quotaSubmitting.value = true
  try {
    await updateMerchantQuota(quotaMerchant.value.id, quotaValue.value || null)
    ElMessage.success('商户配额已更新')
    quotaDialogVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    quotaSubmitting.value = false
  }
}

function resetQuota(): void {
  quotaMerchant.value = null
  quotaValue.value = 0
}

function openKeys(merchant: Merchant): void {
  currentMerchant.value = merchant
  newKey.value = ''
  keyName.value = ''
  keyExpiresAt.value = null
  keys.value = []
  keyDialogVisible.value = true
  void loadKeys()
}

async function loadKeys(): Promise<void> {
  if (!currentMerchant.value) {
    return
  }
  keyLoading.value = true
  try {
    keys.value = await listApiKeys(currentMerchant.value.id)
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    keyLoading.value = false
  }
}

async function submitKey(): Promise<void> {
  if (!currentMerchant.value) {
    return
  }
  const name = keyName.value.trim()
  if (!name) {
    ElMessage.warning('请输入密钥名称')
    return
  }
  keySubmitting.value = true
  try {
    const created = await createApiKey(
      currentMerchant.value.id,
      name,
      keyExpiresAt.value ? keyExpiresAt.value.toISOString() : undefined
    )
    newKey.value = created.key
    keyName.value = ''
    keyExpiresAt.value = null
    ElMessage.success('密钥已签发')
    await loadKeys()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    keySubmitting.value = false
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
    await loadKeys()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

async function revoke(row: MerchantApiKey): Promise<void> {
  try {
    await ElMessageBox.confirm(`吊销后密钥「${row.name}」将立即失效，确认继续？`, '吊销 API Key', {
      type: 'warning',
      confirmButtonText: '确认吊销',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await revokeApiKey(row.id)
    ElMessage.success('密钥已吊销')
    await loadKeys()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

function resetKeys(): void {
  currentMerchant.value = null
  keys.value = []
  keyName.value = ''
  keyExpiresAt.value = null
  newKey.value = ''
}

function openWebhook(merchant: Merchant): void {
  webhookMerchant.value = merchant
  webhookForm.endpoint = ''
  webhookForm.secret = ''
  webhookForm.enabled = true
  Object.assign(webhook, {
    merchantId: merchant.id,
    endpoint: null,
    enabled: false,
    secretConfigured: false,
    createdAt: null,
    updatedAt: null
  })
  webhookDialogVisible.value = true
  void loadWebhook()
}

async function loadWebhook(): Promise<void> {
  if (!webhookMerchant.value) {
    return
  }
  webhookLoading.value = true
  try {
    const config = await getMerchantWebhook(webhookMerchant.value.id)
    Object.assign(webhook, config)
    webhookForm.endpoint = config.endpoint ?? ''
    // 从未配置过时默认启用，避免首次保存后仍处于停用状态
    webhookForm.enabled = config.enabled || !config.endpoint
    // 密钥不回显，留空表示沿用已保存的值
    webhookForm.secret = ''
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    webhookLoading.value = false
  }
}

async function submitWebhook(): Promise<void> {
  if (!webhookMerchant.value) {
    return
  }
  const endpoint = webhookForm.endpoint.trim()
  if (!endpoint) {
    ElMessage.warning('请输入投递地址')
    return
  }
  if (!webhook.secretConfigured && !webhookForm.secret.trim()) {
    ElMessage.warning('首次配置必须填写签名密钥')
    return
  }
  webhookSubmitting.value = true
  try {
    const config = await updateMerchantWebhook(webhookMerchant.value.id, {
      endpoint,
      secret: webhookForm.secret.trim() || undefined,
      enabled: webhookForm.enabled
    })
    Object.assign(webhook, config)
    webhookForm.secret = ''
    ElMessage.success('Webhook 配置已保存')
    webhookDialogVisible.value = false
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    webhookSubmitting.value = false
  }
}

function resetWebhook(): void {
  webhookMerchant.value = null
  webhookForm.endpoint = ''
  webhookForm.secret = ''
  webhookForm.enabled = true
}
</script>

<style scoped>
.quota-hint {
  margin-top: -8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.key-create {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
}

.key-name-input {
  flex: 1;
}

.key-expiry {
  width: 240px;
}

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
  word-break: break-all;
  font-size: 13px;
  color: #92400e;
}
</style>
