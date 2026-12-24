import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  getLedgerIntegrityMock,
  getLedgerEntriesMock,
  getLedgerTrialBalanceMock,
  getMerchantBalancesMock,
  reverseLedgerEntryMock,
  promptMock,
  pushMock
} = vi.hoisted(() => ({
  getLedgerIntegrityMock: vi.fn(),
  getLedgerEntriesMock: vi.fn(),
  getLedgerTrialBalanceMock: vi.fn(),
  getMerchantBalancesMock: vi.fn(),
  reverseLedgerEntryMock: vi.fn(),
  promptMock: vi.fn(),
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  getLedgerIntegrity: getLedgerIntegrityMock,
  getLedgerEntries: getLedgerEntriesMock,
  getLedgerTrialBalance: getLedgerTrialBalanceMock,
  getMerchantBalances: getMerchantBalancesMock,
  reverseLedgerEntry: reverseLedgerEntryMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

vi.mock('element-plus', async () => {
  const actual = await vi.importActual<typeof import('element-plus')>('element-plus')
  return {
    ...actual,
    ElMessage: { ...actual.ElMessage, error: vi.fn(), success: vi.fn() },
    ElMessageBox: { ...actual.ElMessageBox, prompt: promptMock }
  }
})

import LedgerIntegrityView from './LedgerIntegrityView.vue'

/** 账本巡检页面（ADR 0064、0089、0098、0125、0130）：只报差异，七类差异固定占位，只有重复入账可一键红冲。 */
function view(body: Partial<Record<string, unknown>> = {}) {
  return {
    checkedPayments: 12,
    checkedRefunds: 3,
    checkedSettlements: 2,
    checkedEntries: 15,
    totalFindings: 0,
    byIssue: [
      { issue: 'MISSING_ENTRY', count: 0 },
      { issue: 'UNBALANCED_ENTRY', count: 0 },
      { issue: 'AMOUNT_MISMATCH', count: 0 },
      { issue: 'ORPHAN_ENTRY', count: 0 },
      { issue: 'SETTLED_WITH_DIFFS', count: 0 },
      { issue: 'REVERSED_ENTRY', count: 0 },
      { issue: 'DUPLICATE_ENTRY', count: 0 }
    ],
    findings: [],
    ...body
  }
}

/** 全账试算平衡（ADR 0090）：默认一笔平衡的账，科目净额互为相反数。 */
function trial(body: Partial<Record<string, unknown>> = {}) {
  return {
    checkedEntries: 4,
    checkedLines: 8,
    totals: [{ currency: 'CNY', debitMinor: 28000, creditMinor: 28000, differenceMinor: 0 }],
    imbalancedEntries: 0,
    imbalances: [],
    accounts: [
      {
        accountCode: '1101',
        accountName: '渠道应收',
        currency: 'CNY',
        debitMinor: 20000,
        creditMinor: 8000,
        netMinor: 12000
      },
      {
        accountCode: '2201',
        accountName: '商户待结算',
        currency: 'CNY',
        debitMinor: 8000,
        creditMinor: 20000,
        netMinor: -12000
      }
    ],
    ...body
  }
}

/** 商户待结算净额（ADR 0091）：默认一个商户，净额与上面的收款减退款对得上。 */
function merchants(body: Partial<Record<string, unknown>> = {}) {
  return {
    checkedMerchants: 1,
    rows: [
      {
        merchantId: 'MRC-A',
        merchantName: '甲商户',
        currency: 'CNY',
        paidMinor: 20000,
        refundedMinor: 8000,
        payableMinor: 12000,
        entryCount: 3
      }
    ],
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
    getLedgerTrialBalanceMock.mockResolvedValue(trial())
    getMerchantBalancesMock.mockResolvedValue(merchants())
  })

  it('首屏按默认 limit 同时拉取巡检与试算平衡', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    mountView()
    await flushPromises()

    expect(getLedgerIntegrityMock).toHaveBeenCalledWith(200)
    expect(getLedgerTrialBalanceMock).toHaveBeenCalledWith(200)
    expect(getMerchantBalancesMock).toHaveBeenCalledWith(200)
  })

  it('展示扫描覆盖面与差异总数，七类差异固定占位', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('已巡检支付单')
    expect(text).toContain('12')
    expect(text).toContain('已巡检退款单')
    expect(text).toContain('3')
    expect(text).toContain('已巡检结算批次')
    expect(text).toContain('净额大于 0 的已出账批次')
    expect(text).toContain('已巡检凭证')
    expect(text).toContain('15')
    expect(text).toContain('差异总数')
    expect(text).toContain('账本与单据一致')
    // 七类差异即使为 0 也要占位，并给出各自的含义
    for (const label of [
      '凭证缺失',
      '借贷不平',
      '金额不符',
      '孤儿凭证',
      '结算差异',
      '已红冲',
      '重复入账'
    ]) {
      expect(text).toContain(label)
    }
    expect(text).toContain('钱收了没记账')
    expect(text).toContain('凭证本身坏了')
    expect(text).toContain('记了但记错数')
    expect(text).toContain('钱记了没单据')
    expect(text).toContain('同一笔钱记了两次')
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
    expect(getLedgerTrialBalanceMock).toHaveBeenLastCalledWith(500)
    expect(getMerchantBalancesMock).toHaveBeenLastCalledWith(500)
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

  it('结算批次差异标为结算，点击跳到结算列表页', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        byIssue: [
          { issue: 'MISSING_ENTRY', count: 1 },
          { issue: 'UNBALANCED_ENTRY', count: 0 },
          { issue: 'AMOUNT_MISMATCH', count: 0 },
          { issue: 'ORPHAN_ENTRY', count: 0 }
        ],
        findings: [
          {
            orderType: 'SETTLEMENT',
            orderId: 'STL-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 6000,
            actualAmountMinor: 0,
            currency: 'CNY',
            issue: 'MISSING_ENTRY',
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('结算')
    expect(text).toContain('已巡检结算批次')
    expect(text).toContain('2')

    // 结算批次没有独立详情路由，只有 /settlements 页的抽屉
    const link = wrapper.findAll('a.el-link').find((item) => item.text().includes('STL-1'))
    expect(link).toBeTruthy()
    await link!.trigger('click')
    expect(pushMock).toHaveBeenCalledWith({ name: 'settlements' })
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

  it('补账与红冲孤儿按各自类型贴标签，且同样不跳转', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 2,
        byIssue: [
          { issue: 'MISSING_ENTRY', count: 0 },
          { issue: 'UNBALANCED_ENTRY', count: 0 },
          { issue: 'AMOUNT_MISMATCH', count: 0 },
          { issue: 'ORPHAN_ENTRY', count: 2 }
        ],
        findings: [
          {
            orderType: 'MANUAL',
            orderId: 'PO-GHOST-1',
            merchantId: null,
            expectedAmountMinor: 0,
            actualAmountMinor: 12000,
            currency: 'CNY',
            issue: 'ORPHAN_ENTRY',
            occurredAt: '2026-12-20T10:00:00Z'
          },
          {
            orderType: 'REVERSAL',
            orderId: 'JE-MANUAL-PO-GHOST-1',
            merchantId: null,
            expectedAmountMinor: 0,
            actualAmountMinor: 12000,
            currency: 'CNY',
            issue: 'ORPHAN_ENTRY',
            occurredAt: '2026-12-20T11:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    // 类型标签要能区分钱是谁记的：补账是人工塞的，红冲是冲销凭证
    expect(text).toContain('补账')
    expect(text).toContain('红冲')
    expect(text).toContain('PO-GHOST-1')
    expect(text).toContain('JE-MANUAL-PO-GHOST-1')
    expect(wrapper.findAll('a.el-link')).toHaveLength(0)
    expect(pushMock).not.toHaveBeenCalled()
  })

  it('商户净额表展示收款、退款、净额与凭证数', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('商户待结算净额')
    expect(text).toContain('有账的商户')
    expect(text).toContain('甲商户')
    expect(text).toContain('200.00 CNY')
    expect(text).toContain('80.00 CNY')
    expect(text).toContain('120.00 CNY')
    // 孤儿凭证让各行之和可能小于全表净额，这句话必须在页面上
    expect(text).toContain('孤儿凭证归不了商户')
  })

  it('差异行带出该商户的待结算净额，查不到时给未知而不编造 0', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 2,
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-KNOWN',
            merchantId: 'MRC-A',
            expectedAmountMinor: 100,
            actualAmountMinor: 0,
            currency: 'CNY',
            issue: 'MISSING_ENTRY',
            occurredAt: '2026-12-20T10:00:00Z'
          },
          {
            orderType: 'PAYMENT',
            orderId: 'PO-UNKNOWN',
            merchantId: 'MRC-Z',
            expectedAmountMinor: 100,
            actualAmountMinor: 0,
            currency: 'CNY',
            issue: 'MISSING_ENTRY',
            occurredAt: '2026-12-20T09:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('待结算 120.00 CNY')
    expect(text).toContain('待结算未知')
  })

  it('试算平衡展示全表条数、逐币种借贷与科目净额', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('全账试算平衡')
    expect(text).toContain('全表凭证')
    expect(text).toContain('全表分录')
    expect(text).toContain('借贷相等')
    expect(text).toContain('渠道应收')
    expect(text).toContain('商户待结算')
    // 余额是净额而不是差异：资产类正、负债类负
    expect(text).toContain('120.00 CNY')
    expect(text).toContain('-120.00 CNY')
    expect(text).toContain('每张凭证内部借贷相等')
  })

  it('全表不平衡时标红差额并列出不平凭证', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    getLedgerTrialBalanceMock.mockResolvedValue(
      trial({
        totals: [
          { currency: 'CNY', debitMinor: 28000, creditMinor: 18000, differenceMinor: 10000 }
        ],
        imbalancedEntries: 1,
        imbalances: [
          {
            entryNo: 'JE-PAY-PO-BAD-1',
            currency: 'CNY',
            debitMinor: 10000,
            creditMinor: 0,
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('差额 100.00 CNY')
    expect(text).toContain('全表任一处借贷不等')
    expect(text).toContain('JE-PAY-PO-BAD-1')
    expect(text).toContain('100.00 CNY')
  })

  it('未知科目回落显示编码而不报错', async () => {
    getLedgerIntegrityMock.mockResolvedValue(view())
    getLedgerTrialBalanceMock.mockResolvedValue(
      trial({
        accounts: [
          {
            accountCode: '9999',
            accountName: null,
            currency: 'CNY',
            debitMinor: 500,
            creditMinor: 0,
            netMinor: 500
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('9999')
    expect(wrapper.text()).toContain('未知科目')
  })

  it('补过账又被红冲的单单独一类：应记仍是单据金额，实记给净额 0（ADR 0125）', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        byIssue: [
          { issue: 'MISSING_ENTRY', count: 0 },
          { issue: 'UNBALANCED_ENTRY', count: 0 },
          { issue: 'AMOUNT_MISMATCH', count: 0 },
          { issue: 'ORPHAN_ENTRY', count: 0 },
          { issue: 'SETTLED_WITH_DIFFS', count: 0 },
          { issue: 'REVERSED_ENTRY', count: 1 }
        ],
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-REVERSED-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 19900,
            actualAmountMinor: 0,
            currency: 'CNY',
            issue: 'REVERSED_ENTRY',
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('已红冲')
    expect(text).toContain('补过账又被冲回，账上归零')
    expect(text).toContain('PO-REVERSED-1')
  })

  it('已出账但数没核干净的批次单独一类，并写明差几条、差在哪（ADR 0098）', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        byIssue: [
          { issue: 'MISSING_ENTRY', count: 0 },
          { issue: 'UNBALANCED_ENTRY', count: 0 },
          { issue: 'AMOUNT_MISMATCH', count: 0 },
          { issue: 'ORPHAN_ENTRY', count: 0 },
          { issue: 'SETTLED_WITH_DIFFS', count: 1 }
        ],
        findings: [
          {
            orderType: 'SETTLEMENT',
            orderId: 'STL-DIFFS-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 31800,
            actualAmountMinor: 31800,
            currency: 'CNY',
            issue: 'SETTLED_WITH_DIFFS',
            detail: '2 条未闭合差异（AMOUNT_MISMATCH,LOCAL_ONLY）',
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('结算差异')
    expect(text).toContain('2 条未闭合差异（AMOUNT_MISMATCH,LOCAL_ONLY）')
    // 金额本身是对的（应记＝实记），问题在「数没核干净」，所以不能把这一行的金额标红误导成记错账
    expect(wrapper.find('.el-table__row').findAll('.text-danger')).toHaveLength(0)
  })
  it('重复入账给出红冲入口：只冲多余的那张补账凭证，成功后刷新', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-DUP-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 19900,
            actualAmountMinor: 39800,
            currency: 'CNY',
            issue: 'DUPLICATE_ENTRY',
            redundantEntryNo: 'JE-MANUAL-PO-DUP-1',
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    promptMock.mockResolvedValue({ value: '回调已自动记账，这张补账重复' })
    reverseLedgerEntryMock.mockResolvedValue({ entryNo: 'JE-REVERSAL-JE-MANUAL-PO-DUP-1' })

    const wrapper = mountView()
    await flushPromises()

    const action = wrapper.findAll('button').find((button) => button.text().includes('红冲'))
    expect(action, '重复入账必须给出红冲入口，否则运营只知道「记了两次」却不知道点哪').toBeTruthy()
    expect(action?.text()).toContain('JE-MANUAL-PO-DUP-1')

    await action?.trigger('click')
    await flushPromises()

    expect(reverseLedgerEntryMock).toHaveBeenCalledWith(
      'JE-MANUAL-PO-DUP-1',
      '回调已自动记账，这张补账重复'
    )
    expect(getLedgerIntegrityMock).toHaveBeenCalledTimes(2)
  })

  it('展开差异行按凭证号批量取回凭证明细并渲染分录（ADR 0131）', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-DUP-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 19900,
            actualAmountMinor: 39800,
            currency: 'CNY',
            issue: 'DUPLICATE_ENTRY',
            redundantEntryNo: 'JE-MANUAL-PO-DUP-1',
            entryNos: ['JE-MANUAL-PO-DUP-1', 'JE-PAY-PO-DUP-1'],
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    getLedgerEntriesMock.mockResolvedValue({
      entries: [
        {
          entryNo: 'JE-MANUAL-PO-DUP-1',
          subjectNo: 'PO-DUP-1',
          debitMinor: 19900,
          creditMinor: 19900,
          currency: 'CNY',
          occurredAt: '2026-12-20T10:00:00Z',
          reversed: false,
          reversible: true,
          lines: [
            {
              accountCode: '1101',
              accountName: '渠道应收',
              direction: 'DEBIT',
              amountMinor: 19900,
              currency: 'CNY'
            },
            {
              accountCode: '2201',
              accountName: '商户待结算',
              direction: 'CREDIT',
              amountMinor: 19900,
              currency: 'CNY'
            }
          ]
        },
        {
          entryNo: 'JE-PAY-PO-DUP-1',
          subjectNo: 'PO-DUP-1',
          debitMinor: 19900,
          creditMinor: 19900,
          currency: 'CNY',
          occurredAt: '2026-12-20T10:00:00Z',
          reversed: false,
          reversible: false,
          lines: []
        }
      ]
    })

    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('.el-table__expand-icon').trigger('click')
    await flushPromises()

    expect(getLedgerEntriesMock).toHaveBeenCalledWith(['JE-MANUAL-PO-DUP-1', 'JE-PAY-PO-DUP-1'])
    const text = wrapper.text()
    expect(text).toContain('渠道应收')
    expect(text).toContain('商户待结算')
    expect(text).toContain('199.00 CNY')
    // 人工凭证可红冲，自动凭证不给按钮
    const drillActions = wrapper.findAll('button').filter((button) => button.text() === '红冲')
    expect(drillActions).toHaveLength(1)
  })

  it('凭证缺失的行展开只给说明，不发请求', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-MISS-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 19900,
            actualAmountMinor: 0,
            currency: 'CNY',
            issue: 'MISSING_ENTRY',
            entryNos: [],
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )

    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('.el-table__expand-icon').trigger('click')
    await flushPromises()

    expect(getLedgerEntriesMock).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('凭证本身缺失')
  })

  it('同一行反复展开只请求一次：凭证不可变追加，缓存按凭证号复用', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-DUP-2',
            merchantId: 'MRC-A',
            expectedAmountMinor: 19900,
            actualAmountMinor: 39800,
            currency: 'CNY',
            issue: 'DUPLICATE_ENTRY',
            redundantEntryNo: 'JE-MANUAL-PO-DUP-2',
            entryNos: ['JE-MANUAL-PO-DUP-2', 'JE-PAY-PO-DUP-2'],
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    getLedgerEntriesMock.mockResolvedValue({ entries: [] })

    const wrapper = mountView()
    await flushPromises()

    const icon = wrapper.find('.el-table__expand-icon')
    await icon.trigger('click')
    await flushPromises()
    await icon.trigger('click')
    await flushPromises()
    await icon.trigger('click')
    await flushPromises()

    expect(getLedgerEntriesMock).toHaveBeenCalledTimes(1)
  })

  it('展开区红冲人工凭证：原因必填，成功后清缓存并刷新', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-DUP-3',
            merchantId: 'MRC-A',
            expectedAmountMinor: 19900,
            actualAmountMinor: 39800,
            currency: 'CNY',
            issue: 'DUPLICATE_ENTRY',
            redundantEntryNo: 'JE-MANUAL-PO-DUP-3',
            entryNos: ['JE-MANUAL-PO-DUP-3'],
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    getLedgerEntriesMock.mockResolvedValue({
      entries: [
        {
          entryNo: 'JE-MANUAL-PO-DUP-3',
          subjectNo: 'PO-DUP-3',
          debitMinor: 19900,
          creditMinor: 19900,
          currency: 'CNY',
          occurredAt: '2026-12-20T10:00:00Z',
          reversed: false,
          reversible: true,
          lines: []
        }
      ]
    })
    promptMock.mockResolvedValue({ value: '与回调自动记账重复' })
    reverseLedgerEntryMock.mockResolvedValue({ entryNo: 'JE-REVERSAL-JE-MANUAL-PO-DUP-3' })

    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('.el-table__expand-icon').trigger('click')
    await flushPromises()

    const action = wrapper.findAll('button').find((button) => button.text() === '红冲')
    expect(action).toBeTruthy()
    await action!.trigger('click')
    await flushPromises()

    expect(promptMock).toHaveBeenCalled()
    expect(reverseLedgerEntryMock).toHaveBeenCalledWith('JE-MANUAL-PO-DUP-3', '与回调自动记账重复')
    expect(getLedgerIntegrityMock).toHaveBeenCalledTimes(2)
  })

  it('金额不符不给红冲入口：处置动作不是冲销，得先看是哪张凭证记错', async () => {
    getLedgerIntegrityMock.mockResolvedValue(
      view({
        totalFindings: 1,
        findings: [
          {
            orderType: 'PAYMENT',
            orderId: 'PO-SHORT-1',
            merchantId: 'MRC-A',
            expectedAmountMinor: 19900,
            actualAmountMinor: 29900,
            currency: 'CNY',
            issue: 'AMOUNT_MISMATCH',
            occurredAt: '2026-12-20T10:00:00Z'
          }
        ]
      })
    )
    const wrapper = mountView()
    await flushPromises()

    expect(
      wrapper.findAll('button').filter((button) => button.text().includes('红冲'))
    ).toHaveLength(0)
  })
})
