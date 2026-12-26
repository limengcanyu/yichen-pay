import { describe, expect, it, beforeEach, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import AuditLogView from '@/views/AuditLogView.vue'
import type { AuditLogRow } from '@/api/types'

const { listAuditLogsMock } = vi.hoisted(() => ({ listAuditLogsMock: vi.fn() }))

vi.mock('@/api/console', () => ({ listAuditLogs: listAuditLogsMock }))

vi.mock('@/api/http', () => ({ errorMessage: (e: unknown) => String(e) }))

const rows: AuditLogRow[] = [
  {
    id: 1,
    actor: 'admin',
    action: 'SUBSCRIPTION_CANCEL',
    targetType: 'SUBSCRIPTION',
    targetId: 'SUB-1',
    merchantId: 'MRC-1',
    detail: '控制台取消订阅',
    createdAt: '2026-12-26T01:00:00Z'
  },
  {
    id: 2,
    actor: 'admin',
    action: 'SOMETHING_UNKNOWN',
    targetType: 'X',
    targetId: 'X-1',
    merchantId: '',
    detail: '',
    createdAt: '2026-12-26T02:00:00Z'
  }
]

function mountView() {
  return mount(AuditLogView, { global: { plugins: [ElementPlus] } })
}

describe('AuditLogView', () => {
  beforeEach(() => {
    listAuditLogsMock.mockReset()
    listAuditLogsMock.mockResolvedValue({ items: rows, total: rows.length })
  })

  it('首屏按默认分页拉取并渲染记录', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(listAuditLogsMock).toHaveBeenCalledWith({ page: 0, size: 20 })
    expect(wrapper.text()).toContain('admin')
    expect(wrapper.text()).toContain('SUB-1')
  })

  it('已知动作渲染中文标签，不暴露原始串', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('取消订阅')
    expect(wrapper.text()).not.toContain('SUBSCRIPTION_CANCEL')
  })

  it('未登记的动作回退显示原始串（降级行为固定下来）', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('SOMETHING_UNKNOWN')
  })
})
