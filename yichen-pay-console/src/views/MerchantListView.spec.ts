import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { listMerchantsMock, updateMerchantStatusMock } = vi.hoisted(() => ({
  listMerchantsMock: vi.fn(),
  updateMerchantStatusMock: vi.fn()
}))

vi.mock('@/api/console', () => ({
  listMerchants: listMerchantsMock,
  createMerchant: vi.fn(),
  updateMerchantStatus: updateMerchantStatusMock,
  updateMerchantQuota: vi.fn(),
  listApiKeys: vi.fn().mockResolvedValue([]),
  createApiKey: vi.fn(),
  revokeApiKey: vi.fn(),
  rotateApiKey: vi.fn(),
  getMerchantWebhook: vi.fn(),
  updateMerchantWebhook: vi.fn(),
  login: vi.fn(),
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import MerchantListView from './MerchantListView.vue'

function mountView() {
  return mount(MerchantListView, {
    global: { plugins: [createPinia(), ElementPlus] }
  })
}

const merchants = [
  {
    id: 'MRC-1',
    code: 'acme',
    name: '艾克米科技',
    status: 'ACTIVE',
    rateLimitPerMinute: 30
  },
  {
    id: 'MRC-2',
    code: 'globex',
    name: '环球贸易',
    status: 'SUSPENDED',
    rateLimitPerMinute: null
  }
]

describe('MerchantListView', () => {
  beforeEach(() => {
    listMerchantsMock.mockReset().mockResolvedValue(merchants)
    updateMerchantStatusMock.mockReset().mockResolvedValue(undefined)
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)
    vi.spyOn(ElMessage, 'error').mockImplementation(() => ({ close: () => {} }) as never)
  })

  it('加载并展示商户、状态与配额', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listMerchantsMock).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('艾克米科技')
    expect(wrapper.text()).toContain('环球贸易')
    expect(wrapper.text()).toContain('30/分钟')
    expect(wrapper.text()).toContain('跟随全局')
    const pills = wrapper.findAll('.status-pill').map((node) => node.text())
    expect(pills).toEqual(['正常', '停用'])
  })

  it('确认后停用启用中的商户并刷新列表', async () => {
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    const wrapper = mountView()
    await flushPromises()

    const suspend = wrapper.findAll('button').find((button) => button.text() === '停用')
    expect(suspend).toBeTruthy()
    await suspend!.trigger('click')
    await flushPromises()

    expect(updateMerchantStatusMock).toHaveBeenCalledWith('MRC-1', 'SUSPENDED')
    expect(listMerchantsMock).toHaveBeenCalledTimes(2)
  })

  it('取消确认时不调用停用接口', async () => {
    vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel')
    const wrapper = mountView()
    await flushPromises()

    const restore = wrapper.findAll('button').find((button) => button.text() === '恢复')
    await restore!.trigger('click')
    await flushPromises()

    expect(updateMerchantStatusMock).not.toHaveBeenCalled()
  })
})
