import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElTag } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listRefundsMock, pushMock, replaceMock, routeState } = vi.hoisted(() => ({
  listRefundsMock: vi.fn(),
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
      paymentId: undefined
    })
    const text = wrapper.text()
    expect(text).toContain('RF-1'.slice(0, 8))
    expect(text).toContain('共 1 笔')
  })

  it('URL 带 paymentId 时请求收窄并显示锁定标签', async () => {
    routeState.query = { paymentId: 'PO-1' }
    const wrapper = mountView()
    await flushPromises()

    expect(listRefundsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      paymentId: 'PO-1'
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
      paymentId: undefined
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
      paymentId: undefined
    })
  })
})
