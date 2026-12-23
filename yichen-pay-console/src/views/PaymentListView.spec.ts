import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox, ElRadioGroup, ElTag } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  listPaymentsMock,
  getDailyStatsMock,
  closePaymentMock,
  getStalledPaymentSummaryMock,
  recoverPaymentMock,
  markPaymentReviewedMock,
  revokeManualReviewMock,
  pushMock,
  replaceMock,
  routeState
} = vi.hoisted(() => ({
  listPaymentsMock: vi.fn(),
  getDailyStatsMock: vi.fn(),
  closePaymentMock: vi.fn(),
  getStalledPaymentSummaryMock: vi.fn(),
  recoverPaymentMock: vi.fn(),
  markPaymentReviewedMock: vi.fn(),
  revokeManualReviewMock: vi.fn(),
  pushMock: vi.fn(),
  replaceMock: vi.fn(),
  routeState: { query: {} as Record<string, string> }
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock, replace: replaceMock }),
  useRoute: () => routeState
}))

vi.mock('@/api/console', () => ({
  listPayments: listPaymentsMock,
  getDailyStats: getDailyStatsMock,
  closePayment: closePaymentMock,
  getStalledPaymentSummary: getStalledPaymentSummaryMock,
  recoverPayment: recoverPaymentMock,
  markPaymentReviewed: markPaymentReviewedMock,
  revokeManualReview: revokeManualReviewMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import PaymentListView from './PaymentListView.vue'

const payment = {
  id: 'PO-1',
  merchantId: 'MRC-A',
  merchantOrderNo: 'M-1001',
  amountMinor: 5000,
  currency: 'CNY',
  status: 'SUCCEEDED',
  provider: 'fake',
  channelTradeNo: null,
  refundedMinor: 0,
  createdAt: '2026-12-20T10:00:00Z',
  updatedAt: '2026-12-20T10:00:05Z'
}

function page(items: unknown[] = [payment]) {
  return { items, total: items.length, page: 0, size: 20 }
}

/** 从服务端当天的本地日期往前推 n 天，与组件里的 isoDaysAgo 同一算法。 */
function isoDaysAgo(days: number): string {
  const date = new Date()
  date.setDate(date.getDate() - days)
  const pad = (value: number): string => String(value).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function statDays(count: number, amounts: number[] = [], refunds: number[] = []) {
  return Array.from({ length: count }, (_, i) => ({
    date: isoDaysAgo(count - 1 - i),
    paidCount: amounts[i] ? 1 : 0,
    paidMinor: amounts[i] ?? 0,
    failedCount: 0,
    refundedCount: refunds[i] ? 1 : 0,
    refundedMinor: refunds[i] ?? 0
  }))
}

function dailyView(days: ReturnType<typeof statDays>) {
  return { from: days[0]?.date ?? isoDaysAgo(6), to: isoDaysAgo(0), days }
}

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(PaymentListView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('PaymentListView', () => {
  beforeEach(() => {
    listPaymentsMock.mockReset().mockResolvedValue(page())
    getDailyStatsMock.mockReset().mockResolvedValue(dailyView(statDays(7)))
    closePaymentMock.mockReset().mockResolvedValue({ ...payment, status: 'CLOSED' })
    markPaymentReviewedMock.mockReset()
    revokeManualReviewMock.mockReset()
    getStalledPaymentSummaryMock.mockReset().mockResolvedValue({
      withinWindow: 2,
      parked: 1,
      unreviewed: 1,
      afterHours: 24,
      windowDays: 7,
      stalledBefore: '2026-12-22T10:00:00Z'
    })
    recoverPaymentMock.mockReset().mockResolvedValue({
      orderNo: 'PO-1',
      outcome: 'SUCCEEDED',
      status: 'SUCCEEDED'
    })
    pushMock.mockReset()
    replaceMock.mockReset()
    routeState.query = {}
  })

  it('首屏同时拉支付列表与近 7 天趋势', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listPaymentsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      merchantOrderNo: undefined,
      from: undefined,
      to: undefined
    })
    expect(getDailyStatsMock).toHaveBeenCalledWith({
      from: isoDaysAgo(6),
      to: isoDaysAgo(0)
    })
    expect(wrapper.findAll('.trend-day')).toHaveLength(7)
    expect(wrapper.find('.section-title').text()).toContain('近 7 天')
  })

  it('切到 30 天会按新区间重拉趋势，且列表不重复请求', async () => {
    const wrapper = mountView()
    await flushPromises()
    getDailyStatsMock.mockResolvedValue(dailyView(statDays(30)))

    const group = wrapper.findComponent(ElRadioGroup)
    group.vm.$emit('update:modelValue', 30)
    group.vm.$emit('change', 30)
    await flushPromises()

    expect(getDailyStatsMock).toHaveBeenLastCalledWith({
      from: isoDaysAgo(29),
      to: isoDaysAgo(0)
    })
    expect(wrapper.findAll('.trend-day')).toHaveLength(30)
    expect(wrapper.find('.section-title').text()).toContain('近 30 天')
    expect(listPaymentsMock).toHaveBeenCalledTimes(1)
  })

  it('柱高按区间单日最大值归一，0 值不画柱子', async () => {
    getDailyStatsMock.mockResolvedValue(dailyView(statDays(3, [10000, 0, 5000])))
    const wrapper = mountView()
    await flushPromises()

    const cols = wrapper.findAll('.trend-col')
    expect(cols).toHaveLength(3)
    const heights = cols.map((col) => col.find('.trend-bar.is-paid').attributes('style'))
    expect(heights[0]).toContain('height: 100%')
    expect(heights[1]).toContain('height: 0%')
    expect(heights[2]).toContain('height: 50%')
  })

  it('汇总数字按区间累加，hover 文案给当天精确金额', async () => {
    getDailyStatsMock.mockResolvedValue(
      dailyView([
        {
          date: isoDaysAgo(1),
          paidCount: 2,
          paidMinor: 17000,
          failedCount: 1,
          refundedCount: 0,
          refundedMinor: 0
        },
        {
          date: isoDaysAgo(0),
          paidCount: 1,
          paidMinor: 8000,
          failedCount: 0,
          refundedCount: 1,
          refundedMinor: 3000
        }
      ])
    )
    const wrapper = mountView()
    await flushPromises()

    // 实收与退款按分累加，失败只数笔数
    const values = wrapper.findAll('.trend-total-value').map((node) => node.text())
    expect(values).toEqual(['250.00 元', '1', '30.00 元'])

    const tip = wrapper.findAll('.trend-col')[1].attributes('title') ?? ''
    expect(tip).toContain('实收 80.00 元（1 笔）')
    expect(tip).toContain('退款 30.00 元（1 笔）')

    expect(wrapper.findAll('.trend-fail')).toHaveLength(1)
  })

  it('点实收柱锁定当天：重查带区间、写回地址栏并显示标签', async () => {
    // statDays(3) 的第 2 项（索引 1）是昨天
    const day = isoDaysAgo(1)
    getDailyStatsMock.mockResolvedValue(dailyView(statDays(3, [0, 10000, 0])))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.findAll('.trend-col')[1].find('.trend-bar.is-paid').trigger('click')
    await flushPromises()

    expect(listPaymentsMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      merchantOrderNo: undefined,
      from: day,
      to: day
    })
    expect(replaceMock).toHaveBeenCalledWith({ query: { from: day, to: day } })
    expect(wrapper.findComponent(ElTag).text()).toContain(`仅看 ${day}`)
  })

  it('点退款柱跳退款列表，带同一区间', async () => {
    // statDays(2) 的第 2 项（索引 1）是今天
    const day = isoDaysAgo(0)
    getDailyStatsMock.mockResolvedValue(dailyView(statDays(2, [5000, 0], [0, 3000])))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.findAll('.trend-col')[1].find('.trend-bar.is-refunded').trigger('click')
    await flushPromises()

    expect(pushMock).toHaveBeenCalledWith({ name: 'refunds', query: { from: day, to: day } })
  })

  it('没有数据的那天点柱子不动，避免空结果误导', async () => {
    getDailyStatsMock.mockResolvedValue(dailyView(statDays(3, [10000, 0, 0], [0, 0, 0])))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.findAll('.trend-col')[1].find('.trend-bar.is-paid').trigger('click')
    await flushPromises()

    expect(pushMock).not.toHaveBeenCalled()
    expect(replaceMock).not.toHaveBeenCalled()
    expect(listPaymentsMock).toHaveBeenCalledTimes(1)
  })

  it('从 URL 锁定区间进入，关闭标签回到全量并清掉 query', async () => {
    const from = isoDaysAgo(3)
    const to = isoDaysAgo(1)
    routeState.query = { from, to }
    const wrapper = mountView()
    await flushPromises()

    expect(listPaymentsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      merchantOrderNo: undefined,
      from,
      to
    })
    const tag = wrapper.findComponent(ElTag)
    expect(tag.text()).toContain(`仅看 ${from} ~ ${to}`)

    tag.vm.$emit('close', new MouseEvent('click'))
    await flushPromises()

    expect(replaceMock).toHaveBeenCalledWith({ query: {} })
    expect(listPaymentsMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      merchantOrderNo: undefined,
      from: undefined,
      to: undefined
    })
  })

  it('趋势接口失败只清空趋势区，列表照常展示', async () => {
    getDailyStatsMock.mockRejectedValue(new Error('统计不可用'))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('.trend-col')).toHaveLength(0)
    expect(wrapper.text()).toContain('M-1001')
  })

  it('PAYING 单给「关单」：确认后调用并刷新列表', async () => {
    listPaymentsMock.mockResolvedValue(page([{ ...payment, status: 'PAYING' }]))
    const confirm = vi
      .spyOn(ElMessageBox, 'confirm')
      .mockResolvedValue({ action: 'confirm', value: '' } as never)
    const wrapper = mountView()
    await flushPromises()

    const closeButtons = wrapper.findAll('button').filter((btn) => btn.text() === '关单')
    expect(closeButtons).toHaveLength(1)
    await closeButtons[0].trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(closePaymentMock).toHaveBeenCalledWith('PO-1')
    // 关单后重查，状态与按钮一起刷新
    expect(listPaymentsMock).toHaveBeenCalledTimes(2)
  })

  it('已支付单不给「关单」按钮，避免点了才报 409', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('button').filter((btn) => btn.text() === '关单')).toHaveLength(0)
  })

  it('取消确认不发关单请求', async () => {
    listPaymentsMock.mockResolvedValue(page([{ ...payment, status: 'CREATED' }]))
    vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel')
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('button')
      .filter((btn) => btn.text() === '关单')[0]
      .trigger('click')
    await flushPromises()

    expect(closePaymentMock).not.toHaveBeenCalled()
    expect(listPaymentsMock).toHaveBeenCalledTimes(1)
  })

  it('打开「仅看悬置」：列表带 stalled 参数，摘要给两个数', async () => {
    const wrapper = mountView()
    await flushPromises()

    // 默认关闭时不查摘要：一次 COUNT 没必要每屏都发
    expect(getStalledPaymentSummaryMock).not.toHaveBeenCalled()
    expect(wrapper.find('.stalled-panel').exists()).toBe(false)

    await wrapper.find('.el-switch').trigger('click')
    await flushPromises()

    expect(listPaymentsMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      merchantOrderNo: undefined,
      from: undefined,
      to: undefined,
      stalled: true
    })
    expect(getStalledPaymentSummaryMock).toHaveBeenCalledTimes(1)
    const panel = wrapper.find('.stalled-panel')
    expect(panel.text()).toContain('2')
    expect(panel.text()).toContain('1')
    expect(panel.text()).toContain('24 小时')
    expect(panel.text()).toContain('7 天窗口内')
  })

  it('摘要接口失败只清掉摘要条，列表照常展示', async () => {
    getStalledPaymentSummaryMock.mockRejectedValue(new Error('摘要不可用'))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('.el-switch').trigger('click')
    await flushPromises()

    expect(wrapper.find('.stalled-panel').exists()).toBe(false)
    expect(wrapper.text()).toContain('M-1001')
  })

  it('关掉「仅看悬置」重查时不带 stalled，摘要条收起', async () => {
    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('.el-switch').trigger('click')
    await flushPromises()
    await wrapper.find('.el-switch').trigger('click')
    await flushPromises()

    expect(listPaymentsMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      merchantOrderNo: undefined,
      from: undefined,
      to: undefined
    })
    expect(wrapper.find('.stalled-panel').exists()).toBe(false)
  })

  it('PAYING 且有渠道的单给「立即回查」：确认后调用并刷新', async () => {
    listPaymentsMock.mockResolvedValue(page([{ ...payment, status: 'PAYING' }]))
    const confirm = vi
      .spyOn(ElMessageBox, 'confirm')
      .mockResolvedValue({ action: 'confirm', value: '' } as never)
    const wrapper = mountView()
    await flushPromises()

    const buttons = wrapper.findAll('button').filter((btn) => btn.text() === '立即回查')
    expect(buttons).toHaveLength(1)
    await buttons[0].trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(recoverPaymentMock).toHaveBeenCalledWith('PO-1')
    expect(listPaymentsMock).toHaveBeenCalledTimes(2)
  })

  it('渠道仍无结果时如实提示，并把单据状态照原样说出来', async () => {
    listPaymentsMock.mockResolvedValue(page([{ ...payment, status: 'PAYING' }]))
    recoverPaymentMock.mockResolvedValue({
      orderNo: 'PO-1',
      outcome: 'STILL_UNKNOWN',
      status: 'PAYING'
    })
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue({ action: 'confirm', value: '' } as never)
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('button')
      .filter((btn) => btn.text() === '立即回查')[0]
      .trigger('click')
    await flushPromises()

    expect(recoverPaymentMock).toHaveBeenCalledWith('PO-1')
    // 未知不能提示成功：结论必须与渠道给的 outcome 一致
    expect(document.body.textContent).toContain('STILL_UNKNOWN')
    expect(document.body.textContent).toContain('支付中')
  })

  it('已收口或没有渠道的单不给「立即回查」', async () => {
    listPaymentsMock.mockResolvedValue(
      page([
        { ...payment, status: 'SUCCEEDED' },
        { ...payment, id: 'PO-2', status: 'PAYING', provider: null }
      ])
    )
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('button').filter((btn) => btn.text() === '立即回查')).toHaveLength(0)
  })

  it('点单号进支付详情', async () => {
    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('.id-cell .el-link').trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-1' } })
  })

  it('只有支付中的单给「标记已核对」，已成功的行不给（ADR 0119）', async () => {
    listPaymentsMock.mockResolvedValue(
      page([payment, { ...payment, id: 'PO-2', status: 'PAYING' }])
    )
    const wrapper = mountView()
    await flushPromises()

    const marks = wrapper.findAll('button').filter((item) => item.text() === '标记已核对')
    expect(marks).toHaveLength(1)
  })

  it('结案按支付单号调用接口并刷新列表，单据状态不动', async () => {
    listPaymentsMock.mockResolvedValue(page([{ ...payment, id: 'PO-2', status: 'PAYING' }]))
    markPaymentReviewedMock.mockResolvedValue({ id: '1' })
    const wrapper = mountView()
    await flushPromises()

    const open = wrapper.findAll('button').find((item) => item.text() === '标记已核对')
    await open!.trigger('click')
    await flushPromises()
    const submit = wrapper.findAll('button').filter((item) => item.text() === '结案')
    await submit[0].trigger('click')
    await flushPromises()

    expect(markPaymentReviewedMock).toHaveBeenCalledWith('PO-2', {
      conclusion: 'CHANNEL_CONFIRMED',
      note: undefined
    })
    expect(listPaymentsMock).toHaveBeenCalledTimes(2)
  })
})
