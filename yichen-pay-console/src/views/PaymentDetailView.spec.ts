import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { getPaymentMock, pushMock } = vi.hoisted(() => ({
  getPaymentMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ params: { id: 'PO-1' } })
}))

vi.mock('@/api/console', () => ({
  getPayment: getPaymentMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import PaymentDetailView from './PaymentDetailView.vue'

const basePayment = {
  id: 'PO-1',
  merchantId: 'MRC-A',
  merchantOrderNo: 'M-1001',
  amountMinor: 10000,
  currency: 'CNY',
  status: 'REFUNDED',
  provider: 'fake',
  channelTradeNo: 'ch_1',
  refundedMinor: 10000,
  createdAt: '2026-12-19T10:00:00Z',
  updatedAt: '2026-12-20T10:05:00Z',
  refunds: [
    {
      id: 'RF-2',
      paymentOrderId: 'PO-1',
      merchantId: 'MRC-A',
      merchantOrderNo: 'M-1001',
      amountMinor: 7000,
      currency: 'CNY',
      status: 'SUCCEEDED',
      channelRefundNo: 're_2',
      failureReason: null,
      createdAt: '2026-12-20T10:05:00Z',
      updatedAt: '2026-12-20T10:05:00Z'
    },
    {
      id: 'RF-1',
      paymentOrderId: 'PO-1',
      merchantId: 'MRC-A',
      merchantOrderNo: 'M-1001',
      amountMinor: 3000,
      currency: 'CNY',
      status: 'SUCCEEDED',
      channelRefundNo: 're_1',
      failureReason: null,
      createdAt: '2026-12-19T11:00:00Z',
      updatedAt: '2026-12-19T11:00:00Z'
    }
  ]
}

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(PaymentDetailView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('PaymentDetailView', () => {
  beforeEach(() => {
    getPaymentMock.mockReset().mockResolvedValue(basePayment)
    pushMock.mockReset()
  })

  it('首屏拉取支付详情并展示金额概览', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(getPaymentMock).toHaveBeenCalledWith('PO-1')
    const text = wrapper.text()
    expect(text).toContain('PO-1')
    expect(text).toContain('100.00 CNY')
    expect(text).toContain('可退余额')
    expect(text).toContain('0.00 CNY')
  })

  it('展示该支付的每一笔退款记录', async () => {
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('退款记录')
    expect(text).toContain('RF-2')
    expect(text).toContain('RF-1')
    expect(text).toContain('70.00 CNY')
    expect(text).toContain('30.00 CNY')
    expect(text).toContain('re_2')
  })

  it('点退款单号跳退款详情', async () => {
    const wrapper = mountView()
    await flushPromises()

    const link = wrapper.findAll('a, span').find((node) => node.text() === 'RF-2')
    expect(link).toBeDefined()
    await link!.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'refund-detail', params: { id: 'RF-2' } })
  })

  it('没退过款时空态写明还没有退款', async () => {
    getPaymentMock.mockResolvedValue({
      ...basePayment,
      status: 'SUCCEEDED',
      refundedMinor: 0,
      refunds: []
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('这笔支付还没有退款')
  })

  it('累计退款大于 0 却没有行时提示去退款列表，不误报成没退过', async () => {
    getPaymentMock.mockResolvedValue({ ...basePayment, refunds: [] })
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('请到退款列表')
    expect(text).not.toContain('这笔支付还没有退款')
  })

  it('点「在退款列表中查看」带上 paymentId 跳转，便于看全被截断的记录', async () => {
    const wrapper = mountView()
    await flushPromises()

    const link = wrapper.findAll('a, span').find((node) => node.text() === '在退款列表中查看')
    expect(link).toBeDefined()
    await link!.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'refunds', query: { paymentId: 'PO-1' } })
  })

  it('返回回到支付单列表', async () => {
    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('.back-link').trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'payments' })
  })
})
