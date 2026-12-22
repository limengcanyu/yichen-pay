import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { getLedgerIntegrityMock, pushMock } = vi.hoisted(() => ({
  getLedgerIntegrityMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  getLedgerIntegrity: getLedgerIntegrityMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

vi.mock('element-plus', async () => {
  const actual = await vi.importActual<typeof import('element-plus')>('element-plus')
  return { ...actual, ElMessage: { ...actual.ElMessage, error: vi.fn() } }
})

import LedgerIntegrityView from './LedgerIntegrityView.vue'

/** 账本巡检页面（ADR 0064、ADR 0089）：只读、只报差异，四类差异固定占位。 */
function view(body: Partial<Record<string, unknown>> = {}) {
  return {
    checkedPayments: 12,
    checkedRefunds: 3,
    checkedEntries: 15,
    totalFindings: 0,
    byIssue: [
      { issue: 'MISSING_ENTRY', count: 0 },
      { issue: 'UNBALANCED_ENTRY', count: 0 },
      { issue: 'AMOUNT_MISMATCH', count: 0 },
      { issue: 'ORPHAN_ENTRY', count: 0 }
    ],
    findings: [],
    ...body
  }
}

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(LedgerIntegrityView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('LedgerIntegrityView', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('首屏按默认 limit 拉取巡检结果', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    mountView()
    await flushPromises()

    expect(getLedgerIntegrityMock).toHaveBeenCalledWith(200)
  })

  it('展示扫描覆盖面与差异总数，四类差异固定占位', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('已巡检支付单')
    expect(text).toContain('12')
    expect(text).toContain('已巡检退款单')
    expect(text).toContain('3')
    expect(text).toContain('已巡检凭证')
    expect(text).toContain('15')
    expect(text).toContain('差异总数')
    expect(text).toContain('账本与单据一致')
    // 四类差异即使为 0 也要占位，并给出各自的含义
    for (const label of ['凭证缺失', '借贷不平', '金额不符', '孤儿凭证']) {
      expect(text).toContain(label)
    }
    expect(text).toContain('钱收了没记账')
    expect(text).toContain('凭证本身坏了')
    expect(text).toContain('记了但记错数')
    expect(text).toContain('钱记了没单据')
  })

  it('有差异时列出单据、应记与实记金额、差异类型', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 2,
        byIssue: [
          { issue: 'MISSING_ENTRY', count: 1 },
          { issue: 'UNBALANCED_ENTRY', count: 0 },
          { issue: 'AMOUNT_MISMATCH', count: 1 }
        ],
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-MISSING-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 19900,
            actualAmountMinor: 0,
            currency: 'CNY',
            issue: 'MISSING_ENTRY',
            occurredAt: '2026-12-20T10:00:00Z'
          },
          {
            orderType: 'REFUND',
            orderId: 'RF-SHORT-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 5000,
            actualAmountMinor: 4000,
            currency: 'CNY',
            issue: 'AMOUNT_MISMATCH',
            occurredAt: '2026-12-19T10:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('需要人工核对')
    expect(text).toContain('PO-MISSING-1')
    expect(text).toContain('199.00 CNY')
    expect(text).toContain('0.00 CNY')
    expect(text).toContain('RF-SHORT-1')
    expect(text).toContain('50.00 CNY')
    expect(text).toContain('40.00 CNY')
    expect(text).toContain('支付')
    expect(text).toContain('退款')
    expect(text).toContain('共 2 条差异')
  })

  it('无差异时给出账本一致的空态', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('最近这批单据与凭证都对得上')
    expect(wrapper.text()).toContain('共 0 条差异')
  })

  it('切换扫描窗口后按新 limit 重新拉取', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    const wrapper = mountView()
    await flushPromises()

    const select = wrapper.findComponent({ name: 'ElSelect' })
    select.vm.$emit('update:modelValue', 500)
    select.vm.$emit('change', 500)
    await flushPromises()

    expect(getLedgerIntegrityMock).toHaveBeenLastCalledWith(500)
  })

  it('支付单跳支付详情，退款单跳退款详情', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 2,
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 100,
            actualAmountMinor: 0,
            currency: 'CNY',
            issue: 'MISSING_ENTRY',
            occurredAt: '2026-12-20T10:00:00Z'
          },
          {
            orderType: 'REFUND',
            orderId: 'RF-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 100,
            actualAmountMinor: 100,
            currency: 'CNY',
            issue: 'UNBALANCED_ENTRY',
            occurredAt: '2026-12-20T09:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const links = wrapper.findAll('a.el-link')
    expect(links.length).toBeGreaterThanOrEqual(2)
    await links[0].trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'payment-detail', params: { id: 'PO-1' } })

    await links[1].trigger('click')
    expect(pushMock).toHaveBeenLastCalledWith({ name: 'refund-detail', params: { id: 'RF-1' } })
  })

  it('孤儿凭证给文本单号且不跳转，避免点进 404', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        byIssue: [
          { issue: 'MISSING_ENTRY', count: 0 },
          { issue: 'UNBALANCED_ENTRY', count: 0 },
          { issue: 'AMOUNT_MISMATCH', count: 0 },
          { issue: 'ORPHAN_ENTRY', count: 1 }
        ],
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-ORPHAN-1',
            merchantId: null,
            expectedAmountMinor: 0,
            actualAmountMinor: 19900,
            currency: 'CNY',
            issue: 'ORPHAN_ENTRY',
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('孤儿凭证')
    expect(text).toContain('PO-ORPHAN-1')
    expect(text).toContain('199.00 CNY')
    // 该行没有链接：业务单已不存在，点进去只会 404
    const rowLinks = wrapper.findAll('a.el-link')
    const orphanLinks = rowLinks.filter((link) => link.text().includes('PO-ORPHAN'))
    expect(orphanLinks).toHaveLength(0)
    expect(pushMock).not.toHaveBeenCalled()
  })
})
