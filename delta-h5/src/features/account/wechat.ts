import type { Role } from '../../integrations/http'

export function wechatAuthorizeUrl(value: string): string {
  const url = new URL(value)
  const validPath = url.pathname === '/connect/oauth2/authorize' || url.pathname === '/connect/qrconnect'
  if (url.origin !== 'https://open.weixin.qq.com' || !validPath || url.password || url.username)
    throw new Error('微信授权地址无效')
  return url.href
}
export function inWechat(ua: string) { return /MicroMessenger/i.test(ua) }
const phoneBinding = 'delta-h5:phone-binding'
const noticeBinding = 'delta-h5:notice-binding'
type PendingPhone = { ticket: string; returnTo: string; until: number; accountBinding?: boolean; maskedPhone?: string }
type PendingNotice = { role: Role; state: string; until: number }
function get<T extends { until: number }>(key: string): T | undefined {
  try {
    const value = JSON.parse(sessionStorage.getItem(key) ?? 'null') as T | null
    return value && value.until > Date.now() ? value : undefined
  } catch { return undefined }
}
export const getPhoneBinding = () => get<PendingPhone>(phoneBinding)
export const savePhoneBinding = (ticket: string, returnTo: string, account?: { maskedPhone?: string }) =>
  sessionStorage.setItem(phoneBinding, JSON.stringify({
    ticket, returnTo, until: Date.now() + 10 * 60_000, accountBinding: !!account, maskedPhone: account?.maskedPhone,
  }))
export const clearPhoneBinding = () => sessionStorage.removeItem(phoneBinding)
export const getNoticeAttempt = () => get<PendingNotice>(noticeBinding)
export function saveNoticeAttempt(role: Role, address: string) {
  const state = new URL(address).searchParams.get('state') ?? ''
  if (!/^[a-f0-9]{32}$/.test(state)) throw new Error('微信绑定缺少校验信息')
  sessionStorage.setItem(noticeBinding, JSON.stringify({ role, state, until: Date.now() + 5 * 60_000 }))
}
export const clearNoticeAttempt = () => sessionStorage.removeItem(noticeBinding)
