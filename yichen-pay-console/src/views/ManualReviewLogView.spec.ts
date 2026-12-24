import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listMock, summaryMock, revokeMock, postEntryMock, reverseEntryMock, pushMock } = vi.hoisted(
  () => ({
    listMock: vi.fn(),
    summaryMock: vi.fn(),
    revokeMock: vi.fn(),
    postEntryMock: vi.fn(),
    reverseEntryMock: vi.fn(),
    pushMock: vi.fn()
  })
)

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock, replace: vi.fn() }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  listManualReviewLog: listMock,
  getManualReviewLogSummary: summaryMock,
  revokeManualReview: revokeMock,
  postManualLedgerEntry: postEntryMock,
  reverseLedgerEntry: reverseEntryMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import { useAuthStore } from '@/stores/auth'
import ManualReviewLogView from './ManualReviewLogView.vue'

const stuckRow = {
  id: '7',
  targetType: 'PAYMENT',
  targetId: 'PO-STUCK-1',
  conclusion: 'CHANNEL_CONFIRMED',
  note: '渠道已收，等对账',
  actor: 'admin',
  createdAt: '2026-12-20T10:00:00Z',
  revoked: false,
  revokedAt: null,
  revokedBy: null,
  revokeReason: null,
  orderStatus: 'PAYING',
  stillStuck: true,
  stopsRetry: false,
  hasLedgerEntry: false,
  amountMinor: 19900,
  currency: 'CNY',
  merchantId: 'MRC-A'
}

const settledRow = {
  ...stuckRow,
  id: '8',
  targetType: 'REFUND',
  targetId: 'RF-1',
  conclusion: 'MANUAL_SETTLED',
  note: '线下已退',
  orderStatus: 'SUCCEEDED',
  stillStuck: false,
  stopsRetry: true,
  hasLedgerEntry: false,
  amountMinor: 4500
}

function page(items: unknown[] = [stuckRow]) {
  return { items, total: items.length, page: 0, size: 20 }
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
  return mount(ManualReviewLogView, { global: { plugins: [pinia, ElementPlus] } })
}

