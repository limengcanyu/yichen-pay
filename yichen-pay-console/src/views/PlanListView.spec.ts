import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  listPlansMock,
  createPlanMock,
  archivePlanMock,
  listPlanPricesMock,
  addPlanPriceMock,
  listPlanPriceMigrationsMock,
  migratePlanPricesMock
} = vi.hoisted(() => ({
  listPlansMock: vi.fn(),
  createPlanMock: vi.fn(),
  archivePlanMock: vi.fn(),
  listPlanPricesMock: vi.fn(),
  addPlanPriceMock: vi.fn(),
  listPlanPriceMigrationsMock: vi.fn(),
  migratePlanPricesMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  listPlans: listPlansMock,
  createPlan: createPlanMock,
  archivePlan: archivePlanMock,
  listPlanPrices: listPlanPricesMock,
  addPlanPrice: addPlanPriceMock,
  listPlanPriceMigrations: listPlanPriceMigrationsMock,
  migratePlanPrices: migratePlanPricesMock,
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import PlanListView from './PlanListView.vue'

const plans = [
  {
    id: 'PLAN-1',
    merchantId: 'MRC-A',
    code: 'PRO',
    name: '专业版',
    amountMinor: 19900,
    currency: 'CNY',
    periodUnit: 'MONTH',
    periodLength: 1,
    trialDays: 14,
    status: 'ACTIVE',
    createdAt: '2026-12-10T00:00:00Z',
    updatedAt: '2026-12-10T00:00:00Z'
  },
  {
    id: 'PLAN-2',
    merchantId: 'MRC-A',
    code: 'OLD',
    name: '旧版',
    amountMinor: 9900,
    currency: 'CNY',
    periodUnit: 'DAY',
    periodLength: 30,
    trialDays: 14,
    status: 'ARCHIVED',
    createdAt: '2026-11-10T00:00:00Z',
    updatedAt: '2026-12-01T00:00:00Z'
  }
]

function mountView() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(PlanListView, {
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('PlanListView', () => {
  beforeEach(() => {
    listPlansMock.mockReset().mockResolvedValue({ items: plans, total: 2, page: 0, size: 20 })
    createPlanMock.mockReset()
    archivePlanMock.mockReset()
    listPlanPricesMock.mockReset()
    addPlanPriceMock.mockReset()
    listPlanPriceMigrationsMock.mockReset().mockResolvedValue([])
    migratePlanPricesMock.mockReset()
  })

  it('首屏按分页拉取套餐并展示价格、账期与状态', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listPlansMock).toHaveBeenCalledWith({ page: 0, size: 20, status: undefined })
    expect(wrapper.text()).toContain('PRO')
    expect(wrapper.text()).toContain('专业版')
    expect(wrapper.text()).toContain('199.00 CNY')
    expect(wrapper.text()).toContain('1 个月')
    expect(wrapper.text()).toContain('30 天')
    expect(wrapper.text()).toContain('在售')
    expect(wrapper.text()).toContain('已归档')
    expect(wrapper.text()).toContain('共 2 条 · 第 1 页 · 每页 20 条')
  })

  it('按状态筛选后从第一页重查', async () => {
    const wrapper = mountView()
    await flushPromises()

    const select = wrapper.findComponent({ name: 'ElSelect' })
    await select.vm.$emit('update:modelValue', 'ARCHIVED')
    const searchButton = wrapper.findAll('button').find((item) => item.text() === '查询')
    await searchButton!.trigger('click')
    await flushPromises()

    expect(listPlansMock).toHaveBeenLastCalledWith({ page: 0, size: 20, status: 'ARCHIVED' })
  })

  it('确认归档后调用归档接口并刷新列表', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    archivePlanMock.mockResolvedValue({ ...plans[0], status: 'ARCHIVED' })
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '归档')
    await button!.trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalled()
    expect(archivePlanMock).toHaveBeenCalledWith('PLAN-1')
    expect(listPlansMock).toHaveBeenCalledTimes(2)
    confirm.mockRestore()
  })

  it('已归档套餐不显示归档按钮，取消确认也不发请求', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue(new Error('cancel'))
    const wrapper = mountView()
    await flushPromises()

    const buttons = wrapper.findAll('button').filter((item) => item.text() === '归档')
    expect(buttons).toHaveLength(1)

    await buttons[0].trigger('click')
    await flushPromises()
    expect(archivePlanMock).not.toHaveBeenCalled()
    confirm.mockRestore()
  })

  it('点开价目抽屉拉取版本历史，展示在售与已退役', async () => {
    listPlanPricesMock.mockResolvedValue([
      {
        id: 'PRICE-2',
        planId: 'PLAN-1',
        versionNo: 2,
        amountMinor: 24900,
        currency: 'CNY',
        effectiveFrom: '2026-12-15T00:00:00Z',
        status: 'ACTIVE',
        retiredAt: null,
        createdAt: '2026-12-15T00:00:00Z'
      },
      {
        id: 'PRICE-1',
        planId: 'PLAN-1',
        versionNo: 1,
        amountMinor: 19900,
        currency: 'CNY',
        effectiveFrom: '2026-12-10T00:00:00Z',
        status: 'RETIRED',
        retiredAt: '2026-12-15T00:00:00Z',
        createdAt: '2026-12-10T00:00:00Z'
      }
    ])
    const wrapper = mountView()
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '价目')
    await button!.trigger('click')
    await flushPromises()

    expect(listPlanPricesMock).toHaveBeenCalledWith('PLAN-1')
    const drawer = wrapper.findComponent({ name: 'ElDrawer' })
    expect(drawer.props('modelValue')).toBe(true)
    // 抽屉内容会 teleport 到 body，这里直接断言注入表格的数据
    const priceTable = wrapper.findAllComponents({ name: 'ElTable' })[1]
    const rows = priceTable.props('data') as Array<{
      versionNo: number
      amountMinor: number
      status: string
    }>
    expect(rows.map((item) => item.versionNo)).toEqual([2, 1])
    expect(rows[0].amountMinor).toBe(24900)
    expect(rows.map((item) => item.status)).toEqual(['ACTIVE', 'RETIRED'])
  })

  it('打开价目抽屉同时拉迁移历史，迁移入口按最老退役版本预选并提交', async () => {
    listPlanPricesMock.mockResolvedValue([
      {
        id: 'PRICE-2',
        planId: 'PLAN-1',
        versionNo: 2,
        amountMinor: 24900,
        currency: 'CNY',
        effectiveFrom: '2026-12-15T00:00:00Z',
        status: 'ACTIVE',
        retiredAt: null,
        createdAt: '2026-12-15T00:00:00Z'
      },
      {
        id: 'PRICE-1',
        planId: 'PLAN-1',
        versionNo: 1,
        amountMinor: 19900,
        currency: 'CNY',
        effectiveFrom: '2026-12-10T00:00:00Z',
        status: 'RETIRED',
        retiredAt: '2026-12-15T00:00:00Z',
        createdAt: '2026-12-10T00:00:00Z'
      }
    ])
    listPlanPriceMigrationsMock.mockResolvedValue([
      {
        id: 'MIG-1',
        planId: 'PLAN-1',
        fromPriceId: 'PRICE-1',
        toPriceId: 'PRICE-2',
        fromVersion: 1,
        toVersion: 2,
        merchantId: 'MRC-A',
        migratedCount: 3,
        skippedCount: 1,
        createdAt: '2026-12-16T00:00:00Z'
      }
    ])
    const wrapper = mountView()
    await flushPromises()

    const priceButton = wrapper.findAll('button').find((item) => item.text() === '价目')
    await priceButton!.trigger('click')
    await flushPromises()

    expect(listPlanPriceMigrationsMock).toHaveBeenCalledWith('PLAN-1')
    // 主表格占第 0 个，价目表第 1 个，迁移历史表第 2 个
    const migrationTable = wrapper.findAllComponents({ name: 'ElTable' })[2]
    const migrationRows = migrationTable.props('data') as Array<{ id: string }>
    expect(migrationRows.map((item) => item.id)).toEqual(['MIG-1'])

    const migrateButton = wrapper.findAll('button').find((item) => item.text() === '迁移到在售价')
    expect(migrateButton).toBeTruthy()
    await migrateButton!.trigger('click')
    await flushPromises()

    const dialog = wrapper.findAllComponents({ name: 'ElDialog' })[1]
    expect(dialog.props('modelValue')).toBe(true)

    migratePlanPricesMock.mockResolvedValue({
      migrationId: 'MIG-2',
      planId: 'PLAN-1',
      fromVersion: 1,
      toVersion: 2,
      migrated: 2,
      skipped: 0,
      remaining: 0
    })
    const submit = wrapper.findAll('button').find((item) => item.text() === '开始迁移')
    await submit!.trigger('click')
    await flushPromises()

    expect(migratePlanPricesMock).toHaveBeenCalledWith('PLAN-1', {
      fromPriceId: 'PRICE-1',
      toPriceId: 'PRICE-2',
      limit: 200
    })
    expect(listPlanPriceMigrationsMock).toHaveBeenCalledTimes(2)
  })

  it('改价预填当前价，提交按元换算并刷新列表', async () => {
    addPlanPriceMock.mockResolvedValue({
      ...plans[0],
      amountMinor: 24900,
      priceVersion: 2
    })
    const wrapper = mountView()
    await flushPromises()

    const repriceButton = wrapper.findAll('button').find((item) => item.text() === '改价')
    await repriceButton!.trigger('click')
    await flushPromises()

    const amountInput = wrapper
      .findAll('input')
      .find((item) => item.attributes('placeholder')?.includes('249.00'))
    expect((amountInput!.element as HTMLInputElement).value).toBe('199.00')
    await amountInput!.setValue('249')

    const submit = wrapper.findAll('button').find((item) => item.text() === '确认改价')
    await submit!.trigger('click')
    await flushPromises()

    expect(addPlanPriceMock).toHaveBeenCalledWith('PLAN-1', { amountMinor: 24900, currency: 'CNY' })
    expect(listPlansMock).toHaveBeenCalledTimes(2)
  })

  it('已归档套餐没有改价入口', async () => {
    const wrapper = mountView()
    await flushPromises()

    const buttons = wrapper.findAll('button').filter((item) => item.text() === '改价')
    expect(buttons).toHaveLength(1)
  })

  it('填完表单按元换算成最小货币单位提交', async () => {
    createPlanMock.mockResolvedValue(plans[0])
    const wrapper = mountView()
    await flushPromises()

    const createButton = wrapper.findAll('button').find((item) => item.text() === '新建套餐')
    await createButton!.trigger('click')
    await flushPromises()

    const inputs = wrapper.findAll('input')
    // 表单顺序：编码、名称、价格、账期、试用
    const codeInput = inputs.find((item) => item.attributes('placeholder')?.includes('PRO'))
    const nameInput = inputs.find((item) => item.attributes('placeholder')?.includes('专业版'))
    const amountInput = inputs.find((item) => item.attributes('placeholder')?.includes('199.00'))
    await codeInput!.setValue('BASIC')
    await nameInput!.setValue('基础版')
    await amountInput!.setValue('99.5')

    const submit = wrapper.findAll('button').find((item) => item.text() === '创建')
    await submit!.trigger('click')
    await flushPromises()

    expect(createPlanMock).toHaveBeenCalledWith({
      code: 'BASIC',
      name: '基础版',
      amountMinor: 9950,
      currency: 'CNY',
      periodUnit: 'MONTH',
      periodLength: 1,
      trialDays: 14
    })
  })
})
