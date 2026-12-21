import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { getBatchMock, rerunBatchMock, listRerunLogsMock, replaceMock } = vi.hoisted(() => ({
  getBatchMock: vi.fn(),
  rerunBatchMock: vi.fn(),
  listRerunLogsMock: vi.fn(),
  replaceMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { batchId: 'RB-OLD' } }),
  useRouter: () => ({ push: vi.fn(), replace: replaceMock })
}))

vi.mock('@/api/console', () => ({
  getBatch: getBatchMock,
  rerunBatch: rerunBatchMock,
  listRerunLogs: listRerunLogsMock,
  downloadBatchItemsCsv: vi.fn(),
  resolveTicket: vi.fn(),
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import ReconciliationDetailView from './ReconciliationDetailView.vue'
import { useAuthStore } from '@/stores/auth'
import type { BatchDetail, ReconRerunLog, RerunBatchResult } from '@/api/types'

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

function rerunLogs(): ReconRerunLog[] {
  return [
    {
      id: 2,
      previousBatchId: 'RB-MID',
      newBatchId: 'RB-OLD',
      bizDate: '2026-12-21',
      provider: 'fake',
      previousDiffCount: 4,
      diffCount: 2,
      closedCount: 2,
      openedCount: 0,
      changedCount: 0,
      unchangedCount: 2,
      truncated: false,
      operator: 'admin',
      createdAt: '2026-12-21T03:00:00Z'
    },
    {
      id: 1,
      previousBatchId: 'RB-FIRST',
      newBatchId: 'RB-MID',
      bizDate: '2026-12-21',
      provider: 'fake',
      previousDiffCount: 5,
      diffCount: 4,
      closedCount: 1,
      openedCount: 0,
      changedCount: 0,
      unchangedCount: 4,
      truncated: true,
      operator: 'ops-zhang',
      createdAt: '2026-12-21T02:30:00Z'
    }
  ]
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
    listRerunLogsMock.mockReset().mockResolvedValue(rerunLogs())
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
    // 重跑历史同为管理员视角（ADR 0080）
    expect(wrapper.text()).not.toContain('重跑记录')
    expect(listRerunLogsMock).not.toHaveBeenCalled()
  })

  it('管理员在批次详情里看到该业务日的重跑记录', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listRerunLogsMock).toHaveBeenCalledWith('2026-12-21')
    const text = wrapper.text()
    expect(text).toContain('重跑记录')
    expect(text).toContain('ops-zhang')
    expect(text).toContain('2 / 0 / 0 / 2')
    expect(text).toContain('明细曾截断')
    expect(text).toContain('RB-MID')
  })

  it('重跑记录读取失败时只留空表，不影响批次本体', async () => {
    listRerunLogsMock.mockRejectedValue(new Error('boom'))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('本次业务日尚无重跑记录')
    expect(wrapper.text()).toContain('RB-OLD')
  })
})
