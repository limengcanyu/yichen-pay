import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox, ElTag } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  listRefundsMock,
  replayRefundMock,
  markRefundReviewedMock,
  revokeManualReviewMock,
  pushMock,
  replaceMock,
  routeState
} = vi.hoisted(() => ({
  listRefundsMock: vi.fn(),
  replayRefundMock: vi.fn(),
  markRefundReviewedMock: vi.fn(),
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
  listRefunds: listRefundsMock,
  replayRefund: replayRefundMock,
  markRefundReviewed: markRefundReviewedMock,
  revokeManualReview: revokeManualReviewMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import RefundListView from './RefundListView.vue'

const row = {
  id: 'RF-1',
  paymentOrderId: 'PO-1',
  merchantId: 'MRC-A',
  merchantOrderNo: 'M-1001',
  amountMinor: 3000,
  currency: 'CNY',
  status: 'SUCCEEDED',
  channelRefundNo: 're_1',
  failureReason: null,
  createdAt: '2026-12-20T10:00:00Z',
  updatedAt: '2026-12-20T10:05:00Z'
}

function page(items: unknown[] = [row]) {
  return { items, total: items.length, page: 0, size: 20 }
}

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(RefundListView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('RefundListView', () => {
  beforeEach(() => {
    listRefundsMock.mockReset().mockResolvedValue(page())
    replayRefundMock.mockReset()
    markRefundReviewedMock.mockReset()
    revokeManualReviewMock.mockReset()
    pushMock.mockReset()
    replaceMock.mockReset()
    routeState.query = {}
  })

  it('首屏按默认分页拉取并展示退款行', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listRefundsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      paymentId: undefined,
      from: undefined,
      to: undefined
    })
    const text = wrapper.text()
    expect(text).toContain('RF-1'.slice(0, 8))
    expect(text).toContain('共 1 笔')
  })

  it('URL 带 status 时按该状态首查（ADR 0115 从总览下钻退款卡单）', async () => {
    routeState.query = { status: 'PROCESSING' }
    const wrapper = mountView()
    await flushPromises()

    expect(listRefundsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: 'PROCESSING',
      paymentId: undefined,
      from: undefined,
      to: undefined
    })
    expect(wrapper.findComponent({ name: 'ElSelect' }).props('modelValue')).toBe('PROCESSING')
  })

  it('URL 带 paymentId 时请求收窄并显示锁定标签', async () => {
    routeState.query = { paymentId: 'PO-1' }
    const wrapper = mountView()
    await flushPromises()

    expect(listRefundsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      paymentId: 'PO-1',
      from: undefined,
      to: undefined
    })
    expect(wrapper.text()).toContain('仅看支付单')
  })

  it('关闭锁定标签后清空参数并去掉地址栏 query', async () => {
    routeState.query = { paymentId: 'PO-1' }
    const wrapper = mountView()
    await flushPromises()

    // el-tag 的 close 事件签名带 MouseEvent，直接 emit 无参会触发 Vue 的事件校验告警
    wrapper.findComponent(ElTag).vm.$emit('close', new MouseEvent('click'))
    await flushPromises()

    expect(replaceMock).toHaveBeenCalledWith({ query: {} })
    expect(listRefundsMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      paymentId: undefined,
      from: undefined,
      to: undefined
    })
    expect(wrapper.text()).not.toContain('仅看支付单')
  })

  it('锁定时空态文案指向这笔支付，而不是泛化的“暂无”', async () => {
    routeState.query = { paymentId: 'PO-1' }
    listRefundsMock.mockResolvedValue(page([]))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('这笔支付还没有退款')
  })

  it('URL 带日期区间时请求收窄并显示区间标签（单日只显示一天）', async () => {
    routeState.query = { from: '2026-12-15', to: '2026-12-21' }
    const wrapper = mountView()
    await flushPromises()

    expect(listRefundsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      paymentId: undefined,
      from: '2026-12-15',
      to: '2026-12-21'
    })
    expect(wrapper.text()).toContain('仅看 2026-12-15 ~ 2026-12-21')

    routeState.query = { from: '2026-12-20', to: '2026-12-20' }
    const single = mountView()
    await flushPromises()
    expect(single.text()).toContain('仅看 2026-12-20')
    expect(single.text()).not.toContain('2026-12-20 ~ 2026-12-20')
  })

  it('关闭区间标签只清日期，支付单锁定保持不变', async () => {
    routeState.query = { paymentId: 'PO-1', from: '2026-12-20', to: '2026-12-20' }
    const wrapper = mountView()
    await flushPromises()

    const tags = wrapper.findAllComponents(ElTag)
    expect(tags).toHaveLength(2)
    tags[1].vm.$emit('close', new MouseEvent('click'))
    await flushPromises()

    expect(replaceMock).toHaveBeenCalledWith({ query: { paymentId: 'PO-1' } })
    expect(listRefundsMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      paymentId: 'PO-1',
      from: undefined,
      to: undefined
    })
    expect(wrapper.text()).toContain('仅看支付单')
    expect(wrapper.text()).not.toContain('仅看 2026-12-20')
  })

  it('只有处理中的退款显示「立即重放」', async () => {
    listRefundsMock.mockResolvedValue(
      page([row, { ...row, id: 'RF-2', status: 'PROCESSING', channelRefundNo: null }])
    )
    const wrapper = mountView()
    await flushPromises()

    const buttons = wrapper.findAll('button').filter((button) => button.text() === '立即重放')
    expect(buttons).toHaveLength(1)
  })

  it('点击重放二次确认后按该退款单号调用接口并刷新列表', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    listRefundsMock.mockResolvedValue(
      page([{ ...row, status: 'PROCESSING', channelRefundNo: null }])
    )
    replayRefundMock.mockResolvedValue({
      refundId: 'RF-1',
      outcome: 'SUCCEEDED',
      status: 'SUCCEEDED'
    })
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '立即重放')
    await button!.trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(replayRefundMock).toHaveBeenCalledWith('RF-1')
    expect(listRefundsMock).toHaveBeenCalledTimes(2)
    confirm.mockRestore()
  })

  it('取消确认时不发起重放', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue(new Error('cancel'))
    listRefundsMock.mockResolvedValue(
      page([{ ...row, status: 'PROCESSING', channelRefundNo: null }])
    )
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '立即重放')
    await button!.trigger('click')
    await flushPromises()

    expect(replayRefundMock).not.toHaveBeenCalled()
    confirm.mockRestore()
  })

  it('筛选状态后从第一页重新查询', async () => {
    const wrapper = mountView()
    await flushPromises()

    await wrapper.findComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'FAILED')
    await flushPromises()
    const queryButton = wrapper.findAll('button').find((b) => b.text() === '查询')
    await queryButton!.trigger('click')
    await flushPromises()

    expect(listRefundsMock).toHaveBeenLastCalledWith({
      page: 0,
      size: 20,
      status: 'FAILED',
      paymentId: undefined,
      from: undefined,
      to: undefined
    })
  })

  it('处理中的退款可标记结案，已结案的行显示结论徽标与撤销（ADR 0119）', async () => {
    listRefundsMock.mockResolvedValue(
      page([
        { ...row, id: 'RF-2', status: 'PROCESSING', channelRefundNo: null },
        {
          ...row,
          id: 'RF-3',
          status: 'PROCESSING',
          manualReview: {
            id: '1',
            targetType: 'REFUND',
            targetId: 'RF-3',
            conclusion: 'CHANNEL_ABSENT',
            note: '渠道查无此笔',
            actor: 'manualReviewUser',
            createdAt: '2026-12-22T10:00:00Z'
          }
        }
      ])
    )
    const wrapper = mountView()
    await flushPromises()

    // 未结案的处理中单给「标记已核对」；已结案的不再给按钮，改成结论徽标 + 撤销
    expect(wrapper.text()).toContain('标记已核对')
    expect(wrapper.text()).not.toContain('标记已核对标记已核对')
    expect(wrapper.text()).toContain('渠道查无此笔')
    const revoke = wrapper.findAll('button').filter((item) => item.text() === '撤销')
    expect(revoke).toHaveLength(1)
  })

  it('结案提交后调用接口并重新拉列表', async () => {
    listRefundsMock.mockResolvedValue(
      page([{ ...row, id: 'RF-2', status: 'PROCESSING', channelRefundNo: null }])
    )
    markRefundReviewedMock.mockResolvedValue({ id: '1' })
    const wrapper = mountView()
    await flushPromises()

    const open = wrapper.findAll('button').find((item) => item.text() === '标记已核对')
    await open!.trigger('click')
    await flushPromises()

    // 对话框里的「结案」是唯一带 primary 的那颗
    const submit = wrapper.findAll('button').filter((item) => item.text() === '结案')
    await submit[0].trigger('click')
    await flushPromises()

    expect(markRefundReviewedMock).toHaveBeenCalledWith('RF-2', {
      conclusion: 'CHANNEL_CONFIRMED',
      note: undefined
    })
    expect(listRefundsMock).toHaveBeenCalledTimes(2)
  })
})
