import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { getRefundDetailMock, pushMock } = vi.hoisted(() => ({
  getRefundDetailMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ params: { id: 'RF-1' } })
}))

vi.mock('@/api/console', () => ({
  getRefundDetail: getRefundDetailMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import RefundDetailView from './RefundDetailView.vue'

const baseRefund = {
  id: 'RF-1',
  paymentOrderId: 'PO-1',
  merchantId: 'MRC-A',
  merchantOrderNo: 'M-1001',
  amountMinor: 4000,
  currency: 'CNY',
  status: 'SUCCEEDED',
  channelRefundNo: 're_123',
  failureReason: null,
  createdAt: '2026-12-20T10:00:00Z',
  updatedAt: '2026-12-20T10:05:00Z',
  payment: {
    id: 'PO-1',
    merchantOrderNo: 'M-1001',
    amountMinor: 10000,
    refundedMinor: 4000,
    currency: 'CNY',
    status: 'PARTIALLY_REFUNDED',
    provider: 'fake',
    channelTradeNo: 'ch_1',
    createdAt: '2026-12-19T10:00:00Z'
  },
  ledger: {
    entryNo: 'JE-REFUND-RF-1',
    occurredAt: '2026-12-20T10:05:00Z',
    debitMinor: 4000,
    creditMinor: 4000
  }
}

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(RefundDetailView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('RefundDetailView', () => {
  beforeEach(() => {
    getRefundDetailMock.mockReset().mockResolvedValue(baseRefund)
    pushMock.mockReset()
  })

  it('首屏拉取退款详情并展示金额概览', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(getRefundDetailMock).toHaveBeenCalledWith('RF-1')
    const text = wrapper.text()
    expect(text).toContain('RF-1')
    expect(text).toContain('40.00 CNY')
    expect(text).toContain('100.00 CNY')
    expect(text).toContain('可退余额')
    expect(text).toContain('60.00 CNY')
  })

  it('展示来源支付单摘要与渠道信息', async () => {
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('M-1001')
    expect(text).toContain('fake')
    expect(text).toContain('re_123')
  })

  it('有凭证时展示凭证号、借贷合计与平衡状态', async () => {
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('JE-REFUND-RF-1')
    expect(text).toContain('借方合计')
    expect(text).toContain('贷方合计')
    expect(text).toContain('平衡')
  })

  it('凭证借贷不等时标注不平', async () => {
    getRefundDetailMock.mockResolvedValue({
      ...baseRefund,
      ledger: { ...baseRefund.ledger, creditMinor: 3000 }
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('不平')
  })

  it('成功退款却没有凭证时提示可能漏记', async () => {
    getRefundDetailMock.mockResolvedValue({ ...baseRefund, ledger: null })
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('没有找到对应凭证')
    expect(text).toContain('账本巡检')
    expect(text).not.toContain('JE-REFUND-RF-1')
  })

  it('处理中的退款没有凭证属正常，不报警', async () => {
    getRefundDetailMock.mockResolvedValue({ ...baseRefund, status: 'PROCESSING', ledger: null })
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('只有退款成功才会记账')
    expect(text).not.toContain('没有找到对应凭证')
  })

  it('点支付单号跳支付详情，返回回到退款列表', async () => {
    const wrapper = mountView()
    await flushPromises()

    const paymentLink = wrapper.findAll('a, span').find((node) => node.text() === 'PO-1')
    expect(paymentLink).toBeDefined()
    await paymentLink!.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-1' } })

    await wrapper.find('.back-link').trigger('click')
    expect(pushMock).toHaveBeenLastCalledWith({ name: 'refunds' })
  })
})
