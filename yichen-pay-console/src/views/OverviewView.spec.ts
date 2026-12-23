import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { getOverviewMock, pushMock } = vi.hoisted(() => ({
  getOverviewMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ path: '/overview', query: {} })
}))

vi.mock('@/api/console', () => ({
  getOverview: getOverviewMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import OverviewView from './OverviewView.vue'
import { useAuthStore } from '@/stores/auth'

function overview(overrides: Record<string, unknown> = {}) {
  return {
    asOf: '2026-12-21T06:00:00Z',
    bizDate: '2026-12-21',
    payments: { total: 12, succeeded: 10, failed: 2, succeededAmountMinor: 128800 },
    refunds: { total: 3, succeeded: 2, failed: 1, succeededAmountMinor: 19900 },
    recon: { openTickets: 2, oldestOpenSeconds: 7200 },
    ledger: { checkedPayments: 10, checkedRefunds: 2, findings: 1 },
    webhook: { pending: 4, dead: 1 },
    charge: { stalledInvoices: 3, stalledAmountMinor: 59700 },
    parked: {
      payments: 1,
      charges: 2,
      refunds: 0,
      reviewedPayments: 0,
      reviewedCharges: 0,
      reviewedRefunds: 0
    },
    manualActions: {
      paymentRecover: { attempts: 2, orders: 1, stillStuck: 1 },
      chargeRecover: { attempts: 0, orders: 0, stillStuck: 0 },
      refundReplay: { attempts: 1, orders: 1, stillStuck: 0 }
    },
    ...overrides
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
  return mount(OverviewView, { global: { plugins: [pinia, ElementPlus] } })
}

describe('OverviewView', () => {
  beforeEach(() => {
    getOverviewMock.mockReset().mockResolvedValue(overview())
    pushMock.mockReset()
  })

  it('七个区块展示今日金额、积压与业务日', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(getOverviewMock).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('业务日 2026-12-21')
    expect(wrapper.text()).toContain('1288.00')
    expect(wrapper.text()).toContain('成功 10 笔 · 失败 2 笔 · 共 12 笔')
    expect(wrapper.text()).toContain('199.00')
    expect(wrapper.text()).toContain('2 张待处理')
    expect(wrapper.text()).toContain('最老等待 2 小时')
    expect(wrapper.text()).toContain('4 待投递')
    expect(wrapper.text()).toContain('3 张账单')
    expect(wrapper.text()).toContain('597.00')
    expect(wrapper.text()).toContain('悬置未收口')
    // 三类悬置合计 1 + 2 + 0
    expect(wrapper.text()).toContain('3 张')
  })

  it('账本有差异时标题显示处数并标红', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('1 处对不上')
    expect(wrapper.text()).toContain('已巡检支付 10 条、退款 2 条')
    expect(wrapper.find('.stat-value.text-danger').exists()).toBe(true)
  })

  it('没有扫到单据时不说成正常', async () => {
    getOverviewMock.mockResolvedValue(
      overview({
        recon: { openTickets: 0, oldestOpenSeconds: null },
        ledger: { checkedPayments: 0, checkedRefunds: 0, findings: 0 }
      })
    )
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('当前没有待处理工单')
    expect(wrapper.text()).toContain('最近无单据可巡检')
  })

  it('三类悬置合计为 0 时不标警告色，>0 时标黄（ADR 0115）', async () => {
    getOverviewMock.mockResolvedValue(overview({ parked: { payments: 0, charges: 0, refunds: 0 } }))
    const parkedCard = (wrapper: ReturnType<typeof mountView>) =>
      wrapper.findAll('.stat-card').find((card) => card.text().includes('悬置未收口'))!

    const clear = mountView()
    await flushPromises()
    expect(parkedCard(clear).find('.stat-value').element.classList.contains('text-warning')).toBe(
      false
    )

    getOverviewMock.mockResolvedValue(overview({ parked: { payments: 0, charges: 1, refunds: 0 } }))
    const pending = mountView()
    await flushPromises()
    expect(parkedCard(pending).find('.stat-value').element.classList.contains('text-warning')).toBe(
      true
    )
  })

  it('人工介入按类展示次数与仍未收敛数（ADR 0118）', async () => {
    const wrapper = mountView()
    await flushPromises()

    const line = wrapper.find('.manual-line')
    expect(line.text()).toContain('近 24h 人工介入')
    expect(line.text()).toContain('支付 2 次 · 仍 1')
    expect(line.text()).toContain('扣款 0 次 · 仍 0')
    expect(line.text()).toContain('退款 1 次 · 仍 0')
  })

  it('窗口内没有人工介入时只说「无」，不摆一串 0', async () => {
    getOverviewMock.mockResolvedValue(
      overview({
        manualActions: {
          paymentRecover: { attempts: 0, orders: 0, stillStuck: 0 },
          chargeRecover: { attempts: 0, orders: 0, stillStuck: 0 },
          refundReplay: { attempts: 0, orders: 0, stillStuck: 0 }
        }
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const line = wrapper.find('.manual-line')
    expect(line.text()).toBe('近 24h 无人工介入')
  })

  it('三类悬置各自下钻到同一口径的列表页（ADR 0115）', async () => {
    const wrapper = mountView()
    await flushPromises()

    const breakdown = wrapper.find('.parked-breakdown')
    const links = breakdown.findAll('.el-link')
    const click = async (index: number) => {
      await links[index].trigger('click')
      return pushMock.mock.calls.at(-1)![0]
    }

    expect(await click(0)).toEqual({ name: 'payments', query: { stalled: '1' } })
    expect(await click(1)).toEqual({ name: 'charge-attempts', query: { status: 'PAYING' } })
    expect(await click(2)).toEqual({ name: 'refunds', query: { status: 'PROCESSING' } })
  })

  it('总览里不放任何写操作按钮，只有刷新', async () => {
    const wrapper = mountView()
    await flushPromises()

    const labels = wrapper.findAll('button').map((button) => button.text())
    expect(labels).toEqual(['刷新'])
  })

  it('点击区块跳转时带上让数字对得上的筛选（ADR 0078）', async () => {
    const wrapper = mountView()
    await flushPromises()

    const click = async (text: string) => {
      const link = wrapper.findAll('.el-link').find((item) => item.text() === text)
      await link!.trigger('click')
      return pushMock.mock.calls.at(-1)![0]
    }

    expect(await click('支付单')).toEqual({
      name: 'payments',
      query: { from: '2026-12-21', to: '2026-12-21' }
    })
    expect(await click('退款单')).toEqual({
      name: 'refunds',
      query: { from: '2026-12-21', to: '2026-12-21' }
    })
    expect(await click('差异工单')).toEqual({
      name: 'reconciliation-tickets',
      query: { status: 'OPEN' }
    })
    expect(await click('扣款尝试')).toEqual({
      name: 'charge-attempts',
      query: { status: 'FAILED' }
    })
  })

  it('Webhook 积压先跳还有救的待投递，只有死信时才跳死信', async () => {
    getOverviewMock.mockResolvedValue(overview({ webhook: { pending: 3, dead: 2 } }))
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('.el-link')
      .find((item) => item.text() === '投递记录')!
      .trigger('click')
    expect(pushMock).toHaveBeenLastCalledWith({ name: 'webhooks', query: { status: 'PENDING' } })
  })

  it('只有死信时跳死信，两种都为 0 时不带状态', async () => {
    getOverviewMock.mockResolvedValue(overview({ webhook: { pending: 0, dead: 2 } }))
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('.el-link')
      .find((item) => item.text() === '投递记录')!
      .trigger('click')
    expect(pushMock).toHaveBeenLastCalledWith({ name: 'webhooks', query: { status: 'DEAD' } })

    pushMock.mockClear()
    getOverviewMock.mockResolvedValue(overview({ webhook: { pending: 0, dead: 0 } }))
    const clean = mountView()
    await flushPromises()
    await clean
      .findAll('.el-link')
      .find((item) => item.text() === '投递记录')!
      .trigger('click')
    expect(pushMock).toHaveBeenLastCalledWith({ name: 'webhooks', query: {} })
  })

  it('商户用户看不到账本巡检入口（该页仅管理员）', async () => {
    const wrapper = mountView(false)
    await flushPromises()

    expect(wrapper.text()).toContain('账本巡检')
    const link = wrapper.findAll('.el-link').find((item) => item.text() === '账本巡检')
    expect(link).toBeUndefined()
  })

  it('已人工结案的部分从待处理里扣掉，并单列结案数（ADR 0119）', async () => {
    getOverviewMock.mockResolvedValue(
      overview({
        parked: {
          payments: 3,
          charges: 2,
          refunds: 1,
          reviewedPayments: 1,
          reviewedCharges: 2,
          reviewedRefunds: 0
        }
      })
    )
    const wrapper = mountView()
    await flushPromises()

    // 客观量 6 张，已结案 3 张，还要人管的是 3 张
    expect(wrapper.text()).toContain('3 张')
    expect(wrapper.text()).toContain('其中已人工结案')
    expect(wrapper.text()).toContain('3')
  })
})
