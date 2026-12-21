import { describe, expect, it, beforeEach, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import ReconciliationTicketDetailView from '@/views/ReconciliationTicketDetailView.vue'
import type { ReconTicketDetail } from '@/api/types'

const { detailMock, pushMock } = vi.hoisted(() => ({
  detailMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ params: { ticketId: 'RT-1' } })
}))

vi.mock('@/api/console', () => ({
  getTicketDetail: detailMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

function detail(overrides: Partial<ReconTicketDetail> = {}): ReconTicketDetail {
  return {
    ticket: {
      id: 'RT-1',
      batchId: 'RB-1',
      bizDate: '2026-12-16',
      provider: 'fake',
      reconItemId: 11,
      kind: 'PAYMENT',
      bizNo: 'PO-1',
      merchantId: 'MRC-1',
      localAmountMinor: 1200,
      channelAmountMinor: null,
      currency: 'CNY',
      localStatus: 'SUCCEEDED',
      channelStatus: null,
      diffType: 'LOCAL_ONLY',
      status: 'RESOLVED',
      remark: '渠道账单已核对',
      createdAt: '2026-12-17T01:30:00Z',
      updatedAt: '2026-12-17T02:00:00Z'
    },
    batch: {
      id: 'RB-1',
      bizDate: '2026-12-16',
      provider: 'fake',
      status: 'COMPLETED',
      totalCount: 3,
      matchedCount: 2,
      diffCount: 1,
      createdAt: '2026-12-17T01:30:00Z',
      completedAt: '2026-12-17T01:31:00Z'
    },
    timeline: [],
    ...overrides
  }
}

function mountView() {
  return mount(ReconciliationTicketDetailView, {
    global: { plugins: [ElementPlus, createPinia()] }
  })
}

describe('ReconciliationTicketDetailView', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    detailMock.mockReset()
    pushMock.mockReset()
  })

  it('展示工单本体与来源批次摘要', async () => {
    detailMock.mockResolvedValue(detail())

    const wrapper = mountView()
    await flushPromises()

    expect(detailMock).toHaveBeenCalledWith('RT-1')
    const text = wrapper.text()
    expect(text).toContain('RT-1')
    expect(text).toContain('渠道账单已核对')
    expect(text).toContain('RB-1')
    // 批次汇总是原始行：3 笔、差异 1 笔原样展示
    expect(text).toContain('3')
    expect(text).toContain('批次汇总是全批次的')
    // 两侧金额分开显示，本地 12.00
    expect(text).toContain('12.00')
  })

  it('未处理工单的空时间线给提示而不是空白', async () => {
    detailMock.mockResolvedValue(detail({ timeline: [] }))

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('尚未处理，处理后在这里留痕')
  })

  it('时间线正序展示动作、操作人与去掉 batch 前缀的说明', async () => {
    detailMock.mockResolvedValue(
      detail({
        timeline: [
          {
            action: 'RECON_TICKET_RESOLVE',
            actor: 'admin',
            detail: 'batch:渠道账单已核对',
            createdAt: '2026-12-17T02:00:00Z'
          }
        ]
      })
    )

    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('处理工单')
    expect(text).toContain('admin')
    expect(text).toContain('渠道账单已核对')
    expect(text).not.toContain('batch:')
  })

  it('命中本地支付单时给链接，点了进支付详情', async () => {
    detailMock.mockResolvedValue({
      ...detail(),
      localOrder: {
        kind: 'PAYMENT',
        orderNo: 'PO-1',
        status: 'SUCCEEDED',
        createdAt: '2026-12-17T01:30:00Z'
      }
    })

    const wrapper = mountView()
    await flushPromises()

    const link = wrapper.findAll('.el-link').find((item) => item.text() === 'PO-1')
    expect(link).toBeTruthy()
    await link?.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-1' } })
  })

  it('本地没有单据时明确说「渠道独有」，不给链接', async () => {
    detailMock.mockResolvedValue({ ...detail(), localOrder: null })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('无本地单（渠道独有）')
    expect(wrapper.findAll('.el-link').some((item) => item.text() === 'PO-1')).toBe(false)
  })

  it('退款工单的本地单跳退款详情', async () => {
    detailMock.mockResolvedValue({
      ...detail(),
      localOrder: {
        kind: 'REFUND',
        orderNo: 'RE-1',
        status: 'SUCCEEDED',
        createdAt: '2026-12-17T01:30:00Z'
      }
    })

    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('.el-link')
      .find((item) => item.text() === 'RE-1')
      ?.trigger('click')

    expect(pushMock).toHaveBeenCalledWith({ name: 'refund-detail', params: { id: 'RE-1' } })
  })

  it('点批次号进批次详情', async () => {
    detailMock.mockResolvedValue(detail())

    const wrapper = mountView()
    await flushPromises()

    await wrapper.findAll('.el-link').at(0)?.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({
      name: 'reconciliation-detail',
      params: { batchId: 'RB-1' }
    })
  })

  it('已处置工单展示处理人与处置时间', async () => {
    detailMock.mockResolvedValue({
      ...detail(),
      ticket: {
        ...detail().ticket,
        resolvedBy: 'ops-zhang',
        resolvedAt: '2026-12-17T03:00:00Z'
      }
    })

    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('处理人')
    expect(text).toContain('ops-zhang')
    expect(text).toContain('处置时间')
  })

  it('回填不到处理人的历史工单标注「历史工单」', async () => {
    detailMock.mockResolvedValue(detail())

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('历史工单')
  })
})
