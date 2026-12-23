import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { markPaymentMock, markRefundMock, revokeMock } = vi.hoisted(() => ({
  markPaymentMock: vi.fn(),
  markRefundMock: vi.fn(),
  revokeMock: vi.fn()
}))

vi.mock('@/api/console', () => ({
  markPaymentReviewed: markPaymentMock,
  markRefundReviewed: markRefundMock,
  revokeManualReview: revokeMock
}))

import ManualReviewAction from './ManualReviewAction.vue'

/**
 * 结案对话框必须把「这个结论会让单据退出自动重放」说清楚（ADR 0121）。
 *
 * 这里只覆盖默认结论与提交链路：结论切换靠 el-select 的下拉渲染，端到端代价高；
 * 端局语义本身由后端 `ManualReviewStopsRetryIntegrationTest` 与台账徽标用例把关。
 */
/**
 * el-select 在 dialog + teleport stub 下会触发 `Maximum recursive updates exceeded`（Element Plus
 * 已知的受控渲染问题）。本 spec 不需要真的展开下拉，换成展示 label 的桩即可，
 * 结论切换的行为由后端用例与台账徽标用例把关。
 */
const SelectStub = {
  props: ['modelValue'],
  emits: ['update:modelValue'],
  template: '<div class="select-stub"><slot /></div>'
}
const OptionStub = {
  props: ['label', 'value'],
  template: '<span class="option-stub">{{ label }}</span>'
}

function mountAction(targetType: 'PAYMENT' | 'REFUND' = 'PAYMENT') {
  return mount(ManualReviewAction, {
    props: { review: null, targetType, targetId: 'PO-1' },
    global: {
      plugins: [ElementPlus],
      stubs: { teleport: true, ElSelect: SelectStub, ElOption: OptionStub }
    }
  })
}

async function openDialog(wrapper: ReturnType<typeof mountAction>) {
  const trigger = wrapper.findAll('button').find((button) => button.text().includes('标记已核对'))
  expect(trigger).toBeTruthy()
  await trigger!.trigger('click')
  await flushPromises()
}

describe('ManualReviewAction', () => {
  beforeEach(() => {
    markPaymentMock.mockReset().mockResolvedValue({})
    markRefundMock.mockReset().mockResolvedValue({})
    revokeMock.mockReset()
    vi.restoreAllMocks()
  })

  it('打开对话框就说明默认结论对自动重放的影响', async () => {
    const wrapper = mountAction()
    await openDialog(wrapper)

    const text = wrapper.text()
    expect(text).toContain('核对结论')
    expect(text).toContain('仍参与自动重放')
    expect(text).not.toContain('终局')
  })

  it('提交默认结论走支付单端点，提示里说明仍在参与自动重放', async () => {
    const success = vi.spyOn(ElMessage, 'success').mockReturnValue({} as never)
    const wrapper = mountAction()
    await openDialog(wrapper)

    const submit = wrapper.findAll('button').find((button) => button.text() === '结案')
    expect(submit).toBeTruthy()
    await submit!.trigger('click')
    await flushPromises()

    expect(markPaymentMock).toHaveBeenCalledWith('PO-1', {
      conclusion: 'CHANNEL_CONFIRMED',
      note: undefined
    })
    expect(success).toHaveBeenCalledWith('已标记结案，单据状态未改，仍参与自动重放')
  })

  it('退款单结案走退款端点', async () => {
    const wrapper = mountAction('REFUND')
    await openDialog(wrapper)

    const submit = wrapper.findAll('button').find((button) => button.text() === '结案')
    await submit!.trigger('click')
    await flushPromises()

    expect(markRefundMock).toHaveBeenCalledTimes(1)
    expect(markPaymentMock).not.toHaveBeenCalled()
  })
})
