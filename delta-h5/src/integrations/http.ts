export type Role = 'user' | 'player' | 'cs' | 'guest'
export interface Envelope<T> { code: number; data?: T; msg?: string; maintenance?: boolean }
export const maintenanceEvent='delta:maintenance-required'
type SessionGuard = (role: 'user'|'player', sent: string) => (() => void) | undefined
// Bound by the browser entry, never by SSR. Do not put credentials on DOM events.
let sessionGuard: SessionGuard | undefined
export function bindSessionGuard(guard: SessionGuard) { sessionGuard = guard }
export class ApiError extends Error {
  constructor(readonly code: number, message: string) { super(message); this.name = 'ApiError' }
}
type Query = Record<string, string | number | boolean | null | undefined>
type Options = {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  query?: Query
  body?: object | FormData
  role?: Role
  token?: string
  signal?: AbortSignal
}

// 浏览器请求仅发往当前站点的 API；用户或打手的失效响应交由发起请求时捕获的会话守卫处理。
export async function request<T>(path: string, options: Options = {}): Promise<T> {
  if (!path.startsWith('/') || path.startsWith('//') || /[\\?#]/.test(path))
    throw new TypeError('Invalid API path')
  const url = new URL('/api' + path, window.location.origin)
  if (!url.pathname.startsWith('/api/')) throw new TypeError('API path outside namespace')
  for (const [key, value] of Object.entries(options.query ?? {}))
    if (value !== null && value !== undefined && value !== '') url.searchParams.set(key, String(value))
  if (options.token && !options.role) throw new TypeError('Missing auth role')
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (options.token) headers.Authorization = 'Bearer ' + options.token
  const expire = (options.role === 'user' || options.role === 'player') && options.token ? sessionGuard?.(options.role,options.token) : undefined
  const multipart = options.body instanceof FormData
  if (options.body && !multipart) headers['Content-Type'] = 'application/json'
  const controller = new AbortController()
  const abort = () => controller.abort()
  if (options.signal?.aborted) abort()
  else options.signal?.addEventListener('abort', abort, { once: true })
  const timeout = setTimeout(abort, 20000)
  try {
    const response = await fetch(url, {
      method: options.method ?? 'GET', headers, credentials: 'same-origin',
      cache: 'no-store', redirect: 'error', signal: controller.signal,
      body: options.body ? multipart ? options.body as FormData : JSON.stringify(options.body) : undefined,
    })
    if (response.status === 401 && !options.signal?.aborted) expire?.()
    if (!response.headers.get('content-type')?.includes('application/json'))
      throw new ApiError(response.status, '服务暂不可用，请稍后重试')
    const result = await response.json() as Envelope<T>
    if (response.ok && result.code === 401 && !options.signal?.aborted) expire?.()
    if(!options.signal?.aborted && response.status===503 && result.code===503 && result.maintenance===true)
      window.dispatchEvent(new Event(maintenanceEvent))
    if (!response.ok || result.code !== 200)
      throw new ApiError(response.ok ? result.code : response.status, result.msg || '请求失败')
    return result.data as T
  } catch (error) {
    if (error instanceof ApiError || options.signal?.aborted) throw error
    throw new ApiError(0, '网络连接异常，请重试')
  } finally {
    clearTimeout(timeout)
    options.signal?.removeEventListener('abort', abort)
  }
}

export function positiveId(value: string | number): string {
  const normalized = String(value)
  if (!/^[1-9][0-9]{0,18}$/.test(normalized)) throw new TypeError('无效编号')
  return normalized
}
