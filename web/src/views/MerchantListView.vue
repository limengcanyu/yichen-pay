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
      </el-table>
    </div>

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
import { ElMessage } from 'element-plus'
import { CopyDocument, Plus, Refresh } from '@element-plus/icons-vue'
import type { FormInstance, FormRules } from 'element-plus'

import PageHeader from '@/components/PageHeader.vue'
import { createMerchant, listMerchants } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { Merchant } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { statusClass, statusLabel } from '@/utils/format'

const rows = ref<Merchant[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ code: '', name: '' })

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

onMounted(load)
</script>