describe('ManualReviewLogView', () => {
  beforeEach(() => {
    listMock.mockReset().mockResolvedValue(page())
    summaryMock.mockReset().mockResolvedValue({
      active: 2,
      revoked: 1,
      activeStuck: 1,
      activeSettled: 1,
      settledUnbooked: 1
    })
    revokeMock.mockReset()
    postEntryMock.mockReset()
    pushMock.mockReset()
    vi.restoreAllMocks()
  })

  it('首屏拉台账与汇总，区分仍悬置与已收敛', async () => {
    listMock.mockResolvedValue(page([stuckRow, settledRow]))
    const wrapper = mountView()
    await flushPromises()

    expect(listMock).toHaveBeenCalledWith({ page: 0, size: 20 })
    const text = wrapper.text()
    expect(text).toContain('生效结案')
    expect(text).toContain('结案后仍悬置')
    expect(text).toContain('仍悬置')
    expect(text).toContain('已收敛')
    expect(text).toContain('渠道已处理')
    expect(text).toContain('线下已结')
    expect(text).toContain('渠道已收，等对账')
    expect(text).toContain('参与自动重放')
    expect(text).toContain('已停自动重放')
  })

  it('只有终局结案的行标「已停自动重放」，观察性结论标「参与自动重放」', async () => {
    listMock.mockResolvedValue(page([stuckRow, settledRow]))
    const wrapper = mountView()
    await flushPromises()

    const badges = wrapper.findAll('.el-tag').map((tag) => tag.text())
    expect(badges.filter((text) => text === '已停自动重放')).toHaveLength(1)
    expect(badges.filter((text) => text === '参与自动重放')).toHaveLength(1)
  })

  it('按结案状态筛选后带 status 重新查询，并回到第一页', async () => {
    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as { filters: { status: string }; search: () => void }
    vm.filters.status = 'REVOKED'
    vm.search()
    await flushPromises()

    expect(listMock).toHaveBeenLastCalledWith({ page: 0, size: 20, status: 'REVOKED' })
  })

  it('撤销生效行要填原因，提交后调用接口并刷新', async () => {
    vi.spyOn(ElMessageBox, 'prompt').mockResolvedValue({ value: ' 核错了 ' } as never)
    // 首次加载是 [stuckRow]，撤销后刷新返回已撤销的行
    listMock
      .mockResolvedValueOnce(page())
      .mockResolvedValueOnce(page([{ ...stuckRow, revoked: true, revokeReason: '核错了' }]))
    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      revokeRow: (row: typeof stuckRow) => Promise<void>
    }
    await vm.revokeRow(stuckRow)
    await flushPromises()

    expect(revokeMock).toHaveBeenCalledWith('7', '核错了')
    expect(listMock).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('核错了')
  })

  it('汇总第五格给出手工结案里账上无凭证的单数', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('已了结但账上无凭证')
    const gap = wrapper.find('.summary-action')
    expect(gap.find('.summary-value').text()).toBe('1')
  })

  it('点缺口格切到只看未入账，再点一次退出', async () => {
    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('.summary-action').trigger('click')
    await flushPromises()
    expect(listMock).toHaveBeenLastCalledWith({ page: 0, size: 20, unbooked: true })
    expect(wrapper.find('.summary-action').classes()).toContain('selected')

    await wrapper.find('.summary-action').trigger('click')
    await flushPromises()
    expect(listMock).toHaveBeenLastCalledWith({ page: 0, size: 20 })
  })

  it('只有「线下已结」且查不到凭证的行才标未入账', async () => {
    listMock.mockResolvedValue(
      page([
        { ...settledRow, hasLedgerEntry: false },
        { ...settledRow, id: '9', targetId: 'RF-2', hasLedgerEntry: true }
      ])
    )
    const wrapper = mountView()
    await flushPromises()

    const badges = wrapper.findAll('.el-tag').map((tag) => tag.text())
    expect(badges.filter((text) => text === '未入账')).toHaveLength(1)
  })

  it('只有「已结 + 未撤销 + 无凭证」且是管理员才给「补账」按钮', async () => {
    listMock.mockResolvedValue(
      page([
        { ...settledRow, hasLedgerEntry: false },
        { ...settledRow, id: '9', targetId: 'RF-2', hasLedgerEntry: true },
        { ...settledRow, id: '10', targetId: 'RF-3', hasLedgerEntry: false, revoked: true },
        { ...stuckRow, id: '11', hasLedgerEntry: false }
      ])
    )
    const wrapper = mountView(true)
    await flushPromises()
    expect(wrapper.findAll('button').filter((btn) => btn.text() === '补账')).toHaveLength(1)

    const merchant = mountView(false)
    await flushPromises()
    expect(merchant.findAll('button').filter((btn) => btn.text() === '补账')).toHaveLength(0)
  })

  it('补账前确认框讲清凭证号与科目，提交后调用接口并刷新', async () => {
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    postEntryMock.mockResolvedValue({ entryNo: 'JE-MANUAL-RF-1' })
    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as { postEntry: (row: typeof settledRow) => Promise<void> }
    await vm.postEntry(settledRow)
    await flushPromises()

    expect(ElMessageBox.confirm).toHaveBeenCalledWith(
      expect.stringContaining('JE-MANUAL-RF-1'),
      '补记账凭证',
      expect.anything()
    )
    expect(postEntryMock).toHaveBeenCalledWith('8')
    expect(listMock).toHaveBeenCalledTimes(2)
  })

  it('只有「人工补账 + 未红冲」且是管理员才给「红冲」按钮', async () => {
    const posted = {
      ...settledRow,
      hasLedgerEntry: true,
      ledgerEntryNo: 'JE-MANUAL-RF-1',
      entryReversed: false
    }
    listMock.mockResolvedValue(
      page([
        posted,
        // 已冲过：账上仍算有落点，但不再给按钮（重复红冲接口会 409）
        { ...posted, id: '9', ledgerEntryNo: 'JE-MANUAL-RF-2', entryReversed: true },
        // 自动记账凭证：渠道事实不归人改
        { ...posted, id: '10', ledgerEntryNo: 'JE-PAY-PO-1' },
        // 没有凭证：无对象可冲
        { ...posted, id: '11', hasLedgerEntry: false, ledgerEntryNo: null }
      ])
    )
    const wrapper = mountView(true)
    await flushPromises()
    expect(wrapper.findAll('button').filter((btn) => btn.text() === '红冲')).toHaveLength(1)

    const merchant = mountView(false)
    await flushPromises()
    expect(merchant.findAll('button').filter((btn) => btn.text() === '红冲')).toHaveLength(0)
  })

  it('红冲要填原因，提交后带原因与凭证号调用并刷新', async () => {
    vi.spyOn(ElMessageBox, 'prompt').mockResolvedValue({ value: '金额记错了单' } as never)
    reverseEntryMock.mockResolvedValue({ entryNo: 'JE-REVERSAL-JE-MANUAL-RF-1' })
    const wrapper = mountView()
    await flushPromises()

    const posted = {
      ...settledRow,
      hasLedgerEntry: true,
      ledgerEntryNo: 'JE-MANUAL-RF-1',
      entryReversed: false
    }
    const vm = wrapper.vm as unknown as { reverseEntry: (row: typeof posted) => Promise<void> }
    await vm.reverseEntry(posted)
    await flushPromises()

    expect(ElMessageBox.prompt).toHaveBeenCalledWith(
      expect.stringContaining('JE-MANUAL-RF-1'),
      '红冲补账凭证',
      expect.anything()
    )
    expect(reverseEntryMock).toHaveBeenCalledWith('JE-MANUAL-RF-1', '金额记错了单')
    expect(listMock).toHaveBeenCalledTimes(2)
  })

  it('点击单号跳到支付单详情', async () => {
    const wrapper = mountView()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      openTarget: (type: string, id: string) => void
    }
    vm.openTarget('PAYMENT', 'PO-STUCK-1')
    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-STUCK-1' } })
  })
})
