import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElTag } from 'element-plus'
import { createPinia } from 'pinia'
import { nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listBatchesMock, dailyMock, pushMock, replaceMock, routeState } = vi.hoisted(() => ({
  listBatchesMock: vi.fn(),
  dailyMock: vi.fn(),
  pushMock: vi.fn(),
  replaceMock: vi.fn(),
  routeState: { query: {} as Record<string, string> }
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock, replace: replaceMock }),
  useRoute: () => routeState
}))

vi.mock('@/api/console', () => ({
  listBatches: listBatchesMock,
  getReconciliationDaily: dailyMock,
  triggerReconciliation: vi.fn(),
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import { useAuthStore } from '@/stores/auth'
import ReconciliationListView from './ReconciliationListView.vue'

const batches = [
  {
    id: 'RB-1',
    bizDate: '2026-12-16',
    provider: 'fake',
    status: 'COMPLETED',
    totalCount: 12,
    matchedCount: 12,
    diffCount: 0,
    createdAt: '2026-12-16T01:10:00Z'
  },
  {
    id: 'RB-2',
    bizDate: '2026-12-15',
    provider: 'fake',
    status: 'COMPLETED',
    totalCount: 8,
    matchedCount: 6,
    diffCount: 2,
    createdAt: '2026-12-15T01:10:00Z'
  }
]

/** 第 i 天的日期：count 天里第 i 项（0 最早）。 */
function isoDaysAgo(days: number): string {
  const date = new Date()
  date.setDate(date.getDate() - days)
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function statDays(count: number) {
  return Array.from({ length: count }, (_, i) => ({
    date: isoDaysAgo(count - 1 - i),
    batches: 0,
    matched: 0,
    localOnly: 0,
    channelOnly: 0,
    amountMismatch: 0,
    statusMismatch: 0,
    openTickets: 0
  }))
}

function mountView() {
  const pinia = createPinia()
  const wrapper = mount(ReconciliationListView, {
    global: { plugins: [pinia, ElementPlus] }
  })
  return { wrapper, pinia }
}

describe('ReconciliationListView', () => {
  beforeEach(() => {
    listBatchesMock.mockReset().mockResolvedValue({ items: batches, total: 2, page: 0, size: 20 })
    dailyMock
      .mockReset()
      .mockResolvedValue({ from: isoDaysAgo(6), to: isoDaysAgo(0), days: statDays(7) })
    pushMock.mockReset()
    replaceMock.mockReset()
    routeState.query = {}
  })

  it('展示批次、差异高亮与分页信息', async () => {
    const { wrapper } = mountView()
    await flushPromises()

    expect(listBatchesMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      bizDate: undefined,
      provider: undefined
    })
    expect(wrapper.text()).toContain('RB-1')
    expect(wrapper.text()).toContain('2026-12-16')
    expect(wrapper.text()).toContain('共 2 个批次 · 第 1 页 · 每页 20 条')
    const danger = wrapper.findAll('.text-danger').map((node) => node.text())
    expect(danger).toEqual(['2'])
  })

  it('非平台管理员看不到触发对账入口', async () => {
    const { wrapper, pinia } = mountView()
    await flushPromises()
    const auth = useAuthStore(pinia)
    auth.user = {
      id: 'U-2',
      username: 'merchant',
      role: 'MERCHANT_USER',
      merchantId: 'MRC-1',
      platformAdmin: false
    }
    await nextTick()

    expect(wrapper.text()).not.toContain('触发对账')
  })

  it('平台管理员可看到触发对账入口', async () => {
    const { wrapper, pinia } = mountView()
    await flushPromises()
    const auth = useAuthStore(pinia)
    auth.user = {
      id: 'U-1',
      username: 'admin',
      role: 'PLATFORM_ADMIN',
      platformAdmin: true
    }
    await nextTick()

    expect(wrapper.text()).toContain('触发对账')
  })

  it('点击明细进入批次详情', async () => {
    const { wrapper } = mountView()
    await flushPromises()

    const detail = wrapper.findAll('button').find((button) => button.text() === '明细')
    await detail!.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({
      name: 'reconciliation-detail',
      params: { batchId: 'RB-1' }
    })
  })

  it('趋势区展示合计与各天柱，未处理工单标红点', async () => {
    const days = statDays(7)
    days[3] = {
      ...days[3],
      batches: 2,
      matched: 5,
      localOnly: 3,
      channelOnly: 1,
      amountMismatch: 0,
      statusMismatch: 1,
      openTickets: 2
    }
    days[5] = { ...days[5], batches: 1, matched: 8 }
    dailyMock.mockResolvedValue({ from: days[0].date, to: days[6].date, days })

    const { wrapper } = mountView()
    await flushPromises()

    expect(dailyMock).toHaveBeenCalledWith({ from: isoDaysAgo(6) })
    expect(wrapper.text()).toContain('近 7 天差异趋势')
    expect(wrapper.text()).toContain('本地多')
    expect(wrapper.text()).toContain('已对平')
    // 合计：批次 3、一致 13、差异 5、工单 2
    const totals = wrapper.findAll('.trend-total-value').map((node) => node.text())
    expect(totals).toEqual(['3', '13', '5', '2'])
    expect(wrapper.findAll('.trend-bar.is-dirty')).toHaveLength(1)
    expect(wrapper.findAll('.trend-bar.is-clean')).toHaveLength(1)
    expect(wrapper.findAll('.trend-fail')).toHaveLength(1)
  })

  it('点有批次的柱锁定该业务日并按 bizDate 重查', async () => {
    const days = statDays(7)
    days[6] = { ...days[6], batches: 1, localOnly: 2 }
    dailyMock.mockResolvedValue({ from: days[0].date, to: days[6].date, days })

    const { wrapper } = mountView()
    await flushPromises()
    replaceMock.mockClear()
    listBatchesMock.mockClear()

    await wrapper.findAll('.trend-col')[6].trigger('click')
    await flushPromises()

    expect(replaceMock).toHaveBeenCalledWith({ query: { bizDate: days[6].date } })
    expect(listBatchesMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      bizDate: days[6].date,
      provider: undefined
    })
    expect(wrapper.text()).toContain(`仅看 ${days[6].date} 的业务日`)
  })

  it('没跑对账的那天点柱不动，避免空结果误导', async () => {
    const { wrapper } = mountView()
    await flushPromises()
    replaceMock.mockClear()
    listBatchesMock.mockClear()

    await wrapper.findAll('.trend-col')[2].trigger('click')
    await flushPromises()

    expect(replaceMock).not.toHaveBeenCalled()
    expect(listBatchesMock).not.toHaveBeenCalled()
  })

  it('从 URL 锁定业务日进入，关闭标签回到全部批次', async () => {
    const day = isoDaysAgo(3)
    routeState.query = { bizDate: day }
    const { wrapper } = mountView()
    await flushPromises()

    expect(listBatchesMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      bizDate: day,
      provider: undefined
    })
    expect(wrapper.text()).toContain(`仅看 ${day} 的业务日`)

    const tag = wrapper.findComponent(ElTag)
    tag.vm.$emit('close', new MouseEvent('click'))
    await flushPromises()

    expect(replaceMock).toHaveBeenCalledWith({ query: {} })
    expect(listBatchesMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      bizDate: undefined,
      provider: undefined
    })
  })

  it('没有批次时展示空状态', async () => {
    listBatchesMock.mockResolvedValue({ items: [], total: 0, page: 0, size: 20 })
    const { wrapper } = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('暂无对账批次')
    expect(wrapper.text()).toContain('共 0 个批次')
  })

  it('输入渠道后回到第 1 页、写地址栏并按渠道重查（ADR 0082）', async () => {
    const { wrapper } = mountView()
    await flushPromises()
    replaceMock.mockClear()
    listBatchesMock.mockClear()

    const input = wrapper.findAllComponents({ name: 'ElInput' })[0]
    input.vm.$emit('update:modelValue', ' stripe ')
    input.vm.$emit('change')
    await flushPromises()

    expect(replaceMock).toHaveBeenCalledWith({ query: { provider: 'stripe' } })
    expect(listBatchesMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      bizDate: undefined,
      provider: 'stripe'
    })
  })

  it('从 URL 带渠道进入时首屏就按渠道查，清空回到全量', async () => {
    routeState.query = { provider: 'fake' }
    const { wrapper } = mountView()
    await flushPromises()

    expect(listBatchesMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      bizDate: undefined,
      provider: 'fake'
    })

    const input = wrapper.findAllComponents({ name: 'ElInput' })[0]
    input.vm.$emit('update:modelValue', '')
    input.vm.$emit('clear')
    await flushPromises()

    expect(replaceMock).toHaveBeenLastCalledWith({ query: {} })
    expect(listBatchesMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      bizDate: undefined,
      provider: undefined
    })
  })

  it('业务日与渠道可叠加：两个条件一起写进地址栏', async () => {
    const day = isoDaysAgo(2)
    routeState.query = { bizDate: day }
    const { wrapper } = mountView()
    await flushPromises()
    replaceMock.mockClear()
    listBatchesMock.mockClear()

    const input = wrapper.findAllComponents({ name: 'ElInput' })[0]
    input.vm.$emit('update:modelValue', 'stripe')
    input.vm.$emit('change')
    await flushPromises()

    expect(replaceMock).toHaveBeenCalledWith({ query: { bizDate: day, provider: 'stripe' } })
    expect(listBatchesMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      bizDate: day,
      provider: 'stripe'
    })
  })
})
