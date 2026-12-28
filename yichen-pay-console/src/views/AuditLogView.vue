<template>
  <div>
    <PageHeader title="审计日志" description="平台管理操作留痕，仅平台管理员可见">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <div class="panel">
      <div class="filters">
        <el-input
          v-model="actor"
          placeholder="操作人（可选）"
          clearable
          style="width: 180px"
          @keyup.enter="search"
        />
        <el-select
          v-model="action"
          placeholder="动作（可选）"
          clearable
          filterable
          style="width: 240px"
          @change="search"
        >
          <el-option
            v-for="item in ACTION_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-input
          v-model="merchantId"
          placeholder="商户 ID（可选）"
          clearable
          style="width: 220px"
          @keyup.enter="search"
        />
        <el-button type="primary" @click="search">查询</el-button>
      </div>

      <el-table v-loading="loading" :data="rows" empty-text="暂无审计记录">
        <el-table-column label="时间" min-width="170">
          <template #default="{ row }">
            <span class="time">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="actor" label="操作人" width="140" />
        <el-table-column label="动作" width="150">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ actionLabel(row.action) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="对象" min-width="240">
          <template #default="{ row }">
            <span class="mono">{{ row.targetType }} · {{ row.targetId }}</span>
          </template>
        </el-table-column>
        <el-table-column label="商户" min-width="220">
          <template #default="{ row }">
            <span class="mono">{{ row.merchantId || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="详情" min-width="240" show-overflow-tooltip>
          <template #default="{ row }">{{ row.detail || '-' }}</template>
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
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'

import PageHeader from '@/components/PageHeader.vue'
import { listAuditLogs } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { AuditLogRow } from '@/api/types'
import { formatTime } from '@/utils/format'

// 动作清单必须与后端 ConsoleAuditRecorder.record(...) 的第 2 个参数、契约 AuditLogRow.action 的 enum
// 三处一致（ADR 0162，scripts/check_audit_actions.py 会校验）。按业务域分组，新增动作时同步补标签。
const ACTION_OPTIONS = [
  // 对账
  { value: 'RECON_BATCH_TRIGGER', label: '触发对账' },
  { value: 'RECON_BATCH_RERUN', label: '重跑批次' },
  { value: 'RECON_TICKET_RESOLVE', label: '处理工单' },
  { value: 'RECON_STATEMENT_IMPORT', label: '导入流水' },
  // 商户与密钥
  { value: 'MERCHANT_CREATE', label: '新建商户' },
  { value: 'MERCHANT_STATUS_UPDATE', label: '启停商户' },
  { value: 'MERCHANT_QUOTA_UPDATE', label: '调整配额' },
  { value: 'CONSOLE_USER_CREATE', label: '新建用户' },
  { value: 'API_KEY_ISSUE', label: '签发密钥' },
  { value: 'API_KEY_ROTATE', label: '轮换密钥' },
  { value: 'API_KEY_REVOKE', label: '吊销密钥' },
  // Webhook
  { value: 'WEBHOOK_CONFIG_UPDATE', label: '更新 Webhook' },
  { value: 'WEBHOOK_DELIVERY_RETRY', label: '重发投递' },
  // 支付、退款与扣款
  { value: 'PAYMENT_CLOSE', label: '关闭支付单' },
  { value: 'PAYMENT_RECOVER', label: '回查支付单' },
  { value: 'REFUND_REPLAY', label: '重放退款' },
  { value: 'CHARGE_RETRY', label: '手动重扣' },
  { value: 'CHARGE_RECOVER', label: '回查扣款' },
  // 人工结案与补账
  { value: 'MANUAL_REVIEW_MARK', label: '标记人工结案' },
  { value: 'MANUAL_REVIEW_REVOKE', label: '撤销人工结案' },
  { value: 'MANUAL_ENTRY_POST', label: '补记账凭证' },
  { value: 'MANUAL_ENTRY_REVERSE', label: '红冲补账凭证' },
  // 账单、订阅与套餐
  { value: 'INVOICE_ISSUE', label: '出账' },
  { value: 'INVOICE_VOID', label: '作废账单' },
  { value: 'SUBSCRIPTION_ACTIVATE', label: '激活订阅' },
  { value: 'SUBSCRIPTION_CANCEL', label: '取消订阅' },
  { value: 'SUBSCRIPTION_PAUSE', label: '暂停订阅' },
  { value: 'SUBSCRIPTION_RESUME', label: '恢复订阅' },
  { value: 'SUBSCRIPTION_PLAN_CHANGE', label: '换套餐' },
  { value: 'SUBSCRIPTION_PLAN_CHANGE_CANCEL', label: '撤销换套餐' },
  { value: 'PLAN_CREATE', label: '新建套餐' },
  { value: 'PLAN_ARCHIVE', label: '归档套餐' },
  { value: 'PLAN_REPRICE', label: '套餐改价' },
  { value: 'PLAN_PRICE_MIGRATE', label: '迁移价目' },
  { value: 'PAYMENT_METHOD_BIND', label: '换卡绑定' },
  // 结算
  { value: 'SETTLEMENT_GENERATE', label: '生成结算批次' },
  { value: 'SETTLEMENT_CONFIRM', label: '确认结算批次' },
  { value: 'SETTLEMENT_SETTLE', label: '结算出账' },
  { value: 'SETTLEMENT_REVERSE', label: '冲红结算批次' },
  { value: 'SETTLEMENT_VOID', label: '作废结算批次' },
  { value: 'SETTLEMENT_STATEMENT', label: '生成结算对账单' },
  { value: 'SETTLEMENT_MONTH_STATEMENT', label: '生成月度对账单' },
  { value: 'SETTLEMENT_MONTH_STATEMENT_BATCH', label: '月度批量出单' },
  { value: 'SETTLEMENT_MONTH_STATEMENT_EXPORT', label: '导出月度对账单' },
  // 会话（ADR 0195）
  { value: 'CONSOLE_LOGIN', label: '登录' },
  { value: 'CONSOLE_LOGOUT', label: '登出' }
]

const actor = ref('')
const action = ref('')
const merchantId = ref('')
const page = ref(0)
const size = ref(20)
const total = ref(0)
const rows = ref<AuditLogRow[]>([])
const loading = ref(false)

function actionLabel(value: string): string {
  return ACTION_OPTIONS.find((item) => item.value === value)?.label ?? value
}

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await listAuditLogs({
      page: page.value,
      size: size.value,
      actor: actor.value.trim() || undefined,
      action: action.value || undefined,
      merchantId: merchantId.value.trim() || undefined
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

onMounted(load)
</script>

<style scoped>
.filters {
  display: flex;
  gap: 12px;
  align-items: center;
  margin-bottom: 16px;
}
</style>
