import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { getInvoiceDetailMock, pushMock } = vi.hoisted(() => ({
  getInvoiceDetailMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ params: { invoiceId: 'INV-1' } })
}))

vi.mock('@/api/console', () => ({
  getInvoiceDetail: getInvoiceDetailMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import InvoiceDetailView from './InvoiceDetailView.vue'

const baseInvoice = {
  id: 'INV-1',
  subscriptionId: 'SUB-1',
  customerId: 'C-1',
  merchantId: 'MRC-A',
  amountMinor: 19900,
  currency: 'CNY',
  status: 'VOID',
  periodStart: '2026-12-01T00:00:00Z',
  periodEnd: '2026-12-31T00:00:00Z',
  dueAt: '2027-01-07T00:00:00Z',
  issuedAt: '2026-12-01T00:00:00Z',
  paidAt: null,
  paymentOrderId: null,
  voidReason: '客户改套餐',
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-03T00:00:00Z',
  subscription: {
    id: 'SUB-1',
    planCode: 'PRO',
    status: 'ACTIVE',
    customerId: 'C-1',
    merchantId: 'MRC-A',
    amountMinor: 19900,
    currency: 'CNY',
    currentPeriodStart: '2026-12-01T00:00:00Z',
    currentPeriodEnd: '2026-12-31T00:00:00Z',
    cancelAtPeriodEnd: false
  },
  chargeAttempts: [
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
    },
    {
      paymentOrderId: 'PO-2',
      invoiceId: 'INV-1',
      subscriptionId: 'SUB-1',
      customerId: 'C-1',
      attemptNo: 2,
      amountMinor: 19900,
      currency: 'CNY',
      provider: 'fake',
      status: 'FAILED',
      channelTradeNo: null,
      failureReason: '余额不足',
      createdAt: '2026-12-03T00:00:00Z',
      updatedAt: '2026-12-03T00:00:00Z'
    }
  ]
}

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(InvoiceDetailView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('InvoiceDetailView', () => {
  beforeEach(() => {
    getInvoiceDetailMock.mockReset().mockResolvedValue(baseInvoice)
    pushMock.mockReset()
  })

  it('首屏拉取账单详情并展示金额、账单语境状态与作废原因', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(getInvoiceDetailMock).toHaveBeenCalledWith('INV-1')
    expect(wrapper.text()).toContain('INV-1')
    expect(wrapper.text()).toContain('199.00 CNY')
    // 账单语境下 VOID 是「已作废」，OPEN 是「待支付」
    expect(wrapper.text()).toContain('已作废')
    expect(wrapper.text()).toContain('客户改套餐')
  })

  it('展示来源订阅摘要', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('PRO')
    expect(wrapper.text()).toContain('来源订阅')
    expect(wrapper.text()).toContain('正常')
  })

  it('按正序展示全部扣款尝试与失败原因', async () => {
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('卡被拒付')
    expect(text).toContain('余额不足')
    const firstIndex = text.indexOf('卡被拒付')
    const secondIndex = text.indexOf('余额不足')
    expect(firstIndex).toBeLessThan(secondIndex)
  })

  it('点订阅号跳订阅详情，点支付单跳支付详情', async () => {
    const wrapper = mountView()
    await flushPromises()

    const subscriptionLink = wrapper.findAll('a, span').find((node) => node.text() === 'SUB-1')
    expect(subscriptionLink).toBeDefined()
    await subscriptionLink!.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({
      name: 'subscription-detail',
      params: { subscriptionId: 'SUB-1' }
    })

    pushMock.mockReset()
    const paymentLink = wrapper.findAll('a, span').find((node) => node.text() === 'PO-1')
    expect(paymentLink).toBeDefined()
    await paymentLink!.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-1' } })
  })

  it('拉取失败时展示空态', async () => {
    getInvoiceDetailMock.mockRejectedValue(new Error('账单不存在'))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('未找到账单')
  })
})
