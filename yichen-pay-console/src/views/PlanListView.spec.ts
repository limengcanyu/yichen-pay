import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listPlansMock, createPlanMock, archivePlanMock } = vi.hoisted(() => ({
  listPlansMock: vi.fn(),
  createPlanMock: vi.fn(),
  archivePlanMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => ({ query: {} })
}))

vi.mock('@/api/console', () => ({
  listPlans: listPlansMock,
  createPlan: createPlanMock,
  archivePlan: archivePlanMock,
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
    periodDays: 30,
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
    periodDays: 30,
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
  })

  it('首屏按分页拉取套餐并展示价格、账期与状态', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listPlansMock).toHaveBeenCalledWith({ page: 0, size: 20, status: undefined })
    expect(wrapper.text()).toContain('PRO')
    expect(wrapper.text()).toContain('专业版')
    expect(wrapper.text()).toContain('199.00 CNY')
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
      periodDays: 30,
      trialDays: 14
    })
  })
})
