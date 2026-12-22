import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { useAuthStore } from '@/stores/auth'
import { beforeEach, describe, expect, it, vi } from 'vitest'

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
  statementDownloadMock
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
  statementDownloadMock: vi.fn()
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

describe('SettlementListView', () => {
  beforeEach(() => {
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

    // 只在对话框内找输入框：筛选栏也有一个币种输入框，按序号容易取错
    const dialog = wrapper.findComponent({ name: 'ElDialog' })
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
})
