<template>
  <div class="manual-review">
    <template v-if="review">
      <el-tooltip placement="top" :content="tooltip">
        <el-tag size="small" :type="toneOf(review.conclusion)" effect="light">
          {{ labelOf(review.conclusion) }}
        </el-tag>
      </el-tooltip>
      <el-button link type="danger" :loading="revoking" @click="revoke">撤销</el-button>
    </template>
    <el-button v-else link type="primary" @click="visible = true">标记已核对</el-button>

    <el-dialog v-model="visible" :title="`标记已核对 · ${shortId(targetId)}`" width="440px">
      <div class="dialog-body">
        <p class="hint">
          结案不改单据状态，只是把「这笔人已经看过」记下来，让未结案计数与告警停止把它算成待处理。
        </p>
        <el-form label-width="72px">
          <el-form-item label="核对结论">
            <el-select v-model="conclusion" style="width: 100%">
              <el-option
                v-for="item in CONCLUSION_OPTIONS"
                :key="item.value"
                :label="item.label"
                :value="item.value"
              />
            </el-select>
            <div class="conclusion-effect" :class="{ terminal: stopsRetry }">
              {{ conclusionEffect }}
            </div>
          </el-form-item>
          <el-form-item label="备注">
            <el-input
              v-model="note"
              type="textarea"
              :rows="3"
              maxlength="512"
              show-word-limit
              placeholder="可空：渠道流水号、与渠道的沟通结果"
            />
          </el-form-item>
        </el-form>
      </div>
      <template #footer>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="marking" @click="mark">结案</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 人工结案标记的唯一入口（ADR 0119）。
 *
 * <p>三张列表（支付、退款、扣款尝试）共用这个组件：结案不动单据状态，只是把「这笔人已经看过」
 * 记下来，让悬置口径与告警能收口；撤销留痕不物理删，撤销后该单重新回到未结案计数。</p>
 */
import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'

import { markPaymentReviewed, markRefundReviewed, revokeManualReview } from '@/api/console'
import { errorMessage } from '@/api/http'
import type { ManualReviewConclusion, ManualReviewSummary } from '@/api/types'
import { formatTime, shortId } from '@/utils/format'

const props = defineProps<{
  review?: ManualReviewSummary | null
  /** 结案对象类型：决定调哪个端点。 */
  targetType: 'PAYMENT' | 'REFUND'
  targetId: string
}>()

const emit = defineEmits<{ changed: [] }>()

/**
 * 四值结论（ADR 0119 / ADR 0121）：后端只给枚举，人话、配色与**对自动重放的影响**在展示层。
 *
 * <p>「影响」不能省：`CHANNEL_ABSENT` / `MANUAL_SETTLED` 会让这张单退出后台重放，运营必须知道
 * 自己按下去的是「停止自动处理」，不是「让告警闭嘴」。</p>
 */
const CONCLUSION_OPTIONS: {
  value: ManualReviewConclusion
  label: string
  tone: 'success' | 'info' | 'warning' | 'primary'
  effect: string
}[] = [
  {
    value: 'CHANNEL_CONFIRMED',
    label: '渠道已确认',
    tone: 'success' as const,
    effect: '渠道侧确实受理了，单据仍参与自动重放，回写后本地会自己收敛'
  },
  {
    value: 'CHANNEL_ABSENT',
    label: '渠道查无此笔',
    tone: 'warning' as const,
    effect: '终局：单据退出后台自动重放，之后需要人工推平账；撤销结案可恢复'
  },
  {
    value: 'MANUAL_SETTLED',
    label: '线下已了结',
    tone: 'primary' as const,
    effect: '终局：单据退出后台自动重放，避免系统用原单再扣款/再退款一次'
  },
  {
    value: 'OTHER',
    label: '其他',
    tone: 'info' as const,
    effect: '信息不足的兜底，单据仍参与自动重放；尽量选更具体的结论'
  }
]

/** 会停掉自动重放的结论，与后端 `ManualReviewConclusions.TERMINAL` 同源。 */
const TERMINAL_CONCLUSIONS = ['CHANNEL_ABSENT', 'MANUAL_SETTLED']

const visible = ref(false)
const marking = ref(false)
const revoking = ref(false)
const conclusion = ref<ManualReviewConclusion>('CHANNEL_CONFIRMED')
const note = ref('')

function labelOf(value: string): string {
  return CONCLUSION_OPTIONS.find((item) => item.value === value)?.label ?? value
}

function toneOf(value: string): 'success' | 'info' | 'warning' | 'primary' {
  return CONCLUSION_OPTIONS.find((item) => item.value === value)?.tone ?? 'info'
}

const stopsRetry = computed(() => TERMINAL_CONCLUSIONS.includes(conclusion.value))

const conclusionEffect = computed(
  () => CONCLUSION_OPTIONS.find((item) => item.value === conclusion.value)?.effect ?? ''
)

const tooltip = computed(() => {
  const review = props.review
  if (!review) {
    return ''
  }
  const base = `${review.actor} 于 ${formatTime(review.createdAt)} 标记`
  return review.note ? `${base}：${review.note}` : base
})

async function mark(): Promise<void> {
  marking.value = true
  try {
    const payload = { conclusion: conclusion.value, note: note.value || undefined }
    if (props.targetType === 'PAYMENT') {
      await markPaymentReviewed(props.targetId, payload)
    } else {
      await markRefundReviewed(props.targetId, payload)
    }
    ElMessage.success(
      stopsRetry.value
        ? '已标记结案，该单退出后台自动重放（撤销结案可恢复）'
        : '已标记结案，单据状态未改，仍参与自动重放'
    )
    visible.value = false
    note.value = ''
    emit('changed')
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    marking.value = false
  }
}

/** 撤销要填原因：撤销会把这单重新算进待处理与告警，没原因事后说不清为什么又翻回来了。 */
async function revoke(): Promise<void> {
  const review = props.review
  if (!review) {
    return
  }
  let reason = ''
  try {
    const { value } = await ElMessageBox.prompt(
      '撤销后这张单会重新算进未结案口径与告警。请写清原因（1–512 字）。',
      `撤销结案 · ${shortId(props.targetId)}`,
      {
        confirmButtonText: '撤销结案',
        cancelButtonText: '取消',
        inputPlaceholder: '撤销原因',
        inputValidator: (input: string) =>
          input && input.trim().length > 0
            ? input.length <= 512
              ? true
              : '不超过 512 字'
            : '原因必填'
      }
    )
    reason = value
  } catch {
    return
  }
  revoking.value = true
  try {
    await revokeManualReview(review.id, reason)
    ElMessage.success('已撤销结案，该单回到未结案口径')
    emit('changed')
  } catch (e) {
    ElMessage.error(errorMessage(e))
  } finally {
    revoking.value = false
  }
}
</script>

<style scoped>
.manual-review {
  display: flex;
  align-items: center;
  gap: 8px;
}

.conclusion-effect {
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.conclusion-effect.terminal {
  color: var(--el-color-danger);
}

.dialog-body .hint {
  margin: 0 0 12px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.6;
}
</style>
