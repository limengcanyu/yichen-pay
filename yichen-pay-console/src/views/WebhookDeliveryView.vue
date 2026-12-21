<template>
  <div>
    <PageHeader title="Webhook 投递" description="查看事件投递状态与失败原因">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <el-alert
      v-if="summary.alerting"
      class="backlog-alert"
      type="warning"
      :closable="false"
      show-icon
      title="投递积压已达告警阈值"
      description="存在待投递积压或死信，请结合下方投递记录排查；阈值由 YICHEN_WEBHOOK_ALERT_* 配置。"
    />

    <div class="panel">
      <div class="section">
        <h3 class="section-title">投递概览</h3>
        <div class="detail-grid">
          <div class="detail-item">
            <div class="label">待投递</div>
            <div class="value strong">{{ summary.pending }}</div>
          </div>
          <div class="detail-item">
            <div class="label">投递中</div>
            <div class="value">{{ summary.sending }}</div>
          </div>
          <div class="detail-item">
            <div class="label">已投递</div>
            <div class="value">{{ summary.sent }}</div>
          </div>
          <div class="detail-item">
            <div class="label">投递失败</div>
            <div class="value" :class="summary.dead > 0 ? 'text-danger' : ''">
              {{ summary.dead }}
            </div>
          </div>
          <div class="detail-item">
            <div class="label">最老待投递</div>
            <div class="value">
              {{
                summary.oldestPendingCreatedAt ? formatTime(summary.oldestPendingCreatedAt) : '-'
              }}
            </div>
          </div>
        </div>
      </div>
    </div>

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
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无投递记录">
        <el-table-column label="事件号" min-width="230">
          <template #default="{ row }">
            <div class="id-cell">
              <span class="mono" :title="row.id">{{ shortId(row.id) }}</span>
              <button class="copy-btn" title="复制事件号" @click="copyText(row.id)">
                <el-icon><CopyDocument /></el-icon>
              </button>
            </div>
            <div class="cell-sub mono">{{ row.merchantId || '未归属商户' }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="eventType" label="事件类型" min-width="170" />
        <el-table-column label="聚合对象" min-width="200">
          <template #default="{ row }">
            <span class="mono muted"
              >{{ row.aggregateType }} · {{ shortId(row.aggregateId, 18) }}</span
            >
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <span class="status-pill" :class="statusClass(row.status)">
              {{ statusLabel(row.status) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="attempts" label="投递次数" width="100" align="right" />
        <el-table-column label="最近错误" min-width="200">
          <template #default="{ row }">
            <span :class="row.lastError ? 'text-danger' : 'muted'">
              {{ row.lastError || '-' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="投递时间" min-width="160">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.sentAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'DEAD'"
              link
              type="primary"
              :loading="retryingId === row.id"
              @click="retryRow(row)"
            >
              重试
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
  </div>
</template>

<script setup lang="ts">
// 投递记录来自 Outbox，后端已按登录商户过滤；平台管理员可见全量。
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CopyDocument, Refresh } from '@element-plus/icons-vue'

import { useRoute } from 'vue-router'

import PageHeader from '@/components/PageHeader.vue'
import {
  getWebhookDeliverySummary,
  listWebhookDeliveries,
  retryWebhookDelivery
} from '@/api/console'
import { errorMessage } from '@/api/http'
import type { WebhookDelivery, WebhookDeliverySummary } from '@/api/types'
import { copyText } from '@/utils/clipboard'
import { formatTime, shortId, statusClass, statusLabel } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 'PENDING', label: '待投递' },
  { value: 'SENDING', label: '投递中' },
  { value: 'SENT', label: '已投递' },
  { value: 'DEAD', label: '投递失败' }
]

const route = useRoute()
/** 状态初值来自 URL（ADR 0078）：运营总览的「Webhook 积压」带 PENDING 或 DEAD 进来。 */
const filters = reactive({
  status: typeof route.query.status === 'string' ? route.query.status : ''
})
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<WebhookDelivery[]>([])
const loading = ref(false)
const retryingId = ref('')
const summary = ref<WebhookDeliverySummary>({
  pending: 0,
  sending: 0,
  sent: 0,
  dead: 0,
  oldestPendingCreatedAt: null,
  alerting: false
})

async function load(): Promise<void> {
  loading.value = true
  try {
    const [data, overview] = await Promise.all([
      listWebhookDeliveries({
        page: page.value,
        size: size.value,
        // 空字符串不传，避免后端按空状态过滤
        status: filters.status || undefined
      }),
      getWebhookDeliverySummary()
    ])
    rows.value = data.items
    total.value = data.total
    summary.value = overview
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

/** 仅 DEAD 事件可重试：后端重置为待投递并清零次数，投递器下一轮按当前配置重发。 */
async function retryRow(row: WebhookDelivery): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '重试会把该事件重置为待投递并清零投递次数，由投递器按当前商户配置重新发送。确认继续？',
      '重新投递',
      { type: 'warning', confirmButtonText: '确认重试', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  retryingId.value = row.id
  try {
    await retryWebhookDelivery(row.id)
    ElMessage.success('已重新入队')
    await load()
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    retryingId.value = ''
  }
}

onMounted(load)
</script>

<style scoped>
.backlog-alert {
  margin-bottom: 16px;
}
</style>
