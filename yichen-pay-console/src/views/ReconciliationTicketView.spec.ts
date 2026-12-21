import { describe, expect, it, beforeEach, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import { nextTick } from 'vue'
import ReconciliationTicketView from '@/views/ReconciliationTicketView.vue'
import type { ReconTicketRow } from '@/api/types'

const { listTicketsMock, pushMock } = vi.hoisted(() => ({
  listTicketsMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  listTickets: listTicketsMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

const tickets: ReconTicketRow[] = [
  {
    id: 'RT-1',
    batchId: 'RB-1',
    bizDate: '2026-12-16',
    provider: 'fake',
    reconItemId: 11,
    kind: 'PAYMENT',
    bizNo: 'PO-1',
    merchantId: 'MRC-1',
    localAmountMinor: 1000,
    channelAmountMinor: null,
    currency: 'CNY',
    localStatus: 'SUCCEEDED',
    channelStatus: null,
    diffType: 'LOCAL_ONLY',
    status: 'OPEN',
    remark: null,
    createdAt: '2026-12-17T01:30:00Z',
    updatedAt: '2026-12-17T01:30:00Z'
  },
  {
    id: 'RT-2',
    batchId: 'RB-2',
    bizDate: '2026-12-15',
    provider: 'stripe',
    reconItemId: 12,
    kind: 'REFUND',
    bizNo: 'RE-2',
    merchantId: 'MRC-1',
    localAmountMinor: 1200,
    channelAmountMinor: 1000,
    currency: 'CNY',
    localStatus: 'SUCCEEDED',
    channelStatus: 'SUCCEEDED',
    diffType: 'AMOUNT_MISMATCH',
    status: 'RESOLVED',
    remark: '已补账',
    createdAt: '2026-12-16T01:30:00Z',
    updatedAt: '2026-12-17T02:00:00Z'
  }
]

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return {
    pinia,
    wrapper: mount(ReconciliationTicketView, {
      global: { plugins: [pinia, ElementPlus] }
    })
  }
}

describe('ReconciliationTicketView', () => {
  beforeEach(() => {
    listTicketsMock
      .mockReset()
      .mockResolvedValue({ items: tickets, total: 2, page: 0, size: 20, totalPages: 1 })
    pushMock.mockReset()
  })

  it('首屏按默认条件拉取工单，展示单号、两侧金额与备注', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    await nextTick()

    expect(listTicketsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      diffType: undefined
    })
    expect(wrapper.text()).toContain('PO-1')
    expect(wrapper.text()).toContain('RE-2')
    expect(wrapper.text()).toContain('10.00 CNY')
    expect(wrapper.text()).toContain('本地独有')
    expect(wrapper.text()).toContain('金额不一致')
    expect(wrapper.text()).toContain('已补账')
    expect(wrapper.text()).toContain('共 2 张工单 · 第 1 页 · 每页 20 条')
    expect(wrapper.text()).toContain('支付')
    expect(wrapper.text()).toContain('退款')
  })

  it('状态筛选回到第一页并按状态重查', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    listTicketsMock.mockClear()

    const select = wrapper.findAllComponents({ name: 'ElSelect' })[0]
    select.vm.$emit('update:modelValue', 'OPEN')
    select.vm.$emit('change', 'OPEN')
    await nextTick()
    await vi.dynamicImportSettled()

    expect(listTicketsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: 'OPEN',
      diffType: undefined
    })
  })

  it('差异类型筛选单独生效', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    listTicketsMock.mockClear()

    const select = wrapper.findAllComponents({ name: 'ElSelect' })[1]
    select.vm.$emit('update:modelValue', 'AMOUNT_MISMATCH')
    select.vm.$emit('change', 'AMOUNT_MISMATCH')
    await nextTick()
    await vi.dynamicImportSettled()

    expect(listTicketsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      diffType: 'AMOUNT_MISMATCH'
    })
  })

  it('点批次号跳转到该批次详情', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()

    await wrapper.findAll('.el-link')[0].trigger('click')

    expect(pushMock).toHaveBeenCalledWith({
      name: 'reconciliation-detail',
      params: { batchId: 'RB-1' }
    })
  })

  it('没有工单时展示空状态', async () => {
    listTicketsMock.mockResolvedValue({ items: [], total: 0, page: 0, size: 20, totalPages: 0 })
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    await nextTick()

    expect(wrapper.text()).toContain('暂无差异工单')
    expect(wrapper.text()).toContain('共 0 张工单')
  })
})
