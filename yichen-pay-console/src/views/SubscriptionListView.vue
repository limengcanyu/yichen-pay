<template>
  <div>
    <PageHeader
      title="订阅"
      description="查看订阅状态与账期，可结束试用、手动出账或取消订阅；列表按登录商户切片"
    >
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filter-bar">
        <el-select v-model="filters.status" placeholder="全部状态" clearable style="width: 150px">
          <el-option
            v-for="item in STATUS_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-input
          v-model="filters.customerId"
          placeholder="客户号（精确匹配）"
          clearable
          style="width: 260px"
        />
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无订阅">
        <el-table-column label="订阅号" min-width="230">
          <template #default="{ row }">
            <el-link type="primary" class="mono" @click="openDetail(row.id)">
              {{ shortId(row.id) }}
            </el-link>
            <div class="cell-sub mono">{{ row.merchantId || '-' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="客户" min-width="160">
          <template #default="{ row }">
            <span class="mono muted">{{ row.customerId }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="planCode" label="套餐" width="120" />
        <el-table-column label="金额" width="130" align="right">
          <template #default="{ row }">
            <span class="mono">{{ formatAmount(row.amountMinor, row.currency) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
            <div v-if="row.cancelAtPeriodEnd" class="cell-sub">到期取消</div>
            <div v-if="row.status === 'PAUSED'" class="cell-sub">
              暂停于 {{ formatTime(row.pausedAt) }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="当前账期" min-width="200">
          <template #default="{ row }">
            <span class="time">
              {{ formatTime(row.currentPeriodStart) }} ~ {{ formatTime(row.currentPeriodEnd) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="试用结束" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.trialEnd) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.updatedAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="300" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'TRIALING'"
              link
              type="primary"
              :loading="actingId === row.id"
              @click="activateRow(row)"
            >
              结束试用
            </el-button>
            <el-button
              v-if="row.status === 'ACTIVE' && !row.cancelAtPeriodEnd"
              link
              type="warning"
              :loading="actingId === row.id"
              @click="pauseRow(row)"
            >
              暂停
            </el-button>
            <el-button
              v-if="row.status === 'PAUSED'"
              link
              type="success"
              :loading="actingId === row.id"
              @click="resumeRow(row)"
            >
              恢复
            </el-button>
            <el-button
              v-if="row.status !== 'CANCELED' && row.status !== 'PAUSED'"
              link
              type="primary"
              :loading="actingId === row.id"
              @click="issueRow(row)"
            >
              出账
            </el-button>
            <el-button
              v-if="row.status !== 'CANCELED'"
              link
              type="danger"
              :loading="actingId === row.id"
              @click="cancelRow(row)"
            >
              取消
            </el-button>
            <el-button link type="primary" @click="openInvoices(row.id)">账单</el-button>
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
  </div>
</template>

<script setup lang="ts">
// 订阅列表可读，也能取消、结束试用、暂停/恢复与按当前账期手动出账（ADR 0040 / 0041 / 0057）。
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import {
  activateSubscription,
  cancelSubscription,
  pauseSubscription,
  resumeSubscription,
  issueSubscriptionInvoice,
  listSubscriptions
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type { Subscription } from '@/api/types'
import { formatAmount, formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 'TRIALING', label: '试用中' },
  { value: 'ACTIVE', label: '正常' },
  { value: 'PAUSED', label: '已暂停' },
  { value: 'PAST_DUE', label: '逾期' },
  { value: 'CANCELED', label: '已取消' }
]

const router = useRouter()
const filters = reactive({ status: '', customerId: '' })
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<Subscription[]>([])
const loading = ref(false)
const actingId = ref('')

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listSubscriptions({
      page: page.value,
      size: size.value,
      // 空字符串不传，避免后端按空值过滤
      status: filters.status || undefined,
      customerId: filters.customerId.trim() || undefined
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
  filters.customerId = ''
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

function openDetail(subscriptionId: string): void {
  router.push({ name: 'subscription-detail', params: { subscriptionId } })
}

function openInvoices(subscriptionId: string): void {
  router.push({ name: 'invoices', query: { subscriptionId } })
}

/** 同一行同时只允许一个动作在飞，按钮 loading 全行共享。 */
async function runAction(id: string, action: () => Promise<string>): Promise<void> {
  actingId.value = id
  try {
    ElMessage.success(await action())
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    actingId.value = ''
  }
}

async function cancelRow(row: Subscription): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '正常订阅在当期结束时取消；试用中与逾期的订阅会立即取消，已出账的账单不会作废。确认继续？',
      '取消订阅',
      { type: 'warning', confirmButtonText: '确认取消', cancelButtonText: '返回' }
    )
  } catch {
    return
  }
  await runAction(row.id, async () => {
    const detail = await cancelSubscription(row.id)
    return detail.cancelAtPeriodEnd ? '已登记到期取消' : '订阅已取消'
  })
}

async function activateRow(row: Subscription): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '结束试用后立即转入正常计费，下个账期按套餐金额出账。确认继续？',
      '结束试用',
      {
        type: 'warning',
        confirmButtonText: '确认结束',
        cancelButtonText: '返回'
      }
    )
  } catch {
    return
  }
  await runAction(row.id, async () => {
    const detail = await activateSubscription(row.id)
    return `订阅已激活，状态：${statusLabel(detail.status)}`
  })
}

async function pauseRow(row: Subscription): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '暂停后账期冻结、不再自动出账；账期内已开出的账单仍会继续扣款。恢复时账期按暂停时长顺延。确认暂停？',
      '暂停订阅',
      { type: 'warning', confirmButtonText: '确认暂停', cancelButtonText: '返回' }
    )
  } catch {
    return
  }
  await runAction(row.id, async () => {
    const detail = await pauseSubscription(row.id)
    return `订阅已暂停，状态：${statusLabel(detail.status)}`
  })
}

async function resumeRow(row: Subscription): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '恢复后当前账期按暂停时长整体顺延，不补出暂停期间的账单。确认恢复？',
      '恢复订阅',
      { type: 'info', confirmButtonText: '确认恢复', cancelButtonText: '返回' }
    )
  } catch {
    return
  }
  await runAction(row.id, async () => {
    const detail = await resumeSubscription(row.id)
    return `订阅已恢复，状态：${statusLabel(detail.status)}`
  })
}

async function issueRow(row: Subscription): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '按当前账期生成一张账单；该账期已出账时返回原账单，不会重复出账，也不会立即扣款。确认继续？',
      '手动出账',
      { type: 'warning', confirmButtonText: '确认出账', cancelButtonText: '返回' }
    )
  } catch {
    return
  }
  await runAction(row.id, async () => {
    const detail = await issueSubscriptionInvoice(row.id)
    // 账单语境下 OPEN 是「待支付」，不能沿用全局表里的「待处理」
    const label = detail.status === 'OPEN' ? '待支付' : statusLabel(detail.status)
    return `已出账：${detail.id}，状态：${label}`
  })
}

onMounted(load)
</script>
