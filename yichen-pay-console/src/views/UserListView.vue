<template>
  <div>
    <PageHeader title="账号管理" description="管理平台管理员与商户登录账号">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">创建商户账号</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filter-bar">
        <el-select
          v-model="merchantFilter"
          placeholder="全部商户"
          clearable
          style="width: 260px"
          @change="load"
        >
          <el-option
            v-for="item in merchants"
            :key="item.id"
            :label="`${item.name} (${item.id})`"
            :value="item.id"
          />
        </el-select>
        <div class="filter-spacer" />
        <span class="result-count">共 {{ rows.length }} 个账号</span>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无账号">
        <el-table-column label="用户 ID" min-width="210">
          <template #default="{ row }">
            <div class="id-cell">
              <span class="mono">{{ row.id }}</span>
              <button class="copy-btn" title="复制用户 ID" @click="copyText(row.id)">
                <el-icon><CopyDocument /></el-icon>
              </button>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="用户名" min-width="150">
          <template #default="{ row }">
            <div class="user-cell">
              <span class="user-avatar">{{ row.username.slice(0, 1).toUpperCase() }}</span>
              <span>{{ row.username }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="角色" width="120">
          <template #default="{ row }">
            <span class="status-pill" :class="roleClass(row.role)">
              {{ roleLabel(row.role) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="所属商户" min-width="190">
          <template #default="{ row }">
            <span v-if="row.merchantId" class="merchant-chip">{{ row.merchantId }}</span>
            <span v-else class="muted">全平台</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <span class="status-pill" :class="row.enabled ? 'is-success' : 'is-info'">
              {{ row.enabled ? '启用' : '停用' }}
            </span>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="dialogVisible" title="创建商户账号" width="480px" @closed="resetForm">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="所属商户" prop="merchantId">
          <el-select v-model="form.merchantId" placeholder="请选择商户" style="width: 100%">
            <el-option
              v-for="item in merchants"
              :key="item.id"
              :label="`${item.name} (${item.id})`"
              :value="item.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="登录用户名" />
        </el-form-item>
        <el-form-item label="初始密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="初始密码" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">创建</el-button>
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
import { createUser, listMerchants, listUsers } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ConsoleUserRow, Merchant } from '@/api/types'
import { copyText } from '@/utils/clipboard'

const rows = ref<ConsoleUserRow[]>([])
const merchants = ref<Merchant[]>([])
const merchantFilter = ref('')
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ merchantId: '', username: '', password: '' })

/**
 * 角色文案与配色写成表，不写三元：三元判断只有「是管理员 / 不是管理员」两个分支，
 * 后端将来加第三种角色时，页面会把新角色一律显示成「商户用户」而没有任何东西会报错。
 * 这张表的键与 `app_user.role` 的建表 CHECK 同域，由 ADR 0155 的脚本守覆盖（ADR 0177）。
 */
const ROLE_LABELS: Record<string, string> = {
  PLATFORM_ADMIN: '平台管理员',
  MERCHANT_USER: '商户用户'
}

const ROLE_CLASSES: Record<string, string> = {
  PLATFORM_ADMIN: 'is-primary',
  MERCHANT_USER: 'is-info'
}

function roleLabel(role: string): string {
  return ROLE_LABELS[role] ?? role
}

function roleClass(role: string): string {
  return ROLE_CLASSES[role] ?? 'is-info'
}

const rules: FormRules = {
  merchantId: [{ required: true, message: '请选择商户', trigger: 'change' }],
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入初始密码', trigger: 'blur' }]
}

async function load(): Promise<void> {
  loading.value = true
  try {
    rows.value = await listUsers(merchantFilter.value || undefined)
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    loading.value = false
  }
}

async function loadMerchants(): Promise<void> {
  try {
    merchants.value = await listMerchants()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  }
}

function openCreate(): void {
  dialogVisible.value = true
}

function resetForm(): void {
  form.merchantId = ''
  form.username = ''
  form.password = ''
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
    await createUser({
      merchantId: form.merchantId,
      username: form.username.trim(),
      password: form.password
    })
    ElMessage.success('账号已创建')
    dialogVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    submitting.value = false
  }
}

onMounted(async () => {
  await Promise.all([loadMerchants(), load()])
})
</script>

<style scoped>
.user-cell {
  display: flex;
  gap: 9px;
  align-items: center;
}

.user-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  font-size: 11px;
  font-weight: 600;
  color: #1d4ed8;
  background: #e0eaff;
  border-radius: 50%;
}
</style>
