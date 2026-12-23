import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  listChargeAttemptsMock,
  retryChargeAttemptMock,
  recoverChargeAttemptMock,
  resumeSubscriptionMock,
  getChargeAttemptSummaryMock,
  markPaymentReviewedMock,
  revokeManualReviewMock,
  pushMock,
  routeState
} = vi.hoisted(() => ({
  listChargeAttemptsMock: vi.fn(),
  retryChargeAttemptMock: vi.fn(),
  recoverChargeAttemptMock: vi.fn(),
  resumeSubscriptionMock: vi.fn(),
  getChargeAttemptSummaryMock: vi.fn(),
  markPaymentReviewedMock: vi.fn(),
  revokeManualReviewMock: vi.fn(),
  pushMock: vi.fn(),
  routeState: { query: {} as Record<string, string> }
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => routeState
}))

vi.mock('@/api/console', () => ({
  listChargeAttempts: listChargeAttemptsMock,
  retryChargeAttempt: retryChargeAttemptMock,
  recoverChargeAttempt: recoverChargeAttemptMock,
  resumeSubscription: resumeSubscriptionMock,
  getChargeAttemptSummary: getChargeAttemptSummaryMock,
  markPaymentReviewed: markPaymentReviewedMock,
  revokeManualReview: revokeManualReviewMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import ChargeAttemptView from './ChargeAttemptView.vue'
import { useAuthStore } from '@/stores/auth'

const attempts = [
  {
    paymentOrderId: 'PO-FAILED-1',
    invoiceId: 'INV-1',
    subscriptionId: 'SUB-1',
    customerId: 'C-1',
    attemptNo: 1,
    amountMinor: 19900,
    currency: 'CNY',
    provider: 'fake',
    status: 'FAILED',
    channelTradeNo: null,
    failureReason: '渠道扣款失败: card_declined',
    createdAt: '2026-12-17T10:00:00Z',
    updatedAt: '2026-12-17T10:00:00Z'
  },
  {
    paymentOrderId: 'PO-PAID-1',
    invoiceId: 'INV-2',
    subscriptionId: 'SUB-2',
    customerId: 'C-2',
    attemptNo: 1,
    amountMinor: 9900,
    currency: 'CNY',
    provider: 'fake',
    status: 'SUCCEEDED',
    channelTradeNo: 'fake-1',
    failureReason: null,
    createdAt: '2026-12-17T09:00:00Z',
    updatedAt: '2026-12-17T09:00:00Z'
  }
]

function mountView(admin = true) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const auth = useAuthStore()
  auth.user = {
    id: admin ? 'USR-ADMIN' : 'USR-MERCHANT',
    username: admin ? 'admin' : 'merchant',
    role: admin ? 'PLATFORM_ADMIN' : 'MERCHANT_USER',
    merchantId: admin ? null : 'MRC-A',
    platformAdmin: admin
  }
  return mount(ChargeAttemptView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('ChargeAttemptView', () => {
  beforeEach(() => {
    listChargeAttemptsMock
      .mockReset()
      .mockResolvedValue({ items: attempts, total: 2, page: 0, size: 20 })
    retryChargeAttemptMock.mockReset()
    recoverChargeAttemptMock.mockReset()
    resumeSubscriptionMock.mockReset()
    markPaymentReviewedMock.mockReset()
    revokeManualReviewMock.mockReset()
    getChargeAttemptSummaryMock.mockReset().mockResolvedValue({
      stalledInvoices: 0,
      stalledAmountMinor: 0,
      buckets: []
    })
    pushMock.mockReset()
    routeState.query = {}
  })

  it('URL 带 status=FAILED 时首屏按失败筛选（ADR 0078）', async () => {
    routeState.query = { status: 'FAILED' }
    const wrapper = mountView()
    await flushPromises()

    expect(listChargeAttemptsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: 'FAILED',
      invoiceId: undefined
    })
    expect(wrapper.text()).toContain('失败')
  })

  it('顶部按账单展示停滞概览，五个原因固定占位', async () => {
    getChargeAttemptSummaryMock.mockResolvedValue({
      stalledInvoices: 3,
      stalledAmountMinor: 59700,
      buckets: [
        { reason: 'PAUSED', invoices: 1, amountMinor: 19900 },
        { reason: 'IN_FLIGHT', invoices: 0, amountMinor: 0 },
        { reason: 'NO_PAYMENT_METHOD', invoices: 1, amountMinor: 19900 },
        { reason: 'EXHAUSTED', invoices: 1, amountMinor: 19900 },
        { reason: 'RETRY_WAIT', invoices: 0, amountMinor: 0 }
      ]
    })
    const wrapper = mountView()
    await flushPromises()

    expect(getChargeAttemptSummaryMock).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('全部停滞')
    expect(wrapper.text()).toContain('597.00')
    expect(wrapper.text()).toContain('3 张账单')
    // 0 张的原因也占位，文案复用行内停滞原因
    for (const label of ['订阅已暂停', '未绑支付方式', '阶梯已耗尽', '等待重试', '扣款在途']) {
      expect(wrapper.text()).toContain(label)
    }
  })

  it('展示扣款尝试、失败原因与分页信息', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listChargeAttemptsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      invoiceId: undefined
    })
    expect(wrapper.text()).toContain('INV-1')
    expect(wrapper.text()).toContain('渠道扣款失败: card_declined')
    expect(wrapper.text()).toContain('199.00 CNY')
    expect(wrapper.text()).toContain('共 2 条 · 第 1 页 · 每页 20 条')
  })

  it('只有失败尝试显示重扣按钮', async () => {
    const wrapper = mountView()
    await flushPromises()

    const buttons = wrapper.findAll('button').filter((button) => button.text() === '重扣')
    expect(buttons).toHaveLength(1)
  })

  it('点击重扣二次确认后调用接口并刷新列表', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    retryChargeAttemptMock.mockResolvedValue({ paymentOrderId: 'PO-NEW-1', status: 'SUCCEEDED' })
    const wrapper = mountView()
    await flushPromises()

    const retry = wrapper.findAll('button').find((button) => button.text() === '重扣')
    await retry!.trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(retryChargeAttemptMock).toHaveBeenCalledWith('PO-FAILED-1')
    expect(listChargeAttemptsMock).toHaveBeenCalledTimes(2)
    confirm.mockRestore()
  })

  it('取消确认时不发起重扣', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue(new Error('cancel'))
    const wrapper = mountView()
    await flushPromises()

    const retry = wrapper.findAll('button').find((button) => button.text() === '重扣')
    await retry!.trigger('click')
    await flushPromises()

    expect(retryChargeAttemptMock).not.toHaveBeenCalled()
    confirm.mockRestore()
  })

  it('商户用户只读，不显示重扣按钮', async () => {
    const wrapper = mountView(false)
    await flushPromises()

    expect(wrapper.text()).toContain('INV-1')
    const buttons = wrapper.findAll('button').filter((button) => button.text() === '重扣')
    expect(buttons).toHaveLength(0)
  })

  it('没有尝试时展示空状态', async () => {
    listChargeAttemptsMock.mockResolvedValue({ items: [], total: 0, page: 0, size: 20 })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('暂无扣款尝试')
    expect(wrapper.text()).toContain('共 0 条')
  })

  it('订阅已暂停的失败尝试不显示重扣，改为暂停冻结标记', async () => {
    listChargeAttemptsMock.mockResolvedValue({
      items: [
        {
          ...attempts[0],
          subscriptionStatus: 'PAUSED',
          stallReason: 'PAUSED'
        },
        {
          ...attempts[1],
          subscriptionStatus: 'ACTIVE'
        }
      ],
      total: 2,
      page: 0,
      size: 20
    })
    const wrapper = mountView()
    await flushPromises()

    const buttons = wrapper.findAll('button').filter((button) => button.text() === '重扣')
    expect(buttons).toHaveLength(0)
    expect(wrapper.text()).toContain('订阅已暂停')
    expect(wrapper.findAll('button').some((button) => button.text() === '恢复订阅')).toBe(true)
    // 正常订阅的已成功尝试不额外打状态标签
    expect(wrapper.text()).toContain('正常')
  })

  it('缺支付方式与阶梯耗尽的失败尝试标出原因，缺支付方式不给重扣', async () => {
    listChargeAttemptsMock.mockResolvedValue({
      items: [
        { ...attempts[0], subscriptionStatus: 'ACTIVE', stallReason: 'NO_PAYMENT_METHOD' },
        {
          ...attempts[0],
          paymentOrderId: 'PO-FAILED-2',
          status: 'FAILED',
          subscriptionStatus: 'PAST_DUE',
          stallReason: 'EXHAUSTED'
        }
      ],
      total: 2,
      page: 0,
      size: 20
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('未绑支付方式')
    expect(wrapper.findAll('button').some((button) => button.text() === '去绑卡')).toBe(true)
    expect(wrapper.text()).toContain('阶梯已耗尽')
    const buttons = wrapper.findAll('button').filter((button) => button.text() === '重扣')
    // 只有阶梯耗尽的行还留着人工重扣入口
    expect(buttons).toHaveLength(1)
  })

  it('暂停行点「恢复订阅」确认后恢复并刷新列表', async () => {
    listChargeAttemptsMock.mockResolvedValue({
      items: [{ ...attempts[0], subscriptionStatus: 'PAUSED', stallReason: 'PAUSED' }],
      total: 1,
      page: 0,
      size: 20
    })
    resumeSubscriptionMock.mockResolvedValue({ id: 'SUB-1', status: 'ACTIVE' })
    const wrapper = mountView()
    await flushPromises()

    const resume = wrapper.findAll('button').find((button) => button.text() === '恢复订阅')
    expect(resume).toBeTruthy()
    await resume!.trigger('click')
    await flushPromises()

    const confirm = Array.from(document.querySelectorAll('.el-message-box button')).find(
      (button) => button.textContent?.trim() === '确认恢复'
    ) as HTMLElement
    expect(confirm).toBeTruthy()
    confirm.click()
    await flushPromises()

    expect(resumeSubscriptionMock).toHaveBeenCalledWith('SUB-1')
    expect(listChargeAttemptsMock).toHaveBeenCalledTimes(2)
  })

  it('缺支付方式行点「去绑卡」跳到订阅详情并带 rebind 参数', async () => {
    listChargeAttemptsMock.mockResolvedValue({
      items: [{ ...attempts[0], subscriptionStatus: 'ACTIVE', stallReason: 'NO_PAYMENT_METHOD' }],
      total: 1,
      page: 0,
      size: 20
    })
    const wrapper = mountView()
    await flushPromises()

    const bind = wrapper.findAll('button').find((button) => button.text() === '去绑卡')
    expect(bind).toBeTruthy()
    await bind!.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({
      name: 'subscription-detail',
      params: { subscriptionId: 'SUB-1' },
      query: { rebind: '1' }
    })
  })

  it('等待重试与在途行只给提示，不给按钮', async () => {
    listChargeAttemptsMock.mockResolvedValue({
      items: [
        { ...attempts[0], subscriptionStatus: 'ACTIVE', stallReason: 'RETRY_WAIT' },
        {
          ...attempts[0],
          paymentOrderId: 'PO-PAYING-1',
          status: 'PAYING',
          subscriptionStatus: 'ACTIVE',
          stallReason: 'IN_FLIGHT'
        }
      ],
      total: 2,
      page: 0,
      size: 20
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('等待重试')
    expect(wrapper.text()).toContain('扣款在途')
    const blockingButtons = wrapper
      .findAll('button')
      .filter((button) => ['重扣', '恢复订阅', '去绑卡'].includes(button.text()))
    expect(blockingButtons).toHaveLength(0)
    // 在途单只给「立即回查」：它只读渠道，不打断任务节奏（ADR 0116）
    const recoverButtons = wrapper
      .findAll('button')
      .filter((button) => button.text() === '立即回查')
    expect(recoverButtons).toHaveLength(1)
  })

  it('结果未知的行给「立即回查」，点击后调接口、按成功提示并刷新列表', async () => {
    listChargeAttemptsMock.mockResolvedValue({
      items: [
        {
          ...attempts[0],
          status: 'PAYING',
          stallReason: 'IN_FLIGHT',
          subscriptionStatus: 'ACTIVE',
          failureReason: null
        }
      ],
      total: 1,
      page: 0,
      size: 20
    })
    recoverChargeAttemptMock.mockResolvedValue({
      paymentOrderId: 'PO-FAILED-1',
      outcome: 'SUCCEEDED',
      status: 'SUCCEEDED'
    })
    const wrapper = mountView(false)
    await flushPromises()

    const recover = wrapper.findAll('button').find((button) => button.text() === '立即回查')
    await recover!.trigger('click')
    await flushPromises()

    expect(recoverChargeAttemptMock).toHaveBeenCalledWith('PO-FAILED-1')
    expect(listChargeAttemptsMock).toHaveBeenCalledTimes(2)
    // 商户用户也能用：回查不动钱
    expect(wrapper.findAll('button').filter((button) => button.text() === '重扣')).toHaveLength(0)
  })

  it('失败与成功的行都不给「立即回查」', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('button').filter((button) => button.text() === '立即回查')).toHaveLength(
      0
    )
  })

  it('扣款在途的尝试也能盖「已核对」（ADR 0119）', async () => {
    listChargeAttemptsMock.mockReset().mockResolvedValue({
      items: [{ ...attempts[0], status: 'PAYING', failureReason: null }, attempts[1]],
      total: 2,
      page: 0,
      size: 20
    })
    const wrapper = mountView()
    await flushPromises()

    const marks = wrapper.findAll('button').filter((item) => item.text() === '标记已核对')
    expect(marks).toHaveLength(1)
  })
})
