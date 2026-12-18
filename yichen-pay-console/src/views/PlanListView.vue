<template>
  <div>
    <PageHeader
      title="套餐"
      description="维护可售的计费方案：创建后可用编码建订阅，归档后不能再建新订阅"
    >
      <template #actions>
        <el-button @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建套餐</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filter-bar">
        <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 140px">
          <el-option
            v-for="item in STATUS_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无套餐">
        <el-table-column label="套餐编码" min-width="200">
          <template #default="{ row }">
            <span class="mono">{{ row.code }}</span>
            <div class="cell-sub">{{ row.name }}</div>
          </template>
        </el-table-column>
        <el-table-column label="价格" width="140" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.amountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="账期" width="110" align="right">
          <template #default="{ row }">
            <span class="time">{{ row.periodDays }} 天</span>
          </template>
        </el-table-column>
        <el-table-column label="试用" width="110" align="right">
          <template #default="{ row }">
            <span class="time">{{ row.trialDays }} 天</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ planStatusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="归属商户" min-width="170">
          <template #default="{ row }">
            <span class="mono muted">{{ row.merchantId || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'ACTIVE'"
              link
              type="danger"
              :loading="archivingId === row.id"
              @click="archiveRow(row)"
            >
              归档
            </el-button>
            <span v-else class="muted">-</span>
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

    <el-dialog v-model="createVisible" title="新建套餐" width="520px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
        <el-form-item label="套餐编码" prop="code">
          <el-input v-model="form.code" placeholder="例如 PRO，本商户内唯一" maxlength="32" />
        </el-form-item>
        <el-form-item label="套餐名称" prop="name">
          <el-input v-model="form.name" placeholder="例如 专业版" maxlength="64" />
        </el-form-item>
        <el-form-item label="价格（元）" prop="amountYuan">
          <el-input v-model="form.amountYuan" placeholder="例如 199.00" />
        </el-form-item>
        <el-form-item label="账期（天）" prop="periodDays">
          <el-input-number v-model="form.periodDays" :min="1" :max="365" :step="1" />
        </el-form-item>
        <el-form-item label="试用（天）" prop="trialDays">
          <el-input-number v-model="form.trialDays" :min="1" :max="365" :step="1" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
// 控制台套餐管理（ADR 0044）：列表按登录商户切片，创建与归档商户自助，归档后不能再建新订阅。
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { archivePlan, createPlan, listPlans } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { Plan } from '@/api/types'
import { formatAmount, formatTime, statusClass } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 'ACTIVE', label: '在售' },
  { value: 'ARCHIVED', label: '已归档' }
]

/** 套餐语境下 ACTIVE 是「在售」，与订阅的「正常」不同，这里单独映射。 */
const PLAN_STATUS_LABELS: Record<string, string> = {
  ACTIVE: '在售',
  ARCHIVED: '已归档'
}

function planStatusLabel(status?: string | null): string {
  if (!status) {
    return '-'
  }
  return PLAN_STATUS_LABELS[status] ?? status
}

const filters = reactive({ status: '' })
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<Plan[]>([])
const loading = ref(false)

const createVisible = ref(false)
const creating = ref(false)
const archivingId = ref('')
const formRef = ref<FormInstance>()
const form = reactive({
  code: '',
  name: '',
  amountYuan: '',
  periodDays: 30,
  trialDays: 14
})

const rules: FormRules = {
  code: [{ required: true, message: '请填写套餐编码', trigger: 'blur' }],
  name: [{ required: true, message: '请填写套餐名称', trigger: 'blur' }],
  amountYuan: [
    { required: true, message: '请填写价格', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        const amount = Number(value)
        if (!Number.isFinite(amount) || amount <= 0) {
          callback(new Error('价格必须大于 0'))
          return
        }
        callback()
      },
      trigger: 'blur'
    }
  ]
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listPlans({
      page: page.value,
      size: size.value,
      status: filters.status || undefined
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

function reset(): void {
  filters.status = ''
  page.value = 0
  load()
}

function onPageChange(current: number): void {
  // Element 分页从 1 开始，接口页码从 0 开始
  page.value = current - 1
  load()
}

function onSizeChange(value: number): void {
  size.value = value
  page.value = 0
  load()
}

function openCreate(): void {
  form.code = ''
  form.name = ''
  form.amountYuan = ''
  form.periodDays = 30
  form.trialDays = 14
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) {
    return
  }
  creating.value = true
  try {
    const plan = await createPlan({
      code: form.code.trim(),
      name: form.name.trim(),
      // 表单按元填写，接口一律用最小货币单位
      amountMinor: Math.round(Number(form.amountYuan) * 100),
      currency: 'CNY',
      periodDays: form.periodDays,
      trialDays: form.trialDays
    })
    ElMessage.success(`套餐已创建：${plan.code}`)
    createVisible.value = false
    page.value = 0
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    creating.value = false
  }
}

async function archiveRow(row: Plan): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `归档后「${row.name}」不能再建新订阅，已有订阅按原价格照常计费。`,
      '归档套餐',
      { type: 'warning', confirmButtonText: '确认归档', cancelButtonText: '返回' }
    )
  } catch {
    return
  }
  archivingId.value = row.id
  try {
    await archivePlan(row.id)
    ElMessage.success(`套餐已归档：${row.code}`)
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    archivingId.value = ''
  }
}

onMounted(load)
</script>
