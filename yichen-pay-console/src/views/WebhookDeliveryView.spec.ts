import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listMock, summaryMock, retryMock, routeState } = vi.hoisted(() => ({
  listMock: vi.fn(),
  summaryMock: vi.fn(),
  retryMock: vi.fn(),
  routeState: { query: {} as Record<string, string> }
}))

vi.mock('vue-router', () => ({
  useRoute: () => routeState
}))

vi.mock('@/api/console', () => ({
  listWebhookDeliveries: listMock,
  getWebhookDeliverySummary: summaryMock,
  retryWebhookDelivery: retryMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import WebhookDeliveryView from './WebhookDeliveryView.vue'
import type { WebhookDelivery } from '@/api/types'

const deliveries: WebhookDelivery[] = [
  {
    id: 'EVT-0000000000000001',
    merchantId: 'MRC-A',
    aggregateType: 'PAYMENT',
    aggregateId: 'PO-1',
    eventType: 'payment.succeeded',
    status: 'DEAD',
    attempts: 5,
    lastError: 'connect timeout',
    createdAt: '2026-12-21T02:00:00Z',
    sentAt: null
  }
]

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(WebhookDeliveryView, { global: { plugins: [pinia, ElementPlus] } })
}

describe('WebhookDeliveryView', () => {
  beforeEach(() => {
    listMock.mockReset().mockResolvedValue({ items: deliveries, total: 1 })
    summaryMock.mockReset().mockResolvedValue({
      pending: 0,
      sending: 0,
      sent: 0,
      dead: 1,
      oldestPendingCreatedAt: null,
      alerting: false
    })
    retryMock.mockReset()
    routeState.query = {}
  })

  it('首屏不带状态拉取，展示投递记录与失败原因', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listMock).toHaveBeenCalledWith({ page: 0, size: 20, status: undefined })
    expect(wrapper.text()).toContain('payment.succeeded')
    expect(wrapper.text()).toContain('connect timeout')
  })

  it('URL 带 status=DEAD 时首屏按死信筛选（ADR 0078）', async () => {
    routeState.query = { status: 'DEAD' }
    const wrapper = mountView()
    await flushPromises()

    expect(listMock).toHaveBeenCalledWith({ page: 0, size: 20, status: 'DEAD' })
    expect(wrapper.text()).toContain('投递失败')
  })
})
