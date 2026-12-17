import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { replaceMock, loginMock, routeQuery } = vi.hoisted(() => ({
  replaceMock: vi.fn(),
  loginMock: vi.fn(),
  routeQuery: {} as Record<string, string>
}))

vi.mock('vue-router', () => ({
  useRoute: () => ({ query: routeQuery }),
  useRouter: () => ({ replace: replaceMock })
}))

vi.mock('@/api/console', () => ({
  login: loginMock,
  logout: vi.fn(),
  fetchMe: vi.fn()
}))

import LoginView from './LoginView.vue'

function mountLogin() {
  const pinia = createPinia()
  return mount(LoginView, { global: { plugins: [pinia, ElementPlus] } })
}

async function submit(wrapper: ReturnType<typeof mountLogin>, username = '', password = '') {
  const inputs = wrapper.findAll('input')
  await inputs[0].setValue(username)
  await inputs[1].setValue(password)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

describe('LoginView', () => {
  beforeEach(() => {
    replaceMock.mockReset()
    loginMock.mockReset()
    for (const key of Object.keys(routeQuery)) {
      delete routeQuery[key]
    }
  })

  it('未填写用户名或密码时提示且不发起登录', async () => {
    const wrapper = mountLogin()

    await submit(wrapper)

    expect(loginMock).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('请输入用户名和密码')
  })

  it('登录成功后跳转默认首页', async () => {
    loginMock.mockResolvedValue({
      id: 'U-1',
      username: 'admin',
      role: 'PLATFORM_ADMIN',
      platformAdmin: true
    })
    const wrapper = mountLogin()

    await submit(wrapper, ' admin ', 'secret')

    expect(loginMock).toHaveBeenCalledWith('admin', 'secret')
    expect(replaceMock).toHaveBeenCalledWith('/payments')
  })

  it('带 redirect 参数时跳回原页面', async () => {
    loginMock.mockResolvedValue({
      id: 'U-1',
      username: 'admin',
      role: 'PLATFORM_ADMIN',
      platformAdmin: true
    })
    routeQuery.redirect = '/audit-logs'
    const wrapper = mountLogin()

    await submit(wrapper, 'admin', 'secret')

    expect(replaceMock).toHaveBeenCalledWith('/audit-logs')
  })

  it('登录失败时展示服务端错误且不跳转', async () => {
    loginMock.mockRejectedValue(new Error('用户名或密码错误'))
    const wrapper = mountLogin()

    await submit(wrapper, 'admin', 'wrong')

    expect(wrapper.text()).toContain('用户名或密码错误')
    expect(replaceMock).not.toHaveBeenCalled()
  })
})
