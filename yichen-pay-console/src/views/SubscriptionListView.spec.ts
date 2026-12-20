import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  listSubscriptionsMock,
  cancelSubscriptionMock,
  activateSubscriptionMock,
  issueSubscriptionInvoiceMock,
  pauseSubscriptionMock,
  resumeSubscriptionMock,
  pushMock
} = vi.hoisted(() => ({
  listSubscriptionsMock: vi.fn(),
  cancelSubscriptionMock: vi.fn(),
  activateSubscriptionMock: vi.fn(),
  issueSubscriptionInvoiceMock: vi.fn(),
  pauseSubscriptionMock: vi.fn(),
  resumeSubscriptionMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  listSubscriptions: listSubscriptionsMock,
  cancelSubscription: cancelSubscriptionMock,
  activateSubscription: activateSubscriptionMock,
  issueSubscriptionInvoice: issueSubscriptionInvoiceMock,
  pauseSubscription: pauseSubscriptionMock,
  resumeSubscription: resumeSubscriptionMock,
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
    cancelSubscriptionMock.mockReset()
    activateSubscriptionMock.mockReset()
    issueSubscriptionInvoiceMock.mockReset()
    pauseSubscriptionMock.mockReset()
    resumeSubscriptionMock.mockReset()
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

  it('取消正常订阅二次确认后调用接口并刷新列表', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    cancelSubscriptionMock.mockResolvedValue({
      id: 'SUB-TRIAL-1',
      status: 'ACTIVE',
      cancelAtPeriodEnd: true
    })
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '取消')
    await button!.trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(cancelSubscriptionMock).toHaveBeenCalledWith('SUB-TRIAL-1')
    expect(listSubscriptionsMock).toHaveBeenCalledTimes(2)
    confirm.mockRestore()
  })

  it('确认框取消时不发起取消请求', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue(new Error('cancel'))
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '取消')
    await button!.trigger('click')
    await flushPromises()

    expect(cancelSubscriptionMock).not.toHaveBeenCalled()
    confirm.mockRestore()
  })

  it('结束试用按钮只出现在试用中订阅上', async () => {
    const wrapper = mountView()
    await flushPromises()

    const activations = wrapper.findAll('button').filter((item) => item.text() === '结束试用')
    expect(activations).toHaveLength(1)
    // 已取消订阅不再提供取消与出账
    const cancels = wrapper.findAll('button').filter((item) => item.text() === '取消')
    const issues = wrapper.findAll('button').filter((item) => item.text() === '出账')
    expect(cancels).toHaveLength(1)
    expect(issues).toHaveLength(1)
  })

  it('手动出账提示按账单语境展示待支付', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    issueSubscriptionInvoiceMock.mockResolvedValue({
      id: 'INV-9',
      subscriptionId: 'SUB-TRIAL-1',
      status: 'OPEN'
    })
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '出账')
    await button!.trigger('click')
    await flushPromises()

    expect(issueSubscriptionInvoiceMock).toHaveBeenCalledWith('SUB-TRIAL-1')
    expect(document.body.textContent).toContain('待支付')
    confirm.mockRestore()
  })

  it('暂停按钮只给未登记到期取消的正常订阅，确认后调用接口并刷新', async () => {
    listSubscriptionsMock.mockResolvedValue({
      items: [
        {
          ...subscriptions[0],
          id: 'SUB-ACTIVE-3',
          customerId: 'C-3',
          status: 'ACTIVE',
          trialEnd: null,
          cancelAtPeriodEnd: false,
          pausedAt: null
        },
        {
          ...subscriptions[0],
          id: 'SUB-CANCELING-4',
          customerId: 'C-4',
          status: 'ACTIVE',
          trialEnd: null,
          cancelAtPeriodEnd: true
        }
      ],
      total: 2,
      page: 0,
      size: 20
    })
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    pauseSubscriptionMock.mockResolvedValue({ id: 'SUB-ACTIVE-3', status: 'PAUSED' })
    const wrapper = mountView()
    await flushPromises()

    const pauses = wrapper.findAll('button').filter((item) => item.text() === '暂停')
    expect(pauses).toHaveLength(1)

    await pauses[0].trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(pauseSubscriptionMock).toHaveBeenCalledWith('SUB-ACTIVE-3')
    expect(listSubscriptionsMock).toHaveBeenCalledTimes(2)
    confirm.mockRestore()
  })

  it('已暂停订阅展示暂停时间与恢复按钮，且不再给出账入口', async () => {
    listSubscriptionsMock.mockResolvedValue({
      items: [
        {
          ...subscriptions[0],
          id: 'SUB-PAUSED-5',
          customerId: 'C-5',
          status: 'PAUSED',
          trialEnd: null,
          pausedAt: '2026-12-15T00:00:00Z'
        }
      ],
      total: 1,
      page: 0,
      size: 20
    })
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    resumeSubscriptionMock.mockResolvedValue({ id: 'SUB-PAUSED-5', status: 'ACTIVE' })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('已暂停')
    expect(wrapper.text()).toContain('暂停于')
    const labels = wrapper.findAll('button').map((item) => item.text())
    expect(labels).toContain('恢复')
    expect(labels).not.toContain('出账')
    expect(labels).not.toContain('暂停')

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '恢复')!
      .trigger('click')
    await flushPromises()

    expect(resumeSubscriptionMock).toHaveBeenCalledWith('SUB-PAUSED-5')
    expect(listSubscriptionsMock).toHaveBeenCalledTimes(2)
    confirm.mockRestore()
  })
})
