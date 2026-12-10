import axios, { AxiosError } from 'axios'

const CSRF_HEADER = 'X-XSRF-TOKEN'

export const http = axios.create({
  baseURL: '/api/console',
  timeout: 15000,
  withCredentials: true
})

let csrfToken: string | null = null

function readCookie(name: string): string | null {
  const prefix = `${name}=`
  for (const part of document.cookie.split(';')) {
    const item = part.trim()
    if (item.startsWith(prefix)) {
      return decodeURIComponent(item.slice(prefix.length))
    }
  }
  return null
}

/** 获取并缓存 CSRF 令牌；写操作前会自动调用。 */
export async function ensureCsrf(force = false): Promise<string> {
  if (csrfToken && !force) {
    return csrfToken
  }
  const { data } = await http.get<{ token: string }>('/auth/csrf')
  csrfToken = data.token || readCookie('XSRF-TOKEN')
  if (!csrfToken) {
    throw new Error('无法获取 CSRF 令牌')
  }
  return csrfToken
}

http.interceptors.request.use(async (config) => {
  const method = (config.method ?? 'get').toUpperCase()
  if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
    config.headers.set(CSRF_HEADER, await ensureCsrf())
  }
  return config
})

interface ApiErrorBody {
  message?: string
}

http.interceptors.response.use(
  (response) => response,
  (error: AxiosError<ApiErrorBody>) => {
    const url = error.config?.url ?? ''
    // 登录与会话探测的 401 由页面自行处理，其余 401 视为会话过期
    const handledByPage =
      url.endsWith('/auth/login') || url.endsWith('/auth/me') || url.endsWith('/auth/csrf')
    if (error.response?.status === 401 && !handledByPage) {
      csrfToken = null
      window.dispatchEvent(new Event('console:unauthorized'))
    }
    return Promise.reject(error)
  }
)

export function errorMessage(error: unknown): string {
  if (axios.isAxiosError<ApiErrorBody>(error)) {
    return error.response?.data?.message ?? error.message
  }
  return error instanceof Error ? error.message : '请求失败'
}
