import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { getBatchMock, rerunBatchMock, replaceMock } = vi.hoisted(() => ({
  getBatchMock: vi.fn(),
  rerunBatchMock: vi.fn(),
  replaceMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { batchId: 'RB-OLD' } }),
  useRouter: () => ({ push: vi.fn(), replace: replaceMock })
}))

vi.mock('@/api/console', () => ({
  getBatch: getBatchMock,
  rerunBatch: rerunBatchMock,
  downloadBatchItemsCsv: vi.fn(),
  resolveTicket: vi.fn(),
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import ReconciliationDetailView from './ReconciliationDetailView.vue'
import { useAuthStore } from '@/stores/auth'
import type { BatchDetail, RerunBatchResult } from '@/api/types'

function detail(): BatchDetail {
  return {
    batch: {
      id: 'RB-OLD',
      bizDate: '2026-12-21',
      provider: 'fake',
      status: 'COMPLETED',
      totalCount: 3,
      matchedCount: 1,
      diffCount: 2,
      createdAt: '2026-12-21T02:00:00Z',
      completedAt: '2026-12-21T02:00:01Z'
    },
    items: [],
    tickets: []
  }
}

function rerunResult(): RerunBatchResult {
  return {
    batch: { ...detail().batch, id: 'RB-NEW', matchedCount: 3, diffCount: 0 },
    comparison: {
      previousBatchId: 'RB-OLD',
      bizDate: '2026-12-21',
      previousDiffCount: 2,
      diffCount: 0,
      unchangedCount: 0,
      closed: [
        { kind: 'PAYMENT', bizNo: 'PO-A', fromDiffType: 'LOCAL_ONLY', toDiffType: 'MATCHED' },
        { kind: 'PAYMENT', bizNo: 'PO-B', fromDiffType: 'LOCAL_ONLY', toDiffType: 'MATCHED' }
      ],
      opened: [],
      changed: [],
      truncated: false
    }
  }
}

function mountView(admin = true) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const auth = useAuthStore()
  auth.user = {
    id: admin ? 'USR-ADMIN' : 'USR-MERCHANT',
    username: admin ? 'admin' : 'merchant',
    role: admin ? 'PLATFORM_ADMIN' : 'MERCHANT_USER',
    merchantId: admin ? null : 'MRC-A',
    platformAdmin: admin
  }
  return mount(ReconciliationDetailView, {
    global: { plugins: [pinia, ElementPlus], stubs: { teleport: true } }
  })
}

describe('ReconciliationDetailView', () => {
  beforeEach(() => {
    getBatchMock.mockReset().mockResolvedValue(detail())
    rerunBatchMock.mockReset().mockResolvedValue(rerunResult())
    replaceMock.mockReset()
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
  })

  it('重跑后弹出前后对比，并跟着新批次走', async () => {
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '重跑批次')
    await button!.trigger('click')
    await flushPromises()

    expect(rerunBatchMock).toHaveBeenCalledWith('RB-OLD')
    expect(replaceMock).toHaveBeenCalledWith({
      name: 'reconciliation-detail',
      params: { batchId: 'RB-NEW' }
    })
    const text = wrapper.text()
    expect(text).toContain('重跑结果对比')
    expect(text).toContain('PO-A')
    expect(text).toContain('重跑前差异 2')
  })

  it('商户用户看不到重跑入口', async () => {
    const wrapper = mountView(false)
    await flushPromises()

    expect(wrapper.findAll('button').map((item) => item.text())).not.toContain('重跑批次')
  })
})
