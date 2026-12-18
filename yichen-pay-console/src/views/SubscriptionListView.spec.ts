import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listSubscriptionsMock, pushMock } = vi.hoisted(() => ({
  listSubscriptionsMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  listSubscriptions: listSubscriptionsMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import SubscriptionListView from './SubscriptionListView.vue'

const subscriptions = [
  {
    id: 'SUB-TRIAL-1',
    merchantId: 'MRC-A',
    customerId: 'C-1',
    planCode: 'PRO',
    amountMinor: 19900,
    currency: 'CNY',
    status: 'TRIALING',
    currentPeriodStart: '2026-12-10T00:00:00Z',
    currentPeriodEnd: '2027-01-09T00:00:00Z',
    trialEnd: '2026-12-23T00:00:00Z',
    cancelAtPeriodEnd: false,
    createdAt: '2026-12-10T00:00:00Z',
    updatedAt: '2026-12-10T00:00:00Z'
  },
  {
    id: 'SUB-CANCEL-2',
    merchantId: 'MRC-A',
    customerId: 'C-2',
    planCode: 'BASIC',
    amountMinor: 9900,
    currency: 'CNY',
    status: 'CANCELED',
    currentPeriodStart: '2026-11-10T00:00:00Z',
    currentPeriodEnd: '2026-12-10T00:00:00Z',
    trialEnd: '2026-11-17T00:00:00Z',
    cancelAtPeriodEnd: true,
    createdAt: '2026-11-10T00:00:00Z',
    updatedAt: '2026-12-12T00:00:00Z'
  }
]

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(SubscriptionListView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('SubscriptionListView', () => {
  beforeEach(() => {
    listSubscriptionsMock
      .mockReset()
      .mockResolvedValue({ items: subscriptions, total: 2, page: 0, size: 20 })
    pushMock.mockReset()
  })

  it('展示订阅状态、账期与分页信息', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listSubscriptionsMock).toHaveBeenCalledWith({
      page: 0,
      size: 20,
      status: undefined,
      customerId: undefined
    })
    expect(wrapper.text()).toContain('C-1')
    expect(wrapper.text()).toContain('试用中')
    expect(wrapper.text()).toContain('已取消')
    expect(wrapper.text()).toContain('到期取消')
    expect(wrapper.text()).toContain('199.00 CNY')
    expect(wrapper.text()).toContain('共 2 条 · 第 1 页 · 每页 20 条')
  })

  it('点账单按钮带上订阅号跳转账单页', async () => {
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '账单')
    await button!.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({
      name: 'invoices',
      query: { subscriptionId: 'SUB-TRIAL-1' }
    })
  })
})
