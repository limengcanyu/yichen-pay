import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { useAuthStore } from '@/stores/auth'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const {
  listMock,
  detailMock,
  generateMock,
  confirmMock,
  settleMock,
  voidMock,
  reverseMock,
  statementListMock,
  statementGenerateMock,
  statementDownloadMock,
  monthlyMock,
  monthlyCsvMock,
  monthStatementListMock,
  monthStatementGenerateMock,
  monthStatementBatchMock,
  monthStatementCsvMock,
  monthStatementBundleMock,
  monthStatementCoverageMock,
  monthStatementDriftMock,
  monthStatementDriftScanMock
} = vi.hoisted(() => ({
  listMock: vi.fn(),
  detailMock: vi.fn(),
  generateMock: vi.fn(),
  confirmMock: vi.fn(),
  settleMock: vi.fn(),
  voidMock: vi.fn(),
  reverseMock: vi.fn(),
  statementListMock: vi.fn(),
  statementGenerateMock: vi.fn(),
  statementDownloadMock: vi.fn(),
  monthlyMock: vi.fn(),
  monthlyCsvMock: vi.fn(),
  monthStatementListMock: vi.fn(),
  monthStatementGenerateMock: vi.fn(),
  monthStatementBatchMock: vi.fn(),
  monthStatementCsvMock: vi.fn(),
  monthStatementBundleMock: vi.fn(),
  monthStatementCoverageMock: vi.fn(),
  monthStatementDriftMock: vi.fn(),
  monthStatementDriftScanMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  listSettlements: listMock,
  getSettlement: detailMock,
  generateSettlement: generateMock,
  confirmSettlement: confirmMock,
  settleSettlement: settleMock,
  voidSettlement: voidMock,
  reverseSettlement: reverseMock,
  listSettlementStatements: statementListMock,
  generateSettlementStatement: statementGenerateMock,
  downloadSettlementStatementCsv: statementDownloadMock,
  getSettlementMonthly: monthlyMock,
  downloadSettlementMonthlyCsv: monthlyCsvMock,
  listMonthStatements: monthStatementListMock,
  generateMonthStatement: monthStatementGenerateMock,
  generateMonthStatementBatch: monthStatementBatchMock,
  downloadMonthStatementBundle: monthStatementBundleMock,
  getMonthStatementCoverage: monthStatementCoverageMock,
  getMonthStatementDrift: monthStatementDriftMock,
  getMonthStatementDriftScan: monthStatementDriftScanMock,
  downloadMonthStatementCsv: monthStatementCsvMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import SettlementListView from './SettlementListView.vue'

const draft = {
  id: 'STL-1',
  merchantId: 'MRC-DEFAULT',
  merchantName: '默认商户',
  currency: 'CNY',
  periodStart: '2026-12-01',
  periodEnd: '2026-12-08',
  paidMinor: 35000,
  refundedMinor: 4000,
  netMinor: 31000,
  itemCount: 3,
  status: 'DRAFT',
  voidReason: null,
  settledAt: null,
  journalEntryNo: null,
  createdAt: '2026-12-08T02:00:00Z',
  updatedAt: '2026-12-08T02:00:00Z'
}

const negative = {
  ...draft,
  id: 'STL-2',
  paidMinor: 0,
  refundedMinor: 4000,
  netMinor: -4000,
  itemCount: 1,
  status: 'VOID',
  voidReason: '区间选错'
}

/** 默认按平台管理员挂载：生成与作废按钮只对管理员显示。 */
function mountView(platformAdmin = true) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().user = {
    id: 'USR-1',
    username: 'admin',
    role: platformAdmin ? 'PLATFORM_ADMIN' : 'MERCHANT_USER',
    merchantId: platformAdmin ? null : 'MRC-DEFAULT',
    platformAdmin
  }
  return mount(SettlementListView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

const monthlyView = {
  month: '2026-12',
  monthStart: '2026-12-01',
  monthEnd: '2027-01-01',
  merchantId: null,
  totals: [
    {
      currency: 'CNY',
      settledCount: 2,
      settledMinor: 50000,
      reversedCount: 1,
      reversedMinor: 12000,
      netMinor: 38000
    },
    {
      currency: 'USD',
      settledCount: 1,
      settledMinor: 9000,
      reversedCount: 0,
      reversedMinor: 0,
      netMinor: 9000
    }
  ],
  events: [
    {
      occurredAt: '2026-12-09T02:00:00Z',
      direction: 'SETTLE',
      batchId: 'STL-1',
      merchantId: 'MRC-DEFAULT',
      merchantName: '默认商户',
      currency: 'CNY',
      periodStart: '2026-12-01',
      periodEnd: '2026-12-08',
      netMinor: 31000,
      batchStatus: 'SETTLED'
    },
    {
      occurredAt: '2026-12-20T02:00:00Z',
      direction: 'REVERSE',
      batchId: 'STL-9',
      merchantId: 'MRC-DEFAULT',
      merchantName: '默认商户',
      currency: 'CNY',
      periodStart: '2026-12-01',
      periodEnd: '2026-12-08',
      netMinor: -12000,
      batchStatus: 'REVERSED'
    }
  ]
}

/** 月报抽屉与批次详情抽屉并存，按标题定位，不用下标猜。 */
function monthlyDrawer(wrapper: ReturnType<typeof mountView>) {
  return wrapper
    .findAllComponents({ name: 'ElDrawer' })
    .find((item) => item.props('title') === '结算月报')!
}

const monthStatement = {
  id: 'MS-1',
  merchantId: 'MRC-A',
  merchantName: '甲商户',
  currency: 'CNY',
  month: '2026-12',
  monthStart: '2026-12-01',
  monthEndExclusive: '2027-01-01',
  settledCount: 2,
  settledMinor: 50000,
  reversedCount: 1,
  reversedMinor: 12000,
  netMinor: 38000,
  eventCount: 3,
  generatedAt: '2026-12-31T10:00:00Z',
  generatedBy: 'admin',
  versionNo: 1,
  versionCount: 1
}

describe('SettlementListView', () => {
  beforeEach(() => {
    // 月报默认取当月，用例里的月报夹具固定写 2026-12：冻结 Date 避免跨月运行后断言漂移
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 11, 15, 12, 0, 0))
    listMock.mockReset().mockResolvedValue([draft, negative])
    detailMock.mockReset()
    generateMock.mockReset()
    confirmMock.mockReset()
    settleMock.mockReset()
    voidMock.mockReset()
    reverseMock.mockReset()
    statementListMock.mockReset().mockResolvedValue([])
    statementGenerateMock.mockReset()
    statementDownloadMock.mockReset()
    monthlyMock.mockReset()
    monthlyCsvMock.mockReset()
    monthStatementListMock.mockReset().mockResolvedValue([])
    monthStatementGenerateMock.mockReset()
    monthStatementBatchMock.mockReset()
    monthStatementCsvMock.mockReset()
    monthStatementBundleMock.mockReset()
    monthStatementCoverageMock.mockReset()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('首屏拉取批次并展示期间、净额、凭证数与状态', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listMock).toHaveBeenCalledWith({ status: undefined, currency: undefined, limit: 50 })
    expect(wrapper.text()).toContain('STL-1')
    expect(wrapper.text()).toContain('默认商户')
    expect(wrapper.text()).toContain('2026-12-01 ~ 2026-12-08')
    expect(wrapper.text()).toContain('310.00 CNY')
    expect(wrapper.text()).toContain('草稿')
    expect(wrapper.text()).toContain('已作废')
  })

  it('负净额标红，作废批次没有确认与作废按钮', async () => {
    const wrapper = mountView()
    await flushPromises()

    const negatives = wrapper.findAll('.negative')
    expect(negatives.map((item) => item.text())).toEqual(['-40.00 CNY'])
    // 只有草稿行有「确认」，只有未作废行有「作废」
    expect(wrapper.findAll('button').filter((item) => item.text() === '确认')).toHaveLength(1)
    expect(wrapper.findAll('button').filter((item) => item.text() === '作废')).toHaveLength(1)
  })

  it('点批次号拉明细并展示逐凭证行', async () => {
    detailMock.mockResolvedValue({
      batch: draft,
      blockers: { openDiffTickets: 0, diffTypes: [], enforced: true },
      items: [
        {
          entryNo: 'JE-PAY-1',
          kind: 'PAYMENT',
          amountMinor: 35000,
          currency: 'CNY',
          occurredAt: '2026-12-02T02:00:00Z'
        },
        {
          entryNo: 'JE-REFUND-9',
          kind: 'REFUND',
          amountMinor: 4000,
          currency: 'CNY',
          occurredAt: '2026-12-03T02:00:00Z'
        }
      ]
    })
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('.mono')
      .find((item) => item.text() === 'STL-1')!
      .trigger('click')
    await flushPromises()

    expect(detailMock).toHaveBeenCalledWith('STL-1')
    const drawer = wrapper.findComponent({ name: 'ElDrawer' })
    expect(drawer.props('modelValue')).toBe(true)
    const itemsTable = wrapper.findAllComponents({ name: 'ElTable' })[1]
    const rows = itemsTable.props('data') as Array<{ entryNo: string; kind: string }>
    expect(rows.map((item) => item.entryNo)).toEqual(['JE-PAY-1', 'JE-REFUND-9'])
    expect(wrapper.text()).toContain('未出账：本批次只把金额单据化')
  })

  it('确认批次后调用接口并刷新列表', async () => {
    const confirmBox = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    confirmMock.mockResolvedValue({ ...draft, status: 'CONFIRMED' })
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '确认')!
      .trigger('click')
    await flushPromises()

    expect(confirmBox).toHaveBeenCalled()
    expect(confirmMock).toHaveBeenCalledWith('STL-1')
    expect(listMock).toHaveBeenCalledTimes(2)
    confirmBox.mockRestore()
  })

  it('作废要填原因，提交后刷新列表', async () => {
    const prompt = vi
      .spyOn(ElMessageBox, 'prompt')
      .mockResolvedValue({ value: ' 区间选错 ' } as never)
    voidMock.mockResolvedValue({ ...draft, status: 'VOID', voidReason: '区间选错' })
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '作废')!
      .trigger('click')
    await flushPromises()

    expect(prompt).toHaveBeenCalled()
    expect(voidMock).toHaveBeenCalledWith('STL-1', '区间选错')
    expect(listMock).toHaveBeenCalledTimes(2)
    prompt.mockRestore()
  })

  it('已确认批次才能出账：确认对话框后写凭证并刷新', async () => {
    const confirmed = { ...draft, status: 'CONFIRMED' }
    listMock.mockResolvedValue([confirmed])
    const confirmBox = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    settleMock.mockResolvedValue({
      ...confirmed,
      status: 'SETTLED',
      settledAt: '2026-12-09T02:00:00Z',
      journalEntryNo: 'JE-SETTLE-STL-1'
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('button').filter((item) => item.text() === '出账')).toHaveLength(1)
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '出账')!
      .trigger('click')
    await flushPromises()

    expect(confirmBox).toHaveBeenCalled()
    expect(settleMock).toHaveBeenCalledWith('STL-1')
    expect(listMock).toHaveBeenCalledTimes(2)
    confirmBox.mockRestore()
  })

  it('草稿批次没有出账按钮：动钱必须先确认', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('button').filter((item) => item.text() === '出账')).toHaveLength(0)
  })

  it('已出账批次不能再出账或作废，抽屉展示结算凭证', async () => {
    const settled = {
      ...draft,
      status: 'SETTLED',
      settledAt: '2026-12-09T02:00:00Z',
      journalEntryNo: 'JE-SETTLE-STL-1'
    }
    listMock.mockResolvedValue([settled])
    detailMock.mockResolvedValue({
      batch: settled,
      items: [],
      blockers: { openDiffTickets: 0, diffTypes: [], enforced: true }
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('已出账')
    expect(wrapper.findAll('button').filter((item) => item.text() === '出账')).toHaveLength(0)
    expect(wrapper.findAll('button').filter((item) => item.text() === '作废')).toHaveLength(0)

    await wrapper
      .findAll('.mono')
      .find((item) => item.text() === 'STL-1')!
      .trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('JE-SETTLE-STL-1')
    expect(wrapper.text()).toContain('借 2201 商户待结算')
  })

  it('生成批次按元数据提交并刷新列表', async () => {
    generateMock.mockResolvedValue({ batch: draft, items: [] })
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '生成批次')!
      .trigger('click')
    await flushPromises()

    // 只在对话框内找输入框：筛选栏也有一个币种输入框，按序号容易取错；
    // 页面里现在有多个对话框（批量出单 + 生成批次），按标题定位而不是取第一个
    const dialog = wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((item) => item.props('title') === '生成结算批次')!
    const inputs = dialog.findAllComponents({ name: 'ElInput' })
    await inputs[0].vm.$emit('update:modelValue', 'MRC-A')
    await inputs[1].vm.$emit('update:modelValue', 'cny')

    const pickers = dialog.findAllComponents({ name: 'ElDatePicker' })
    await pickers[0].vm.$emit('update:modelValue', '2026-12-01')
    await pickers[1].vm.$emit('update:modelValue', '2026-12-08')

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '生成')!
      .trigger('click')
    await flushPromises()

    expect(generateMock).toHaveBeenCalledWith({
      merchantId: 'MRC-A',
      currency: 'CNY',
      periodStart: '2026-12-01',
      periodEnd: '2026-12-08'
    })
    expect(listMock).toHaveBeenCalledTimes(2)
  })

  it('已出账批次可以冲红：确认并填原因后调用接口并刷新列表', async () => {
    const settled = {
      ...draft,
      status: 'SETTLED',
      settledAt: '2026-12-09T02:00:00Z',
      journalEntryNo: 'JE-SETTLE-STL-1'
    }
    listMock.mockResolvedValue([settled])
    const confirmBox = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    const prompt = vi
      .spyOn(ElMessageBox, 'prompt')
      .mockResolvedValue({ value: ' 区间选错 ' } as never)
    reverseMock.mockResolvedValue({
      ...settled,
      status: 'REVERSED',
      reversedAt: '2026-12-10T02:00:00Z',
      reversalEntryNo: 'JE-UNSETTLE-STL-1',
      reversalReason: '区间选错'
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.findAll('button').filter((item) => item.text() === '冲红')).toHaveLength(1)
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '冲红')!
      .trigger('click')
    await flushPromises()

    expect(confirmBox).toHaveBeenCalled()
    expect(prompt).toHaveBeenCalled()
    expect(reverseMock).toHaveBeenCalledWith('STL-1', '区间选错')
    expect(listMock).toHaveBeenCalledTimes(2)
    confirmBox.mockRestore()
    prompt.mockRestore()
  })

  it('已冲红批次没有冲红按钮，抽屉展示反向凭证与原因', async () => {
    const reversed = {
      ...draft,
      status: 'REVERSED',
      settledAt: '2026-12-09T02:00:00Z',
      journalEntryNo: 'JE-SETTLE-STL-1',
      reversedAt: '2026-12-10T02:00:00Z',
      reversalEntryNo: 'JE-UNSETTLE-STL-1',
      reversalReason: '区间选错'
    }
    listMock.mockResolvedValue([reversed])
    detailMock.mockResolvedValue({
      batch: reversed,
      items: [],
      blockers: { openDiffTickets: 0, diffTypes: [], enforced: true }
    })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('已冲红')
    expect(wrapper.findAll('button').filter((item) => item.text() === '冲红')).toHaveLength(0)
    expect(wrapper.findAll('button').filter((item) => item.text() === '作废')).toHaveLength(0)

    await wrapper
      .findAll('.mono')
      .find((item) => item.text() === 'STL-1')!
      .trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('JE-SETTLE-STL-1')
    expect(wrapper.text()).toContain('JE-UNSETTLE-STL-1')
    expect(wrapper.text()).toContain('区间选错')
    expect(wrapper.text()).toContain('已冲红：原结算凭证保留')
  })

  it('已确认批次的抽屉能生成对账单，生成后刷新历史', async () => {
    const confirmed = { ...draft, status: 'CONFIRMED' }
    listMock.mockResolvedValue([confirmed])
    detailMock.mockResolvedValue({
      batch: confirmed,
      items: [],
      blockers: { openDiffTickets: 0, diffTypes: [], enforced: true }
    })
    statementListMock.mockResolvedValueOnce([]).mockResolvedValueOnce([
      {
        id: 'SS-1',
        batchId: 'STL-1',
        merchantId: 'MRC-DEFAULT',
        merchantName: '默认商户',
        currency: 'CNY',
        periodStart: '2026-12-01',
        periodEnd: '2026-12-08',
        paidMinor: 35000,
        refundedMinor: 4000,
        netMinor: 31000,
        itemCount: 3,
        batchStatus: 'CONFIRMED',
        journalEntryNo: null,
        reversalEntryNo: null,
        generatedAt: '2026-12-09T02:00:00Z',
        generatedBy: 'admin'
      }
    ])
    statementGenerateMock.mockResolvedValue({
      statement: { id: 'SS-1' },
      items: []
    })
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('.mono')
      .find((item) => item.text() === 'STL-1')!
      .trigger('click')
    await flushPromises()

    expect(statementListMock).toHaveBeenCalledWith('STL-1')
    expect(wrapper.text()).toContain('还没有对账单')

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '生成对账单')!
      .trigger('click')
    await flushPromises()

    expect(statementGenerateMock).toHaveBeenCalledWith('STL-1')
    expect(statementListMock).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('SS-1')
  })

  it('草稿批次不出对账单：金额还会变，发出去会打脸', async () => {
    detailMock.mockResolvedValue({
      batch: draft,
      items: [],
      blockers: { openDiffTickets: 0, diffTypes: [], enforced: true }
    })
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('.mono')
      .find((item) => item.text() === 'STL-1')!
      .trigger('click')
    await flushPromises()

    expect(wrapper.findAll('button').filter((item) => item.text() === '生成对账单')).toHaveLength(0)
    expect(statementListMock).not.toHaveBeenCalled()
  })

  it('期间内有未闭合差异时抽屉直接明说会被拒，不用等 409', async () => {
    const confirmed = { ...draft, status: 'CONFIRMED' }
    listMock.mockResolvedValue([confirmed])
    detailMock.mockResolvedValue({
      batch: confirmed,
      blockers: {
        openDiffTickets: 2,
        diffTypes: ['AMOUNT_MISMATCH', 'LOCAL_ONLY'],
        enforced: true
      },
      items: []
    })
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('.mono')
      .find((item) => item.text() === 'STL-1')!
      .trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('2 条对账差异未闭合')
    expect(wrapper.text()).toContain('AMOUNT_MISMATCH')
    expect(wrapper.text()).toContain('出账会被拒绝')
  })

  it('配置成只告警时提示降级为提醒，不吓唬运营', async () => {
    const confirmed = { ...draft, status: 'CONFIRMED' }
    listMock.mockResolvedValue([confirmed])
    detailMock.mockResolvedValue({
      batch: confirmed,
      blockers: { openDiffTickets: 1, diffTypes: ['LOCAL_ONLY'], enforced: false },
      items: []
    })
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('.mono')
      .find((item) => item.text() === 'STL-1')!
      .trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('当前配置为只告警，仍可出账')
    expect(wrapper.text()).not.toContain('出账会被拒绝')
  })

  it('打开月报按当月拉一次，按币种给净出账与事件方向', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const month = new Date().toISOString().slice(0, 7)
    expect(monthlyMock).toHaveBeenCalledWith(month, undefined)

    const drawer = monthlyDrawer(wrapper)
    expect(drawer.props('modelValue')).toBe(true)
    expect(drawer.text()).toContain('380.00 CNY')
    expect(drawer.text()).toContain('出账 2 笔')
    expect(drawer.text()).toContain('冲红 1 笔')
    expect(drawer.text()).toContain('90.00 USD')

    const table = drawer.findAllComponents({ name: 'ElTable' })[0]
    const rows = table.props('data') as Array<{ direction: string; batchId: string }>
    expect(rows.map((item) => item.batchId)).toEqual(['STL-1', 'STL-9'])
    expect(drawer.text()).toContain('出账')
    expect(drawer.text()).toContain('冲红')
    expect(drawer.text()).toContain('月报是查询不是凭证')
  })

  it('换月与按商户收窄都重新查一次，商户用户不带商户号', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    const admin = mountView()
    await flushPromises()
    await admin
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const drawer = monthlyDrawer(admin)
    await drawer.findComponent({ name: 'ElDatePicker' }).vm.$emit('update:modelValue', '2026-11')
    await drawer.findComponent({ name: 'ElDatePicker' }).vm.$emit('change', '2026-11')
    await flushPromises()
    expect(monthlyMock).toHaveBeenLastCalledWith('2026-11', undefined)

    const merchant = drawer.findAllComponents({ name: 'ElInput' }).at(-1)!
    merchant.vm.$emit('update:modelValue', ' MRC-A ')
    merchant.vm.$emit('change', ' MRC-A ')
    await flushPromises()
    expect(monthlyMock).toHaveBeenLastCalledWith('2026-11', 'MRC-A')

    const merchantUser = mountView(false)
    await flushPromises()
    await merchantUser
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()
    const merchantDrawer = monthlyDrawer(merchantUser)
    // 日期选择器内部也有 ElInput，按输入框占位文案判断商户输入框不存在
    expect(merchantDrawer.html()).not.toContain('商户号（留空看全平台）')
    expect(monthlyMock).toHaveBeenLastCalledWith(new Date().toISOString().slice(0, 7), undefined)
  })

  it('下载月报 CSV 带上当前月份与商户', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthlyCsvMock.mockResolvedValue(undefined)
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    await monthlyDrawer(wrapper)
      .findAll('button')
      .find((item) => item.text() === '下载 CSV')!
      .trigger('click')
    await flushPromises()

    expect(monthlyCsvMock).toHaveBeenCalledWith(new Date().toISOString().slice(0, 7), undefined)
  })

  it('月报里点批次号进同一批的详情，追数还是看凭证', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    detailMock.mockResolvedValue({
      batch: { ...draft, status: 'SETTLED' },
      blockers: { openDiffTickets: 0, diffTypes: [], enforced: true },
      items: []
    })
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const drawer = monthlyDrawer(wrapper)
    const table = drawer.findAllComponents({ name: 'ElTable' })[0]
    await table.find('.mono').trigger('click')
    await flushPromises()

    expect(detailMock).toHaveBeenCalledWith('STL-1')
    expect(statementListMock).toHaveBeenCalledWith('STL-1')
  })
  it('打开月报时顺带拉当月对账单历史：查询与定稿在同一个抽屉里', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementListMock.mockResolvedValue([monthStatement])
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementListMock).toHaveBeenCalledWith({
      month: new Date().toISOString().slice(0, 7),
      merchantId: undefined,
      limit: 20
    })
    const drawer = monthlyDrawer(wrapper)
    expect(drawer.text()).toContain('MS-1')
    // 币种默认跟当月第一个币种走，避免运营在高亮 USD 的情况下给 CNY 出单
    expect(drawer.text()).toContain('月度对账单')
  })

  it('生成对账单带上月份与币种，成功后刷新历史', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementGenerateMock.mockResolvedValue({ statement: monthStatement, items: [] })
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const drawer = monthlyDrawer(wrapper)
    const calls = monthStatementListMock.mock.calls.length
    await drawer
      .findAll('button')
      .find((item) => item.text() === '生成对账单')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementGenerateMock).toHaveBeenCalledWith({
      merchantId: undefined,
      currency: 'CNY',
      month: new Date().toISOString().slice(0, 7)
    })
    expect(monthStatementListMock.mock.calls.length).toBe(calls + 1)
  })

  it('下载对账单 CSV 用单据号，不用当前筛选条件', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementListMock.mockResolvedValue([monthStatement])
    monthStatementCsvMock.mockResolvedValue(undefined)
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const drawer = monthlyDrawer(wrapper)
    const tables = drawer.findAllComponents({ name: 'ElTable' })
    const historyTable = tables[tables.length - 1]
    await historyTable
      .findAll('button')
      .find((item) => item.text() === '下载 CSV')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementCsvMock).toHaveBeenCalledWith('MS-1')
  })

  it('打包下载一次取走当月该币种的全部对账单：不带商户号就是全量', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementBundleMock.mockResolvedValue(undefined)
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    await monthlyDrawer(wrapper)
      .findAll('button')
      .find((item) => item.text() === '打包下载')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementBundleMock).toHaveBeenCalledWith('2026-12', 'CNY', undefined)
  })

  it('打包下载商户用户也能用，且只带自己的商户号由后端切片', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementBundleMock.mockResolvedValue(undefined)
    const wrapper = mountView(false)
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const drawer = monthlyDrawer(wrapper)
    expect(drawer.findAll('button').map((item) => item.text())).toContain('打包下载')
    await drawer
      .findAll('button')
      .find((item) => item.text() === '打包下载')!
      .trigger('click')
    await flushPromises()

    // 商户用户没有商户筛选器，参数留给后端按登录态决定
    expect(monthStatementBundleMock).toHaveBeenCalledWith('2026-12', 'CNY', undefined)
  })

  const coverageView = {
    month: '2026-12',
    currency: 'CNY',
    expected: 2,
    covered: 1,
    missing: 1,
    multiVersion: 0,
    extra: 0,
    truncated: false,
    rows: [
      {
        merchantId: 'MRC-B',
        expected: true,
        statementCount: 0,
        latestStatementId: null,
        latestNetMinor: null,
        latestGeneratedAt: null,
        status: 'MISSING'
      },
      {
        merchantId: 'MRC-A',
        expected: true,
        statementCount: 2,
        latestStatementId: 'MS-2',
        latestNetMinor: 38000,
        latestGeneratedAt: '2026-12-31T10:00:00Z',
        status: 'MULTI_VERSION'
      }
    ]
  }

  const singleBatchResult = {
    month: '2026-12',
    currency: 'CNY',
    requested: 1,
    created: 1,
    reused: 0,
    skipped: 0,
    failed: 0,
    items: [
      {
        merchantId: 'MRC-B',
        status: 'CREATED',
        statementId: 'MS-9',
        netMinor: 12000,
        message: null
      }
    ]
  }

  async function openCoverageDialog(wrapper: ReturnType<typeof mountView>) {
    monthlyMock.mockResolvedValue(monthlyView)
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()
    await monthlyDrawer(wrapper)
      .findAll('button')
      .find((item) => item.text() === '出单覆盖')!
      .trigger('click')
    await flushPromises()
    return wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((item) => item.props('title') === '出单覆盖')!
  }

  it('出单覆盖：缺失排在前面，计数与状态文案一起给出', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementCoverageMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      expected: 2,
      covered: 1,
      missing: 1,
      multiVersion: 0,
      extra: 0,
      truncated: false,
      rows: [
        {
          merchantId: 'MRC-B',
          expected: true,
          statementCount: 0,
          latestStatementId: null,
          latestNetMinor: null,
          latestGeneratedAt: null,
          status: 'MISSING'
        },
        {
          merchantId: 'MRC-A',
          expected: true,
          statementCount: 1,
          latestStatementId: 'MS-1',
          latestNetMinor: 38000,
          latestGeneratedAt: '2026-12-31T10:00:00Z',
          status: 'COVERED'
        }
      ]
    })
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    await monthlyDrawer(wrapper)
      .findAll('button')
      .find((item) => item.text() === '出单覆盖')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementCoverageMock).toHaveBeenCalledWith({
      month: '2026-12',
      currency: 'CNY',
      merchantId: undefined
    })
    const dialog = wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((item) => item.props('title') === '出单覆盖')!
    expect(dialog.text()).toContain('缺失 1')
    expect(dialog.text()).toContain('已覆盖 1')
    expect(dialog.text()).toContain('MRC-B')
    expect(dialog.text()).toContain('缺失')
  })

  it('缺失行补出单：按单户提交，回来后覆盖表与单据列表都重拉', async () => {
    monthStatementCoverageMock.mockResolvedValue(coverageView)
    monthStatementBatchMock.mockResolvedValue(singleBatchResult)
    const wrapper = mountView()
    await flushPromises()
    const dialog = await openCoverageDialog(wrapper)
    const coverageCalls = monthStatementCoverageMock.mock.calls.length
    const listCalls = monthStatementListMock.mock.calls.length

    await dialog
      .findAll('button')
      .find((item) => item.text() === '补出单')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementBatchMock).toHaveBeenCalledWith({
      month: '2026-12',
      currency: 'CNY',
      merchantIds: ['MRC-B']
    })
    // 覆盖是此刻的视图：动作之后必须重拉，两个都刷新
    expect(monthStatementCoverageMock.mock.calls.length).toBe(coverageCalls + 1)
    expect(monthStatementListMock.mock.calls.length).toBe(listCalls + 1)
  })

  it('补出单被批量口径跳过时给 warning：这是口径不一致的信号', async () => {
    monthStatementCoverageMock.mockResolvedValue(coverageView)
    monthStatementBatchMock.mockResolvedValue({
      ...singleBatchResult,
      created: 0,
      skipped: 1,
      items: [
        {
          merchantId: 'MRC-B',
          status: 'SKIPPED',
          statementId: null,
          netMinor: null,
          message: '该月该币种没有净额大于 0 的批次'
        }
      ]
    })
    const warning = vi.spyOn(ElMessage, 'warning')
    const success = vi.spyOn(ElMessage, 'success')
    const wrapper = mountView()
    await flushPromises()
    const dialog = await openCoverageDialog(wrapper)

    await dialog
      .findAll('button')
      .find((item) => item.text() === '补出单')!
      .trigger('click')
    await flushPromises()

    expect(warning).toHaveBeenCalled()
    expect(String(warning.mock.calls.at(-1)?.[0])).toContain('不一致')
    expect(success).not.toHaveBeenCalled()
  })

  it('看版本就地展开该户单据，再点同一户收起，不动月报筛选器', async () => {
    monthStatementCoverageMock.mockResolvedValue(coverageView)
    monthStatementListMock.mockResolvedValue([
      { ...monthStatement, id: 'MS-2', netMinor: 38000 },
      { ...monthStatement, id: 'MS-1', netMinor: 0 }
    ])
    const wrapper = mountView()
    await flushPromises()
    const dialog = await openCoverageDialog(wrapper)
    const monthlyCalls = monthlyMock.mock.calls.length

    await dialog
      .findAll('button')
      .find((item) => item.text() === '看版本')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementListMock).toHaveBeenLastCalledWith({
      merchantId: 'MRC-A',
      month: '2026-12',
      currency: 'CNY',
      limit: coverageView.rows.length + 20
    })
    expect(dialog.text()).toContain('MS-2')
    expect(dialog.text()).toContain('共 2 份')
    // 月报筛选器不动：看版本是局部动作
    expect(monthlyMock.mock.calls.length).toBe(monthlyCalls)

    await dialog
      .findAll('button')
      .find((item) => item.text() === '收起')!
      .trigger('click')
    await flushPromises()
    expect(dialog.text()).not.toContain('共 2 份')
  })

  it('出单覆盖只给管理员：商户用户在月报里看不到这个按钮', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    const wrapper = mountView(false)
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const texts = monthlyDrawer(wrapper)
      .findAll('button')
      .map((item) => item.text())
    expect(texts).not.toContain('出单覆盖')
    expect(texts).toContain('打包下载')
  })

  it('批量出单只给管理员：商户用户在月报里看不到这个按钮', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    const wrapper = mountView(false)
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const texts = monthlyDrawer(wrapper)
      .findAll('button')
      .map((item) => item.text())
    expect(texts).toContain('生成对账单')
    expect(texts).not.toContain('批量出单')
  })

  it('批量出单留空商户号即全量：提交只带月份与币种，结果逐户列出并刷新历史', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementBatchMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      requested: 2,
      created: 1,
      reused: 0,
      skipped: 1,
      failed: 0,
      items: [
        {
          merchantId: 'MRC-A',
          status: 'CREATED',
          statementId: 'MS-1',
          netMinor: 38000,
          message: null
        },
        {
          merchantId: 'MRC-B',
          status: 'SKIPPED',
          statementId: null,
          netMinor: null,
          message: '商户 MRC-B 在 2026-12 没有 CNY 的结算资金'
        }
      ]
    })
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const drawer = monthlyDrawer(wrapper)
    const calls = monthStatementListMock.mock.calls.length
    await drawer
      .findAll('button')
      .find((item) => item.text() === '批量出单')!
      .trigger('click')
    await flushPromises()

    const dialog = wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((item) => item.props('title') === '批量生成月度对账单')!
    // 月份跟月报筛选器走：批量出的必须是运营正在看的那个月
    expect((dialog.find('input[disabled]').element as HTMLInputElement).value).toBe(
      new Date().toISOString().slice(0, 7)
    )

    await dialog
      .findAll('button')
      .find((item) => item.text() === '开始出单')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementBatchMock).toHaveBeenCalledWith({
      month: new Date().toISOString().slice(0, 7),
      currency: 'CNY',
      merchantIds: undefined
    })
    expect(dialog.text()).toContain('受理 2 户')
    expect(dialog.text()).toContain('新建 1')
    expect(dialog.text()).toContain('跳过 1')
    // 跳过要带原因：运营才知道是「这月没资金」而不是「出错」
    expect(dialog.text()).toContain('没有 CNY 的结算资金')
    expect(monthStatementListMock.mock.calls.length).toBe(calls + 1)
  })

  it('批量出单填了商户号就按行与逗号拆开，重复提交不会重复出单', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementBatchMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      requested: 2,
      created: 0,
      reused: 2,
      skipped: 0,
      failed: 0,
      items: [
        {
          merchantId: 'MRC-A',
          status: 'REUSED',
          statementId: 'MS-1',
          netMinor: 38000,
          message: '内容未变'
        },
        {
          merchantId: 'MRC-B',
          status: 'REUSED',
          statementId: 'MS-2',
          netMinor: 9000,
          message: '内容未变'
        }
      ]
    })
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const drawer = monthlyDrawer(wrapper)
    await drawer
      .findAll('button')
      .find((item) => item.text() === '批量出单')!
      .trigger('click')
    await flushPromises()

    const dialog = wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((item) => item.props('title') === '批量生成月度对账单')!
    const textarea = dialog.find('textarea')
    await textarea.setValue('MRC-A，MRC-B\nMRC-A ')
    await dialog
      .findAll('button')
      .find((item) => item.text() === '开始出单')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementBatchMock).toHaveBeenCalledWith({
      month: new Date().toISOString().slice(0, 7),
      currency: 'CNY',
      merchantIds: ['MRC-A', 'MRC-B', 'MRC-A']
    })
    expect(dialog.text()).toContain('复用 2')
  })

  /*
   * 口径自检（ADR 0106）：入口挂在单据行、一次一份、三态各自呈现。
   * 对话框按标题「口径自检」定位——同页并存批量出单、出单覆盖等多个 ElDialog。
   */
  const driftTotals = {
    settledCount: 2,
    settledMinor: 50000,
    reversedCount: 1,
    reversedMinor: 12000,
    netMinor: 38000,
    eventCount: 3
  }

  async function openDriftDialog(wrapper: ReturnType<typeof mountView>) {
    const drawer = monthlyDrawer(wrapper)
    await drawer
      .findAll('button')
      .find((item) => item.text() === '自检')!
      .trigger('click')
    await flushPromises()
    return wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((item) => item.props('title') === '口径自检')!
  }

  it('自检一致时只给成功提示，不渲染差异表', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementListMock.mockResolvedValue([monthStatement])
    monthStatementDriftMock.mockResolvedValue({
      statementId: 'MS-1',
      merchantId: 'MRC-A',
      month: '2026-12',
      currency: 'CNY',
      status: 'MATCH',
      stored: driftTotals,
      current: driftTotals,
      fields: []
    })
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const dialog = await openDriftDialog(wrapper)

    expect(monthStatementDriftMock).toHaveBeenCalledWith('MS-1')
    expect(dialog.text()).toContain('MS-1')
    expect(dialog.text()).toContain('与当期月报一致')
    // 一致时不该冒出差异表（表头「项目」）
    expect(dialog.text()).not.toContain('项目')
  })

  it('自检漂移时逐项列出，金额按币种格式化、笔数出整数', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementListMock.mockResolvedValue([monthStatement])
    monthStatementDriftMock.mockResolvedValue({
      statementId: 'MS-1',
      merchantId: 'MRC-A',
      month: '2026-12',
      currency: 'CNY',
      status: 'DRIFT',
      stored: driftTotals,
      current: {
        ...driftTotals,
        reversedCount: 2,
        reversedMinor: 20000,
        netMinor: 30000,
        eventCount: 4
      },
      fields: [
        { field: 'reversedCount', stored: 1, current: 2 },
        { field: 'reversedMinor', stored: 12000, current: 20000 },
        { field: 'netMinor', stored: 38000, current: 30000 },
        { field: 'eventCount', stored: 3, current: 4 }
      ]
    })
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const dialog = await openDriftDialog(wrapper)
    const text = dialog.text()

    expect(text).toContain('4 项与当期月报不同')
    expect(text).toContain('冲红笔数')
    expect(text).toContain('冲红金额')
    expect(text).toContain('净额')
    // 金额走 formatAmount：元 + 两位小数 + 币种；笔数保持原值
    expect(text).toContain('120.00 CNY')
    expect(text).toContain('200.00 CNY')
    expect(text).toContain('300.00 CNY')
    // 只在差异里的项目，相等的（出账笔数）不出现
    expect(text).not.toContain('出账笔数')
  })

  it('当期已无事件时给红色警示，不给差异表', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementListMock.mockResolvedValue([monthStatement])
    monthStatementDriftMock.mockResolvedValue({
      statementId: 'MS-1',
      merchantId: 'MRC-A',
      month: '2026-12',
      currency: 'CNY',
      status: 'GONE',
      stored: driftTotals,
      current: null,
      fields: []
    })
    const wrapper = mountView()
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const dialog = await openDriftDialog(wrapper)

    expect(dialog.text()).toContain('已经没有任何事件')
    expect(dialog.text()).not.toContain('项目')
  })

  /*
   * 整月漂移体检（ADR 0107 / 0108）：入口与「出单覆盖」并列、只给管理员，
   * 顶部四块计数、正文只列异常，点行进单份自检且不叠两层遮罩。
   */
  const driftScanRow = (overrides: Record<string, unknown>) => ({
    statementId: 'MS-1',
    merchantId: 'MRC-A',
    month: '2026-12',
    currency: 'CNY',
    status: 'DRIFT',
    stored: driftTotals,
    current: {
      ...driftTotals,
      reversedCount: 2,
      reversedMinor: 20000,
      netMinor: 30000,
      eventCount: 4
    },
    fields: [
      { field: 'reversedCount', stored: 1, current: 2 },
      { field: 'reversedMinor', stored: 12000, current: 20000 },
      { field: 'netMinor', stored: 38000, current: 30000 },
      { field: 'eventCount', stored: 3, current: 4 }
    ],
    ...overrides
  })

  async function openScanDialog(wrapper: ReturnType<typeof mountView>) {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementListMock.mockResolvedValue([monthStatement])
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()
    await monthlyDrawer(wrapper)
      .findAll('button')
      .find((item) => item.text() === '漂移体检')!
      .trigger('click')
    await flushPromises()
    return wrapper
      .findAllComponents({ name: 'ElDialog' })
      .find((item) => item.props('title') === '漂移体检')!
  }

  it('漂移体检：拉一次整月扫描，四块计数与只含异常的行一起给出', async () => {
    monthStatementDriftScanMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      scanned: 2,
      matched: 0,
      drifted: 1,
      gone: 1,
      truncated: false,
      rows: [
        driftScanRow({
          statementId: 'MS-2',
          merchantId: 'MRC-B',
          status: 'GONE',
          current: null,
          fields: []
        }),
        driftScanRow({})
      ]
    })
    const wrapper = mountView()
    await flushPromises()

    const dialog = await openScanDialog(wrapper)
    const text = dialog.text()

    expect(monthStatementDriftScanMock).toHaveBeenCalledWith({
      month: '2026-12',
      currency: 'CNY',
      merchantId: undefined
    })
    expect(text).toContain('扫描单据')
    expect(text).toContain('已消失')
    // 已消失排在前面（与后端同一套优先级），摘要位给「当期已无事件」
    expect(text).toContain('当期已无事件')
    // 漂移行只报前三个字段名 + 总数，不逐项摊开
    expect(text).toContain('冲红笔数、冲红金额、净额 等 4 项')
  })

  it('漂移体检：全部一致时只给成功条，不出异常表', async () => {
    monthStatementDriftScanMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      scanned: 3,
      matched: 3,
      drifted: 0,
      gone: 0,
      truncated: false,
      rows: []
    })
    const wrapper = mountView()
    await flushPromises()

    const dialog = await openScanDialog(wrapper)

    expect(dialog.text()).toContain('全部与当期月报一致')
    expect(dialog.text()).not.toContain('对账单号')
  })

  it('漂移体检：扫到上限要显式说还有没扫到的', async () => {
    monthStatementDriftScanMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      scanned: 200,
      matched: 199,
      drifted: 1,
      gone: 0,
      truncated: true,
      rows: [driftScanRow({})]
    })
    const wrapper = mountView()
    await flushPromises()

    const dialog = await openScanDialog(wrapper)

    expect(dialog.text()).toContain('只扫了前 200 份')
    expect(dialog.text()).toContain('没列出来不等于没问题')
  })

  it('漂移体检：点行进单份自检，先关体检再开自检', async () => {
    monthStatementDriftScanMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      scanned: 1,
      matched: 0,
      drifted: 1,
      gone: 0,
      truncated: false,
      rows: [driftScanRow({})]
    })
    monthStatementDriftMock.mockResolvedValue({
      statementId: 'MS-1',
      merchantId: 'MRC-A',
      month: '2026-12',
      currency: 'CNY',
      status: 'MATCH',
      stored: driftTotals,
      current: driftTotals,
      fields: []
    })
    const wrapper = mountView()
    await flushPromises()

    const scanDialog = await openScanDialog(wrapper)
    await scanDialog
      .findAll('button')
      .find((item) => item.text() === '自检')!
      .trigger('click')
    await flushPromises()

    expect(monthStatementDriftMock).toHaveBeenCalledWith('MS-1')
    const dialogs = wrapper.findAllComponents({ name: 'ElDialog' })
    const scan = dialogs.find((item) => item.props('title') === '漂移体检')!
    const drift = dialogs.find((item) => item.props('title') === '口径自检')!
    expect(scan.props('modelValue')).toBe(false)
    expect(drift.props('modelValue')).toBe(true)
    expect(drift.text()).toContain('与当期月报一致')
  })

  it('月报历史同组多版本：最新标「最新」、旧版标「旧版」，单版本的行不显示徽标', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementListMock.mockResolvedValue([
      { ...monthStatement, id: 'MS-3', versionNo: 2, versionCount: 2 },
      { ...monthStatement, id: 'MS-1', versionNo: 1, versionCount: 2 },
      { ...monthStatement, id: 'MS-9', merchantId: 'MRC-B', versionNo: 1, versionCount: 1 }
    ])
    const wrapper = mountView()
    await flushPromises()

    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    const text = (await monthlyDrawer(wrapper)).text()
    expect(text).toContain('v2 最新')
    expect(text).toContain('v1 旧版')
    // 只有一份的组不显示任何版本字样，绝大多数单子不该被噪声污染
    expect(text).not.toContain('v1 最新')
  })

  it('漂移体检：漂移行就地补发，新单号与旧不同时如实报出并重拉体检', async () => {
    monthStatementDriftScanMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      scanned: 1,
      matched: 0,
      drifted: 1,
      gone: 0,
      truncated: false,
      rows: [driftScanRow({})]
    })
    monthStatementGenerateMock.mockResolvedValue({
      statement: { id: 'MS-9', merchantId: 'MRC-A', month: '2026-12', currency: 'CNY' },
      items: []
    })
    const confirmBox = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    const success = vi.spyOn(ElMessage, 'success')
    const wrapper = mountView()
    await flushPromises()

    const dialog = await openScanDialog(wrapper)
    await dialog
      .findAll('button')
      .find((item) => item.text() === '补发')!
      .trigger('click')
    await flushPromises()

    expect(confirmBox.mock.calls[0][1]).toBe('补发月度对账单')
    // 复用单户出单端点：商户号、月份、币种都取自这一行，不需要人再填一遍
    expect(monthStatementGenerateMock).toHaveBeenCalledWith({
      merchantId: 'MRC-A',
      currency: 'CNY',
      month: '2026-12'
    })
    expect(success.mock.calls[0][0]).toContain('MS-9')
    expect(success.mock.calls[0][0]).toContain('MS-1')
    // 体检结论只在那次扫描成立，动作后要重拉，不能拿本地行改状态糊过去
    expect(monthStatementDriftScanMock).toHaveBeenCalledTimes(2)
    expect(monthStatementListMock.mock.calls.length).toBeGreaterThanOrEqual(2)
  })

  it('漂移体检：补发拿到同一单号时只给提示，不谎报成功', async () => {
    monthStatementDriftScanMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      scanned: 1,
      matched: 0,
      drifted: 1,
      gone: 0,
      truncated: false,
      rows: [driftScanRow({})]
    })
    monthStatementGenerateMock.mockResolvedValue({
      statement: { id: 'MS-1', merchantId: 'MRC-A', month: '2026-12', currency: 'CNY' },
      items: []
    })
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    const success = vi.spyOn(ElMessage, 'success')
    const warning = vi.spyOn(ElMessage, 'warning')
    const wrapper = mountView()
    await flushPromises()

    const dialog = await openScanDialog(wrapper)
    await dialog
      .findAll('button')
      .find((item) => item.text() === '补发')!
      .trigger('click')
    await flushPromises()

    expect(success).not.toHaveBeenCalled()
    expect(warning.mock.calls[0][0]).toContain('先重新体检')
  })

  it('漂移体检：已消失的单不给补发（当期已无事件，重新生成必然被拒）', async () => {
    monthStatementDriftScanMock.mockResolvedValue({
      month: '2026-12',
      currency: 'CNY',
      scanned: 1,
      matched: 0,
      drifted: 0,
      gone: 1,
      truncated: false,
      rows: [
        driftScanRow({
          statementId: 'MS-2',
          merchantId: 'MRC-B',
          status: 'GONE',
          current: null,
          fields: []
        })
      ]
    })
    const wrapper = mountView()
    await flushPromises()

    const dialog = await openScanDialog(wrapper)

    expect(dialog.findAll('button').some((item) => item.text() === '补发')).toBe(false)
    expect(dialog.findAll('button').some((item) => item.text() === '自检')).toBe(true)
  })

  it('漂移体检：商户用户看不到入口', async () => {
    monthlyMock.mockResolvedValue(monthlyView)
    monthStatementListMock.mockResolvedValue([monthStatement])
    const wrapper = mountView(false)
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '月报')!
      .trigger('click')
    await flushPromises()

    expect(
      monthlyDrawer(wrapper)
        .findAll('button')
        .some((item) => item.text() === '漂移体检')
    ).toBe(false)
  })
})
