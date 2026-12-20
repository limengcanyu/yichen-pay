import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listInvoicesMock, getInvoiceSummaryMock, voidInvoiceMock, pushMock, routeQuery } =
  vi.hoisted(() => ({
    listInvoicesMock: vi.fn(),
    getInvoiceSummaryMock: vi.fn(),
    voidInvoiceMock: vi.fn(),
    pushMock: vi.fn(),
    routeQuery: { subscriptionId: 'SUB-9' }
  }))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ query: routeQuery })
}))

vi.mock('@/api/console', () => ({
  listInvoices: listInvoicesMock,
  getInvoiceSummary: getInvoiceSummaryMock,
  voidInvoice: voidInvoiceMock,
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
    kind: 'PERIOD',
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
    kind: 'PRORATION',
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

const summary = {
  totalCount: 3,
  totalAmountMinor: 29900,
  byStatus: [
    { key: 'OPEN', count: 1, amountMinor: 19900 },
    { key: 'PAID', count: 2, amountMinor: 10000 }
  ],
  byKind: [
    { key: 'PERIOD', count: 2, amountMinor: 24900 },
    { key: 'PRORATION', count: 1, amountMinor: 5000 }
  ]
}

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
    getInvoiceSummaryMock.mockReset().mockResolvedValue(summary)
    pushMock.mockReset()
    voidInvoiceMock.mockReset()
  })

  it('带订阅号查询并展示账单状态与收款信息', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listInvoicesMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      kind: undefined,
      subscriptionId: 'SUB-9'
    })
    expect(wrapper.text()).toContain('C-9')
    expect(wrapper.text()).toContain('待支付')
    expect(wrapper.text()).toContain('已支付')
    expect(wrapper.text()).toContain('未收款')
    expect(wrapper.text()).toContain('共 2 条 · 第 1 页 · 每页 20 条')
  })

  it('顶部展示服务端聚合的账单概览，金额不是当页合计', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(getInvoiceSummaryMock).toHaveBeenCalledWith({ kind: undefined, subscriptionId: 'SUB-9' })
    const text = wrapper.text()
    expect(text).toContain('全部账单')
    // 29900 分 = 299.00 元，与两行明细的当页合计（398.00）不同
    expect(text).toContain('299.00')
    expect(text).toContain('199.00')
    expect(text).toContain('100.00')
    expect(text).toContain('50.00')
    expect(text).toContain('3 张')
  })

  it('按类型筛选时带上 kind 参数', async () => {
    const wrapper = mountView()
    await flushPromises()

    const selects = wrapper.findAllComponents({ name: 'ElSelect' })
    // 第二个下拉是账单类型
    selects[1].vm.$emit('update:modelValue', 'PRORATION')
    await flushPromises()

    const search = wrapper.findAll('button').find((item) => item.text() === '查询')
    await search!.trigger('click')
    await flushPromises()

    expect(listInvoicesMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      kind: 'PRORATION',
      subscriptionId: 'SUB-9'
    })
    expect(getInvoiceSummaryMock).toHaveBeenLastCalledWith({
      kind: 'PRORATION',
      subscriptionId: 'SUB-9'
    })
    expect(wrapper.text()).toContain('补差')
  })

  it('点已收款账单的支付单号跳转支付单详情', async () => {
    const wrapper = mountView()
    await flushPromises()

    const link = wrapper.findAll('a').find((item) => item.text().includes('PO-PAID-9'))
    await link!.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-PAID-9' } })
  })

  it('填原因后作废账单并刷新列表', async () => {
    const prompt = vi
      .spyOn(ElMessageBox, 'prompt')
      .mockResolvedValue({ value: '套餐变更，重新出账', action: 'confirm' } as never)
    voidInvoiceMock.mockResolvedValue({ id: 'INV-OPEN-1', status: 'VOID' })
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '作废')
    await button!.trigger('click')
    await flushPromises()

    expect(prompt).toHaveBeenCalled()
    expect(voidInvoiceMock).toHaveBeenCalledWith('INV-OPEN-1', '套餐变更，重新出账')
    expect(listInvoicesMock).toHaveBeenCalledTimes(2)
    prompt.mockRestore()
  })

  it('已支付账单不显示作废，取消输入也不发请求', async () => {
    const prompt = vi.spyOn(ElMessageBox, 'prompt').mockRejectedValue(new Error('cancel'))
    const wrapper = mountView()
    await flushPromises()

    // 只有待支付的 INV-OPEN-1 有作废按钮
    const buttons = wrapper.findAll('button').filter((item) => item.text() === '作废')
    expect(buttons).toHaveLength(1)

    await buttons[0].trigger('click')
    await flushPromises()
    expect(voidInvoiceMock).not.toHaveBeenCalled()
    prompt.mockRestore()
  })
})
