import { describe, expect, it, beforeEach, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import { nextTick } from 'vue'
import ReconciliationTicketView from '@/views/ReconciliationTicketView.vue'
import { useAuthStore } from '@/stores/auth'
import type { ReconTicketRow } from '@/api/types'

const { listTicketsMock, resolveTicketsMock, ticketAgingMock, pushMock, routeState } = vi.hoisted(
  () => ({
    listTicketsMock: vi.fn(),
    resolveTicketsMock: vi.fn(),
    ticketAgingMock: vi.fn(),
    pushMock: vi.fn(),
    routeState: { query: {} as Record<string, string> }
  })
)

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => routeState
}))

vi.mock('@/api/console', () => ({
  listTickets: listTicketsMock,
  resolveTickets: resolveTicketsMock,
  getTicketAging: ticketAgingMock,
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
    updatedAt: '2026-12-17T02:00:00Z',
    resolvedBy: 'ops-zhang',
    resolvedAt: '2026-12-17T02:00:00Z'
  }
]

/**
 * 默认按平台管理员挂载：批量处理是 PLATFORM_ADMIN 专属动作（ADR 0073），
 * 商户用户根本看不到入口（ADR 0158）。
 */
function mountView(platformAdmin = true) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().user = {
    id: platformAdmin ? 'USR-ADMIN' : 'USR-MERCHANT',
    username: platformAdmin ? 'admin' : 'merchant',
    role: platformAdmin ? 'PLATFORM_ADMIN' : 'MERCHANT_USER',
    merchantId: platformAdmin ? null : 'MRC-1',
    platformAdmin
  }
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
    resolveTicketsMock.mockReset().mockResolvedValue({ resolved: [], skipped: [], missing: [] })
    ticketAgingMock.mockReset().mockResolvedValue({
      openTickets: 2,
      oldestOpenSeconds: 900000,
      buckets: [
        { bucket: 'LT_1D', tickets: 1, amountMinor: 1000 },
        { bucket: 'D1_3', tickets: 1, amountMinor: 1200 },
        { bucket: 'D3_7', tickets: 0, amountMinor: 0 },
        { bucket: 'GT_7', tickets: 0, amountMinor: 0 }
      ]
    })
    pushMock.mockReset()
    routeState.query = {}
  })

  it('URL 带 status=OPEN 时首屏只拉待处理工单（ADR 0078）', async () => {
    routeState.query = { status: 'OPEN' }
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    await nextTick()

    expect(listTicketsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: 'OPEN',
      diffType: undefined
    })
    expect(wrapper.text()).toContain('PO-1')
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

    // 新增「工单号」列后批次号不再是第一个链接，按文案定位
    const batchLink = wrapper.findAll('.el-link').find((link) => link.text() === 'RB-1')
    await batchLink?.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({
      name: 'reconciliation-detail',
      params: { batchId: 'RB-1' }
    })
  })

  it('点工单号跳转到工单详情，展示的是短号', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()

    const ticketLink = wrapper.findAll('.el-link').find((link) => link.text() === 'RT-1')
    expect(ticketLink).toBeTruthy()
    await ticketLink?.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({
      name: 'reconciliation-ticket-detail',
      params: { ticketId: 'RT-1' }
    })
  })

  it('顶部展示账龄四档与最老等待，0 档也渲染', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    await nextTick()

    expect(ticketAgingMock).toHaveBeenCalled()
    expect(wrapper.text()).toContain('待处理')
    expect(wrapper.text()).toContain('最老等待 10 天')
    expect(wrapper.text()).toContain('不足 1 天')
    expect(wrapper.text()).toContain('1–3 天')
    expect(wrapper.text()).toContain('3–7 天')
    expect(wrapper.text()).toContain('超过 7 天')
    expect(wrapper.text()).toContain('10.00')
    expect(wrapper.text()).toContain('12.00')
  })

  it('没有待处理工单时最老等待显示「当前没有」，不是 0 天', async () => {
    ticketAgingMock.mockResolvedValue({
      openTickets: 0,
      oldestOpenSeconds: null,
      buckets: [
        { bucket: 'LT_1D', tickets: 0, amountMinor: 0 },
        { bucket: 'D1_3', tickets: 0, amountMinor: 0 },
        { bucket: 'D3_7', tickets: 0, amountMinor: 0 },
        { bucket: 'GT_7', tickets: 0, amountMinor: 0 }
      ]
    })
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    await nextTick()

    expect(wrapper.text()).toContain('当前没有待处理工单')
    expect(wrapper.text()).not.toContain('最老等待 0 天')
  })

  it('勾选待处理工单后批量处理：备注必填，提交带 id 列表，toast 三段结果并刷新', async () => {
    resolveTicketsMock.mockResolvedValue({
      resolved: ['RT-1'],
      skipped: ['RT-3'],
      missing: ['RT-9']
    })
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    listTicketsMock.mockClear()

    const table = wrapper.findAllComponents({ name: 'ElTable' })[0]
    table.vm.$emit('selection-change', [tickets[0]])
    await nextTick()

    const batchButton = wrapper.findAll('button').find((item) => item.text().includes('批量处理'))
    expect(batchButton!.attributes('disabled')).toBeUndefined()
    expect(batchButton!.text()).toContain('(1)')
    await batchButton!.trigger('click')
    await flushPromises()

    const dialog = wrapper.findAllComponents({ name: 'ElDialog' })[0]
    expect(dialog.props('modelValue')).toBe(true)
    expect(wrapper.text()).toContain('将处理')
    // 筛选栏也有输入框，处理说明是对话框里的那一个（最后一个）
    const textarea = wrapper.findAllComponents({ name: 'ElInput' }).at(-1)!
    textarea.vm.$emit('update:modelValue', '  渠道账单已核对  ')
    await nextTick()

    const submit = wrapper.findAll('button').find((item) => item.text() === '确认处理')
    await submit!.trigger('click')
    await flushPromises()

    expect(resolveTicketsMock).toHaveBeenCalledWith(['RT-1'], '渠道账单已核对')
    expect(dialog.props('modelValue')).toBe(false)
    expect(listTicketsMock).toHaveBeenCalled()
  })

  it('列表显示处理人与处置时间，OPEN 行显示占位', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()

    const text = wrapper.text()
    expect(text).toContain('处置')
    expect(text).toContain('ops-zhang')
    // 已处理但回填不到处理人的历史工单不能被吞掉处置时间
    expect(text).toMatch(/2026-12-1[67]/)
  })

  it('按处理人筛选时把 resolvedBy 传给接口', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()
    listTicketsMock.mockClear()

    // 筛选栏第一个输入框就是「按处理人筛选」
    const input = wrapper.findAllComponents({ name: 'ElInput' })[0]
    input.vm.$emit('update:modelValue', ' ops-zhang ')
    input.vm.$emit('change')
    await flushPromises()

    expect(listTicketsMock).toHaveBeenCalledWith(
      expect.objectContaining({ resolvedBy: 'ops-zhang' })
    )
  })

  it('备注为空时不提交，只提示', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()

    wrapper.findAllComponents({ name: 'ElTable' })[0].vm.$emit('selection-change', [tickets[0]])
    await nextTick()
    await wrapper
      .findAll('button')
      .find((item) => item.text().includes('批量处理'))!
      .trigger('click')
    await flushPromises()

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '确认处理')!
      .trigger('click')
    await flushPromises()

    expect(resolveTicketsMock).not.toHaveBeenCalled()
  })

  it('已处理的工单不可勾选，未勾选时批量按钮禁用', async () => {
    const { wrapper } = mountView()
    await vi.dynamicImportSettled()

    const selectionColumn = wrapper.findAllComponents({ name: 'ElTableColumn' })[0]
    const selectable = selectionColumn.props('selectable') as (row: ReconTicketRow) => boolean
    expect(selectable(tickets[0])).toBe(true)
    expect(selectable(tickets[1])).toBe(false)

    const batchButton = wrapper.findAll('button').find((item) => item.text().includes('批量处理'))
    expect(batchButton!.attributes('disabled')).toBeDefined()
  })

  it('商户用户看不到批量处理入口：后端只给平台管理员（ADR 0158）', async () => {
    const { wrapper } = mountView(false)
    await vi.dynamicImportSettled()

    expect(wrapper.findAll('button').some((item) => item.text().includes('批量处理'))).toBe(false)
    // 列表照常可看：商户仍能看到自己商户的差异，只是不能批量关掉
    expect(wrapper.text()).toContain('PO-1')
  })

  it('商户用户即使绕过按钮触发提交也不发请求', async () => {
    const { wrapper } = mountView(false)
    await vi.dynamicImportSettled()
    const table = wrapper.findAllComponents({ name: 'ElTable' })[0]
    table.vm.$emit('selection-change', [tickets[0]])
    await nextTick()

    const vm = wrapper.vm as unknown as {
      openResolve: () => void
      submitResolve: () => Promise<void>
    }
    vm.openResolve()
    await nextTick()
    const textarea = wrapper.findAllComponents({ name: 'ElInput' }).at(-1)!
    textarea.vm.$emit('update:modelValue', '渠道账单已核对')
    await nextTick()
    await vm.submitResolve()
    await flushPromises()

    expect(resolveTicketsMock).not.toHaveBeenCalled()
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
