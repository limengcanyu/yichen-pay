import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listInvoicesMock, pushMock, routeQuery } = vi.hoisted(() => ({
  listInvoicesMock: vi.fn(),
  pushMock: vi.fn(),
  routeQuery: { subscriptionId: 'SUB-9' }
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ query: routeQuery })
}))

vi.mock('@/api/console', () => ({
  listInvoices: listInvoicesMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import InvoiceListView from './InvoiceListView.vue'

const invoices = [
  {
    id: 'INV-OPEN-1',
    subscriptionId: 'SUB-9',
    customerId: 'C-9',
    merchantId: 'MRC-A',
    amountMinor: 19900,
    currency: 'CNY',
    status: 'OPEN',
    periodStart: '2026-12-10T00:00:00Z',
    periodEnd: '2027-01-09T00:00:00Z',
    dueAt: '2026-12-17T00:00:00Z',
    paidAt: null,
    paymentOrderId: null,
    createdAt: '2026-12-10T00:00:00Z'
  },
  {
    id: 'INV-PAID-2',
    subscriptionId: 'SUB-9',
    customerId: 'C-9',
    merchantId: 'MRC-A',
    amountMinor: 19900,
    currency: 'CNY',
    status: 'PAID',
    periodStart: '2026-11-10T00:00:00Z',
    periodEnd: '2026-12-09T00:00:00Z',
    dueAt: '2026-11-17T00:00:00Z',
    paidAt: '2026-11-16T08:00:00Z',
    paymentOrderId: 'PO-PAID-9',
    createdAt: '2026-11-10T00:00:00Z'
  }
]

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(InvoiceListView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('InvoiceListView', () => {
  beforeEach(() => {
    listInvoicesMock.mockReset().mockResolvedValue({ items: invoices, total: 2, page: 0, size: 20 })
    pushMock.mockReset()
  })

  it('带订阅号查询并展示账单状态与收款信息', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listInvoicesMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      subscriptionId: 'SUB-9'
    })
    expect(wrapper.text()).toContain('C-9')
    expect(wrapper.text()).toContain('待支付')
    expect(wrapper.text()).toContain('已支付')
    expect(wrapper.text()).toContain('未收款')
    expect(wrapper.text()).toContain('共 2 条 · 第 1 页 · 每页 20 条')
  })

  it('点已收款账单的支付单号跳转支付单详情', async () => {
    const wrapper = mountView()
    await flushPromises()

    const link = wrapper.findAll('a').find((item) => item.text().includes('PO-PAID-9'))
    await link!.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-PAID-9' } })
  })
})
