import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  getSubscriptionDetailMock,
  bindSubscriptionPaymentMethodMock,
  changeSubscriptionPlanMock,
  quoteSubscriptionPlanChangeMock,
  cancelSubscriptionPlanChangeMock,
  listPlansMock,
  pushMock,
  routeState
} = vi.hoisted(() => ({
  getSubscriptionDetailMock: vi.fn(),
  bindSubscriptionPaymentMethodMock: vi.fn(),
  changeSubscriptionPlanMock: vi.fn(),
  quoteSubscriptionPlanChangeMock: vi.fn(),
  cancelSubscriptionPlanChangeMock: vi.fn(),
  listPlansMock: vi.fn(),
  pushMock: vi.fn(),
  routeState: { query: {} as Record<string, string> }
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ params: { subscriptionId: 'SUB-1' }, query: routeState.query })
}))

vi.mock('@/api/console', () => ({
  getSubscriptionDetail: getSubscriptionDetailMock,
  bindSubscriptionPaymentMethod: bindSubscriptionPaymentMethodMock,
  changeSubscriptionPlan: changeSubscriptionPlanMock,
  quoteSubscriptionPlanChange: quoteSubscriptionPlanChangeMock,
  cancelSubscriptionPlanChange: cancelSubscriptionPlanChangeMock,
  listPlans: listPlansMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import SubscriptionDetailView from './SubscriptionDetailView.vue'

const baseDetail = {
  id: 'SUB-1',
  merchantId: 'MRC-A',
  customerId: 'C-1',
  planCode: 'PRO',
  amountMinor: 19900,
  currency: 'CNY',
  status: 'ACTIVE',
  currentPeriodStart: '2026-12-01T00:00:00Z',
  currentPeriodEnd: '2026-12-31T00:00:00Z',
  trialEnd: '2026-12-05T00:00:00Z',
  periodUnit: 'MONTH',
  periodLength: 1,
  periodAnchorDay: 31,
  cancelAtPeriodEnd: false,
  createdAt: '2026-11-20T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  paymentMethod: {
    id: 'PM-1',
    provider: 'fake',
    brand: 'visa',
    last4: '4242',
    expMonth: 12,
    expYear: 2030,
    status: 'ACTIVE',
    createdAt: '2026-11-21T00:00:00Z',
    // 后端不该返回 token；这里塞一个，验证页面不会把它渲染出来
    token: 'tok_secret_value'
  },
  stats: { total: 3, open: 1, paid: 2, voided: 0, failedAttempts: 2 },
  recentInvoices: [
    {
      id: 'INV-1',
      subscriptionId: 'SUB-1',
      customerId: 'C-1',
      merchantId: 'MRC-A',
      amountMinor: 19900,
      currency: 'CNY',
      status: 'OPEN',
      periodStart: '2026-12-01T00:00:00Z',
      periodEnd: '2026-12-31T00:00:00Z',
      dueAt: '2027-01-07T00:00:00Z',
      paidAt: null,
      paymentOrderId: null,
      createdAt: '2026-12-01T00:00:00Z'
    }
  ],
  recentChargeAttempts: [
    {
      paymentOrderId: 'PO-1',
      invoiceId: 'INV-1',
      subscriptionId: 'SUB-1',
      customerId: 'C-1',
      attemptNo: 1,
      amountMinor: 19900,
      currency: 'CNY',
      provider: 'fake',
      status: 'FAILED',
      channelTradeNo: null,
      failureReason: '卡被拒付',
      createdAt: '2026-12-02T00:00:00Z',
      updatedAt: '2026-12-02T00:00:00Z'
    }
  ]
}

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(SubscriptionDetailView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('SubscriptionDetailView', () => {
  beforeEach(() => {
    routeState.query = {}
    getSubscriptionDetailMock.mockReset().mockResolvedValue(baseDetail)
    bindSubscriptionPaymentMethodMock.mockReset()
    changeSubscriptionPlanMock.mockReset()
    quoteSubscriptionPlanChangeMock.mockReset()
    cancelSubscriptionPlanChangeMock.mockReset()
    listPlansMock.mockReset()
    pushMock.mockReset()
  })

  it('首屏拉取订阅详情并展示套餐、统计与脱敏支付方式', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(getSubscriptionDetailMock).toHaveBeenCalledWith('SUB-1')
    expect(wrapper.text()).toContain('SUB-1')
    expect(wrapper.text()).toContain('PRO')
    expect(wrapper.text()).toContain('199.00 CNY')
    // 统计块：总数 3、待支付 1、失败扣款 2
    expect(wrapper.text()).toContain('账单总数')
    expect(wrapper.text()).toContain('visa **** 4242')
    expect(wrapper.text()).toContain('12/2030')
    // 自然月账期带锚定日（ADR 0049）
    expect(wrapper.text()).toContain('1 个月（每月 31 日）')
    // 脱敏：token 不能被渲染
    expect(wrapper.text()).not.toContain('tok_secret_value')
  })

  it('存量订阅没有账期快照时说明按当前账期长度滚动', async () => {
    getSubscriptionDetailMock.mockResolvedValue({
      ...baseDetail,
      periodUnit: null,
      periodLength: null,
      periodAnchorDay: null
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('按当前账期长度滚动（存量订阅）')
  })

  it('未绑定支付方式时给出提示文案', async () => {
    getSubscriptionDetailMock.mockResolvedValue({ ...baseDetail, paymentMethod: null })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('尚未绑定支付方式')
    expect(wrapper.text()).not.toContain('****')
  })

  it('点账单号与支付单分别跳到账单详情与支付详情', async () => {
    const wrapper = mountView()
    await flushPromises()

    const invoiceLink = wrapper.findAll('a, span').find((node) => node.text() === 'INV-1')
    expect(invoiceLink).toBeDefined()
    await invoiceLink!.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({
      name: 'invoice-detail',
      params: { invoiceId: 'INV-1' }
    })

    pushMock.mockReset()
    const paymentLink = wrapper.findAll('a, span').find((node) => node.text() === 'PO-1')
    expect(paymentLink).toBeDefined()
    await paymentLink!.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-1' } })
  })

  it('换卡对话框提交渠道 token 与脱敏字段，成功后刷新详情', async () => {
    bindSubscriptionPaymentMethodMock.mockResolvedValue({
      id: 'PM-2',
      subscriptionId: 'SUB-1',
      provider: 'fake',
      brand: 'visa',
      last4: '1881',
      expMonth: 7,
      expYear: 2031,
      status: 'ACTIVE',
      createdAt: '2026-12-19T00:00:00Z',
      updatedAt: '2026-12-19T00:00:00Z'
    })
    const wrapper = mountView()
    await flushPromises()

    const rebindButton = wrapper.findAll('button').find((item) => item.text() === '换卡')
    expect(rebindButton).toBeTruthy()
    await rebindButton!.trigger('click')
    await flushPromises()

    const tokenInput = wrapper
      .findAll('input')
      .find((item) => item.attributes('placeholder')?.includes('tok_visa'))
    expect(tokenInput).toBeDefined()
    await tokenInput!.setValue('tok_new')

    const last4Input = wrapper
      .findAll('input')
      .find((item) => item.attributes('placeholder') === '4242')
    expect(last4Input).toBeDefined()
    await last4Input!.setValue('1881')

    const submit = wrapper.findAll('button').find((item) => item.text() === '确认换卡')
    expect(submit).toBeTruthy()
    await submit!.trigger('click')
    await flushPromises()

    expect(bindSubscriptionPaymentMethodMock).toHaveBeenCalledWith(
      'SUB-1',
      expect.objectContaining({ provider: 'fake', token: 'tok_new', last4: '1881' })
    )
    // 成功后重新拉详情，页面不保留 token
    expect(getSubscriptionDetailMock).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).not.toContain('tok_new')
  })

  it('未绑定支付方式时按钮文案是「绑定支付方式」', async () => {
    getSubscriptionDetailMock.mockResolvedValue({ ...baseDetail, paymentMethod: null })
    const wrapper = mountView()
    await flushPromises()

    const labels = wrapper.findAll('button').map((item) => item.text())
    expect(labels).toContain('绑定支付方式')
    expect(labels).not.toContain('换卡')
  })

  it('拉取失败时展示空态', async () => {
    getSubscriptionDetailMock.mockRejectedValue(new Error('订阅不存在'))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('未找到订阅')
  })

  it('有待生效变更时展示目标套餐、金额与生效时间', async () => {
    getSubscriptionDetailMock.mockResolvedValue({
      ...baseDetail,
      pendingPlanCode: 'TEAM',
      pendingAmountMinor: 29900,
      pendingEffectiveAt: '2026-12-31T00:00:00Z'
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('待生效套餐')
    expect(wrapper.text()).toContain('TEAM')
    expect(wrapper.text()).toContain('299.00 CNY')
    expect(wrapper.text()).toContain('生效时间')
  })

  it('换套餐对话框只列在售且排除当前套餐，提交目标套餐后刷新详情', async () => {
    listPlansMock.mockResolvedValue({
      items: [
        { id: 'PLAN-PRO', code: 'PRO', name: '专业版', amountMinor: 19900, currency: 'CNY' },
        { id: 'PLAN-TEAM', code: 'TEAM', name: '团队版', amountMinor: 29900, currency: 'CNY' }
      ],
      total: 2,
      page: 0,
      size: 50
    })
    changeSubscriptionPlanMock.mockResolvedValue({
      ...baseDetail,
      pendingPlanCode: 'TEAM',
      pendingAmountMinor: 29900,
      pendingEffectiveAt: '2026-12-31T00:00:00Z'
    })
    const wrapper = mountView()
    await flushPromises()

    const changeButton = wrapper.findAll('button').find((item) => item.text() === '换套餐')
    expect(changeButton).toBeTruthy()
    await changeButton!.trigger('click')
    await flushPromises()

    quoteSubscriptionPlanChangeMock.mockResolvedValue({
      effective: 'NOW',
      currentAmountMinor: 19900,
      newAmountMinor: 29900,
      prorationAmountMinor: 5000,
      refundAmountMinor: 0,
      currency: 'CNY',
      effectiveAt: '2026-12-16T00:00:00Z'
    })
    expect(listPlansMock).toHaveBeenCalledWith({ page: 0, size: 50, status: 'ACTIVE' })
    const optionLabels = wrapper
      .findAllComponents({ name: 'ElOption' })
      .map((item) => item.props('label'))
    // 当前套餐 PRO 不出现在选项里
    expect(optionLabels).not.toContain('PRO · 专业版')
    expect(optionLabels).toContain('TEAM · 团队版')

    const select = wrapper.findComponent({ name: 'ElSelect' })
    expect(select.exists()).toBe(true)
    select.vm.$emit('update:modelValue', 'PLAN-TEAM')
    await flushPromises()

    expect(quoteSubscriptionPlanChangeMock).toHaveBeenCalledWith('SUB-1', 'PLAN-TEAM')
    expect(wrapper.text()).toContain('立即生效')
    expect(wrapper.text()).toContain('50.00 CNY')

    const submit = wrapper.findAll('button').find((item) => item.text() === '确认换套餐')
    expect(submit).toBeTruthy()
    await submit!.trigger('click')
    await flushPromises()

    expect(changeSubscriptionPlanMock).toHaveBeenCalledWith('SUB-1', 'PLAN-TEAM')
    expect(getSubscriptionDetailMock).toHaveBeenCalledTimes(2)
  })

  it('降级报价展示下一账期生效且不补差', async () => {
    listPlansMock.mockResolvedValue({
      items: [
        { id: 'PLAN-BASIC', code: 'BASIC', name: '基础版', amountMinor: 4900, currency: 'CNY' }
      ],
      total: 1,
      page: 0,
      size: 50
    })
    quoteSubscriptionPlanChangeMock.mockResolvedValue({
      effective: 'NEXT_PERIOD',
      currentAmountMinor: 19900,
      newAmountMinor: 4900,
      prorationAmountMinor: 0,
      refundAmountMinor: 0,
      currency: 'CNY',
      effectiveAt: '2026-12-31T00:00:00Z'
    })
    const wrapper = mountView()
    await flushPromises()

    const changeButton = wrapper.findAll('button').find((item) => item.text() === '换套餐')
    await changeButton!.trigger('click')
    await flushPromises()

    wrapper.findComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'PLAN-BASIC')
    await flushPromises()

    expect(wrapper.text()).toContain('下一账期生效')
    expect(wrapper.text()).toContain('不补差')
  })

  it('降级且当期已支付时报价展示立即生效并退差价', async () => {
    listPlansMock.mockResolvedValue({
      items: [
        { id: 'PLAN-BASIC', code: 'BASIC', name: '基础版', amountMinor: 4900, currency: 'CNY' }
      ],
      total: 1,
      page: 0,
      size: 50
    })
    quoteSubscriptionPlanChangeMock.mockResolvedValue({
      effective: 'NOW_REFUND',
      currentAmountMinor: 19900,
      newAmountMinor: 4900,
      prorationAmountMinor: 0,
      refundAmountMinor: 7500,
      currency: 'CNY',
      effectiveAt: '2026-12-16T00:00:00Z'
    })
    const wrapper = mountView()
    await flushPromises()

    const changeButton = wrapper.findAll('button').find((item) => item.text() === '换套餐')
    await changeButton!.trigger('click')
    await flushPromises()

    wrapper.findComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'PLAN-BASIC')
    await flushPromises()

    expect(wrapper.text()).toContain('立即生效')
    expect(wrapper.text()).toContain('按剩余时间退')
    expect(wrapper.text()).toContain('75.00 CNY')
  })

  it('待生效行可撤销，撤销后重新拉详情', async () => {
    getSubscriptionDetailMock.mockResolvedValueOnce({
      ...baseDetail,
      pendingPlanCode: 'TEAM',
      pendingAmountMinor: 29900,
      pendingEffectiveAt: '2026-12-31T00:00:00Z'
    })
    getSubscriptionDetailMock.mockResolvedValue(baseDetail)
    cancelSubscriptionPlanChangeMock.mockResolvedValue(baseDetail)
    const wrapper = mountView()
    await flushPromises()

    const cancelButton = wrapper.findAll('button').find((item) => item.text() === '撤销')
    expect(cancelButton).toBeTruthy()
    await cancelButton!.trigger('click')
    await flushPromises()

    // ElMessageBox 的确认按钮走 DOM 点击（文案随 locale 变化，按主按钮定位）
    const confirm = document.querySelector(
      '.el-message-box__btns .el-button--primary'
    ) as HTMLElement | null
    expect(confirm).toBeTruthy()
    confirm!.click()
    await flushPromises()

    expect(cancelSubscriptionPlanChangeMock).toHaveBeenCalledWith('SUB-1')
    expect(getSubscriptionDetailMock).toHaveBeenCalledTimes(2)
  })

  it('逾期订阅不展示换套餐入口', async () => {
    getSubscriptionDetailMock.mockResolvedValue({ ...baseDetail, status: 'PAST_DUE' })
    const wrapper = mountView()
    await flushPromises()

    const labels = wrapper.findAll('button').map((item) => item.text())
    expect(labels).not.toContain('换套餐')
  })

  it('已暂停订阅展示暂停于时间', async () => {
    getSubscriptionDetailMock.mockResolvedValue({
      ...baseDetail,
      status: 'PAUSED',
      pausedAt: '2026-12-15T08:00:00Z'
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('已暂停')
    expect(wrapper.text()).toContain('暂停于')
  })

  it('暂停订阅提示恢复前不扣款', async () => {
    getSubscriptionDetailMock.mockResolvedValue({ ...baseDetail, status: 'PAUSED' })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('恢复前不会发起扣款')
  })

  it('带 rebind 参数进来时自动打开换卡对话框但不提交', async () => {
    routeState.query = { rebind: '1' }
    const wrapper = mountView()
    await flushPromises()

    // 对话框已打开：能直接看到 token 输入框与确认按钮，但没有发生过提交
    const tokenInput = wrapper
      .findAll('input')
      .find((item) => item.attributes('placeholder')?.includes('tok_visa'))
    expect(tokenInput).toBeDefined()
    expect(wrapper.findAll('button').some((item) => item.text() === '确认换卡')).toBe(true)
    expect(bindSubscriptionPaymentMethodMock).not.toHaveBeenCalled()
  })
})
