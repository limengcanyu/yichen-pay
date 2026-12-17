import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia } from 'pinia'
import { nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listBatchesMock, pushMock } = vi.hoisted(() => ({
  listBatchesMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  listBatches: listBatchesMock,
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
    pushMock.mockReset()
  })

  it('展示批次、差异高亮与分页信息', async () => {
    const { wrapper } = mountView()
    await flushPromises()

    expect(listBatchesMock).toHaveBeenCalledWith({ page: 0, size: 20 })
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

  it('没有批次时展示空状态', async () => {
    listBatchesMock.mockResolvedValue({ items: [], total: 0, page: 0, size: 20 })
    const { wrapper } = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('暂无对账批次')
    expect(wrapper.text()).toContain('共 0 个批次')
  })
})
