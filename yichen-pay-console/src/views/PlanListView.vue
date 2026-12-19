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
            <span class="time">{{ formatPeriod(row) }}</span>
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
        <el-table-column label="操作" width="190" align="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openPrices(row)">价目</el-button>
            <el-button v-if="row.status === 'ACTIVE'" link type="primary" @click="openReprice(row)">
              改价
            </el-button>
            <el-button
              v-if="row.status === 'ACTIVE'"
              link
              type="danger"
              :loading="archivingId === row.id"
              @click="archiveRow(row)"
            >
              归档
            </el-button>
            <span v-if="row.status !== 'ACTIVE'" class="muted">-</span>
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
        <el-form-item label="账期单位">
          <el-radio-group v-model="form.periodUnit">
            <el-radio-button value="MONTH">自然月</el-radio-button>
            <el-radio-button value="DAY">按天</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item
          :label="form.periodUnit === 'MONTH' ? '账期（月）' : '账期（天）'"
          prop="periodLength"
        >
          <el-input-number
            v-model="form.periodLength"
            :min="1"
            :max="form.periodUnit === 'MONTH' ? 12 : 365"
            :step="1"
          />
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

    <el-drawer v-model="priceVisible" title="价目历史" size="600px">
      <div v-if="pricePlan" class="section">
        <div class="detail-grid">
          <div class="detail-item">
            <div class="label">套餐</div>
            <div class="value mono">{{ pricePlan.code }}</div>
          </div>
          <div class="detail-item">
            <div class="label">当前在售</div>
            <div class="value strong">
              {{ formatAmount(pricePlan.amountMinor, pricePlan.currency) }}
            </div>
          </div>
          <div class="detail-item">
            <div class="label">状态</div>
            <div class="value">
              <span class="status-pill" :class="statusClass(pricePlan.status)">
                {{ planStatusLabel(pricePlan.status) }}
              </span>
            </div>
          </div>
        </div>
        <p class="hint">改价只影响之后新建的订阅；存量订阅按建单时的金额快照续费。</p>
      </div>

      <div class="section">
        <el-table v-loading="priceLoading" :data="priceRows" empty-text="暂无价目版本">
          <el-table-column label="版本" width="90">
            <template #default="{ row }">
              <span class="mono">v{{ row.versionNo }}</span>
            </template>
          </el-table-column>
          <el-table-column label="价格" min-width="130" align="right">
            <template #default="{ row }">
              <span class="mono">{{ formatAmount(row.amountMinor, row.currency) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <span class="status-pill" :class="statusClass(row.status)">
                {{ priceStatusLabel(row.status) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="生效 / 退役" min-width="200">
            <template #default="{ row }">
              <div class="time">{{ formatTime(row.effectiveFrom) }}</div>
              <div class="cell-sub">
                {{ row.retiredAt ? '退役于 ' + formatTime(row.retiredAt) : '在售中' }}
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div class="section">
        <div class="section-title">迁移历史</div>
        <p class="hint">改价只影响之后新建的订阅；存量订阅要按新价续费，需手动迁移到当前在售价。</p>
        <el-table v-loading="migrationLoading" :data="migrationRows" empty-text="暂无迁移记录">
          <el-table-column label="批次" min-width="200">
            <template #default="{ row }">
              <span class="mono">{{ row.id }}</span>
              <div class="cell-sub">{{ formatTime(row.createdAt) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="版本变更" width="120">
            <template #default="{ row }">
              <span class="mono">v{{ row.fromVersion }} → v{{ row.toVersion }}</span>
            </template>
          </el-table-column>
          <el-table-column label="迁移 / 跳过" width="130" align="right">
            <template #default="{ row }">
              <span class="mono">{{ row.migratedCount }} / {{ row.skippedCount }}</span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <template #footer>
        <el-button @click="priceVisible = false">关闭</el-button>
        <el-button
          v-if="pricePlan?.status === 'ACTIVE' && retiredPrices.length > 0"
          type="primary"
          plain
          @click="openMigrate()"
        >
          迁移到在售价
        </el-button>
        <el-button
          v-if="pricePlan?.status === 'ACTIVE'"
          type="primary"
          @click="openReprice(pricePlan)"
        >
          改价
        </el-button>
      </template>
    </el-drawer>

    <!-- 存量订阅迁移（ADR 0047）：只换订阅金额快照，不动账期与已出账单 -->
    <el-dialog v-model="migrateVisible" title="迁移存量订阅到当前在售价" width="520px">
      <el-form label-width="110px">
        <el-form-item label="套餐">
          <span class="mono">{{ pricePlan?.code }}</span>
        </el-form-item>
        <el-form-item label="来源版本">
          <el-select
            v-model="migrateForm.fromPriceId"
            placeholder="选择要迁移的已退役版本"
            style="width: 100%"
          >
            <el-option
              v-for="item in retiredPrices"
              :key="item.id"
              :label="`v${item.versionNo} · ${formatAmount(item.amountMinor, item.currency)}`"
              :value="item.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="目标（在售）">
          <span v-if="activePrice" class="mono">
            v{{ activePrice.versionNo }} ·
            {{ formatAmount(activePrice.amountMinor, activePrice.currency) }}
          </span>
          <span v-else class="muted">当前没有在售价目</span>
        </el-form-item>
        <el-form-item label="本批上限">
          <el-input-number v-model="migrateForm.limit" :min="1" :max="1000" :step="50" />
        </el-form-item>
      </el-form>
      <p class="hint">
        只改订阅的金额快照与来源价目，不动账期、不动已出账单，也不按天折算；
        已出账单要当期生效只能作废后重新出账。迁移后可再点一次继续下一批。
      </p>
      <template #footer>
        <el-button @click="migrateVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="migrating"
          :disabled="!migrateForm.fromPriceId || !activePrice"
          @click="submitMigrate"
        >
          开始迁移
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="repriceVisible" title="调整价格" width="480px">
      <el-form label-width="96px">
        <el-form-item label="套餐">
          <span class="mono">{{ repriceTarget?.code }}</span>
        </el-form-item>
        <el-form-item label="当前价格">
          <span class="mono">
            {{
              repriceTarget ? formatAmount(repriceTarget.amountMinor, repriceTarget.currency) : '-'
            }}
          </span>
        </el-form-item>
        <el-form-item label="新价格（元）" required>
          <el-input v-model="repriceYuan" placeholder="例如 249.00" />
          <div class="hint">提交后旧版本退役，新版本立即生效，不可回滚。</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="repriceVisible = false">取消</el-button>
        <el-button type="primary" :loading="repricing" @click="submitReprice">确认改价</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
// 控制台套餐管理（ADR 0044）：列表按登录商户切片，创建与归档商户自助，归档后不能再建新订阅。
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import {
  addPlanPrice,
  archivePlan,
  createPlan,
  listPlanPriceMigrations,
  listPlanPrices,
  listPlans,
  migratePlanPrices
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type { Plan, PlanPrice, PlanPriceMigrationBatch } from '@/api/types'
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

/** 价目版本状态：ACTIVE 是在售价，RETIRED 是已退役的历史版本。 */
const PRICE_STATUS_LABELS: Record<string, string> = {
  ACTIVE: '在售',
  RETIRED: '已退役'
}

function priceStatusLabel(status?: string | null): string {
  if (!status) {
    return '-'
  }
  return PRICE_STATUS_LABELS[status] ?? status
}

/** 账期展示：自然月显示「N 个月」，按天显示「N 天」（ADR 0049）。 */
function formatPeriod(row: Plan): string {
  const length = row.periodLength ?? 0
  return row.periodUnit === 'MONTH' ? `${length} 个月` : `${length} 天`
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

const priceVisible = ref(false)
const priceLoading = ref(false)
const pricePlan = ref<Plan | null>(null)
const priceRows = ref<PlanPrice[]>([])

const migrationLoading = ref(false)
const migrationRows = ref<PlanPriceMigrationBatch[]>([])

const migrateVisible = ref(false)
const migrating = ref(false)
const migrateForm = reactive({ fromPriceId: '', limit: 200 })

/** 抽屉里按状态拆出来的在售价与已退役版本，迁移只允许「已退役 → 在售」。 */
const activePrice = computed(() => priceRows.value.find((item) => item.status === 'ACTIVE') ?? null)
const retiredPrices = computed(() =>
  priceRows.value
    .filter((item) => item.status === 'RETIRED')
    .sort((a, b) => a.versionNo - b.versionNo)
)

const repriceVisible = ref(false)
const repricing = ref(false)
const repriceTarget = ref<Plan | null>(null)
const repriceYuan = ref('')
const form = reactive({
  code: '',
  name: '',
  amountYuan: '',
  periodUnit: 'MONTH' as 'DAY' | 'MONTH',
  periodLength: 1,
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
  form.periodUnit = 'MONTH'
  form.periodLength = 1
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
      periodUnit: form.periodUnit,
      periodLength: form.periodLength,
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

function openPrices(row: Plan): void {
  pricePlan.value = row
  priceVisible.value = true
  loadPrices(row.id)
  loadMigrations(row.id)
}

async function loadPrices(planId: string): Promise<void> {
  priceLoading.value = true
  try {
    priceRows.value = await listPlanPrices(planId)
  } catch (e) {
    ElMessage.error(errorMessage(e))
    priceRows.value = []
  } finally {
    priceLoading.value = false
  }
}

async function loadMigrations(planId: string): Promise<void> {
  migrationLoading.value = true
  try {
    migrationRows.value = await listPlanPriceMigrations(planId)
  } catch (e) {
    ElMessage.error(errorMessage(e))
    migrationRows.value = []
  } finally {
    migrationLoading.value = false
  }
}

/** 预选最老的已退役版本：常见场景是从建套餐时的 v1 迁到当前在售价。 */
function openMigrate(): void {
  migrateForm.fromPriceId = retiredPrices.value[0]?.id ?? ''
  migrateForm.limit = 200
  migrateVisible.value = true
}

async function submitMigrate(): Promise<void> {
  const plan = pricePlan.value
  const target = activePrice.value
  if (!plan || !target || !migrateForm.fromPriceId) {
    return
  }
  migrating.value = true
  try {
    const result = await migratePlanPrices(plan.id, {
      fromPriceId: migrateForm.fromPriceId,
      toPriceId: target.id,
      limit: migrateForm.limit
    })
    ElMessage.success(
      `v${result.fromVersion}→v${result.toVersion} 迁移 ${result.migrated} 条，跳过 ${result.skipped} 条，剩余 ${result.remaining} 条`
    )
    migrateVisible.value = false
    await loadPrices(plan.id)
    await loadMigrations(plan.id)
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    migrating.value = false
  }
}

function openReprice(row: Plan): void {
  repriceTarget.value = row
  // 预填当前价，改价通常是在现有价上加减
  repriceYuan.value = (row.amountMinor / 100).toFixed(2)
  repriceVisible.value = true
}

async function submitReprice(): Promise<void> {
  const target = repriceTarget.value
  if (!target) {
    return
  }
  const amount = Number(repriceYuan.value)
  if (!Number.isFinite(amount) || amount <= 0) {
    ElMessage.error('新价格必须大于 0')
    return
  }
  repricing.value = true
  try {
    const updated = await addPlanPrice(target.id, {
      // 表单按元填写，接口一律用最小货币单位；币种沿用套餐原币种
      amountMinor: Math.round(amount * 100),
      currency: target.currency
    })
    ElMessage.success(`已改价为 ${formatAmount(updated.amountMinor, updated.currency)}`)
    repriceVisible.value = false
    if (priceVisible.value && pricePlan.value?.id === target.id) {
      pricePlan.value = updated
      await loadPrices(target.id)
    }
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    repricing.value = false
  }
}

onMounted(load)
</script>
