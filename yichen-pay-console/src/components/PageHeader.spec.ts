import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import PageHeader from './PageHeader.vue'

describe('PageHeader', () => {
  it('渲染标题、描述与操作插槽', () => {
    const wrapper = mount(PageHeader, {
      props: { title: '渠道流水', description: '查看渠道流水' },
      slots: { actions: '<button>导入</button>' }
    })

    expect(wrapper.get('h1').text()).toBe('渠道流水')
    expect(wrapper.text()).toContain('查看渠道流水')
    expect(wrapper.get('.page-head-actions button').text()).toBe('导入')
  })

  it('没有描述时不渲染段落', () => {
    const wrapper = mount(PageHeader, { props: { title: '对账批次' } })

    expect(wrapper.find('p').exists()).toBe(false)
  })
})
