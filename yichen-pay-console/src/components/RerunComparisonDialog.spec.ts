import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { describe, expect, it } from 'vitest'

import RerunComparisonDialog from './RerunComparisonDialog.vue'
import type { RerunComparison } from '@/api/types'

function comparison(overrides: Partial<RerunComparison> = {}): RerunComparison {
  return {
    previousBatchId: 'RB-OLD',
    bizDate: '2026-12-21',
    previousDiffCount: 3,
    diffCount: 3,
    unchangedCount: 1,
    closed: [{ kind: 'PAYMENT', bizNo: 'PO-A', fromDiffType: 'LOCAL_ONLY', toDiffType: 'MATCHED' }],
    opened: [{ kind: 'PAYMENT', bizNo: 'PO-D', fromDiffType: null, toDiffType: 'CHANNEL_ONLY' }],
    changed: [
      { kind: 'PAYMENT', bizNo: 'PO-B', fromDiffType: 'LOCAL_ONLY', toDiffType: 'AMOUNT_MISMATCH' }
    ],
    truncated: false,
    ...overrides
  }
}

function mountDialog(data: RerunComparison | null, visible = true) {
  return mount(RerunComparisonDialog, {
    props: { modelValue: visible, comparison: data },
    global: { plugins: [ElementPlus], stubs: { teleport: true } }
  })
}

describe('RerunComparisonDialog', () => {
  it('四组计数与两条恒等式都要显示出来', async () => {
    const wrapper = mountDialog(comparison())
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('重跑结果对比')
    expect(text).toContain('已闭合')
    expect(text).toContain('新开差异')
    expect(text).toContain('类型变化')
    expect(text).toContain('仍然未变')
    expect(text).toContain('重跑前差异 3')
    expect(text).toContain('重跑后差异 3')
    expect(text).toContain('RB-OLD')
  })

  it('明细按组展示前后差异类型，缺项两侧分别说明原因', async () => {
    const wrapper = mountDialog(comparison())
    await flushPromises()

    const text = wrapper.text()
    // 闭合：本地独有 → 一致
    expect(text).toContain('PO-A')
    expect(text).toContain('本地独有')
    expect(text).toContain('一致')
    // 新开：旧批次没有该项
    expect(text).toContain('PO-D')
    expect(text).toContain('不在旧批次')
    expect(text).toContain('渠道独有')
    // 类型变化
    expect(text).toContain('PO-B')
    expect(text).toContain('金额不一致')
  })

  it('旧差异项在新批次消失时显示「不在本次范围」，不说成已对平', async () => {
    const wrapper = mountDialog(
      comparison({
        diffCount: 0,
        unchangedCount: 0,
        closed: [
          { kind: 'PAYMENT', bizNo: 'PO-GONE', fromDiffType: 'LOCAL_ONLY', toDiffType: null }
        ],
        opened: [],
        changed: []
      })
    )
    await flushPromises()

    expect(wrapper.text()).toContain('不在本次范围')
    expect(wrapper.text()).toContain('PO-GONE')
    expect(wrapper.text()).toContain('没有新开差异')
  })

  it('明细截断时给出提示，但计数仍按真实值展示', async () => {
    const wrapper = mountDialog(comparison({ truncated: true, previousDiffCount: 480 }))
    await flushPromises()

    expect(wrapper.text()).toContain('明细已截断')
    expect(wrapper.text()).toContain('每组最多列出 200 条')
    expect(wrapper.text()).toContain('重跑前差异 480')
  })

  it('点「知道了」关闭对话框', async () => {
    const wrapper = mountDialog(comparison())
    await flushPromises()

    const button = wrapper.findAll('button').find((item) => item.text() === '知道了')
    await button!.trigger('click')
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([false])
  })

  it('没有对比数据时不渲染正文', async () => {
    const wrapper = mountDialog(null)
    await flushPromises()

    expect(wrapper.text()).not.toContain('重跑前差异')
    expect(wrapper.findAll('button').map((item) => item.text())).toContain('知道了')
  })
})
