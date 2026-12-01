import type { H5LoginRequest, LoginResponse, PasswordLoginRequest, PasswordResetRequest } from '../../../../contracts/api-types'
import { positiveId, request, type Role } from '../../integrations/http'

export type Policy = { primaryMethod?: string; phoneEnabled?: boolean; passwordEnabled?: boolean; wechatEnabled?: boolean; available?: boolean; reason?: string }
export type SmsStart = { phone: string; captchaId: string; captchaCode: string }
export type SmsProof = { phone: string; requestId: string; code: string }
export type TicketResult = LoginResponse & { bindTicket?: string; confirmationTicket?: string }
export type BindingStatus = {
  licensed?: boolean; enabled?: boolean; bound?: boolean; templateReady?: boolean
  accountName?: string; appId?: string; senderStatus?: string; role?: string
  readyScenarios?: string[]; missingTemplateGroups?: string[]
}
const base = '/user/auth'
const post = <T>(path: string, body: object) => request<T>(base + path, { method: 'POST', body })
export const getPolicy = () => request<Policy>(base + '/login-policy')
export const getCaptcha = () => request<{ captchaId: string; image: string }>(base + '/captcha')
export const sendLoginCode = (body: SmsStart) => post<{ requestId: string; retryAfter?: number }>('/sms-code', body)
export const phoneLogin = (body: H5LoginRequest) => post<LoginResponse>('/h5-login', body)
export const passwordLogin = (body: PasswordLoginRequest) => post<LoginResponse>('/password-login', body)
export const sendResetCode = (body: SmsStart) => post<{ requestId: string; retryAfter?: number }>('/reset-code', body)
export const resetPassword = (body: PasswordResetRequest) => post<void>('/reset-password', body)
export const startWechatLogin = (returnTo: string, invite?: string) =>
  request<{ authorizeUrl: string }>(base + '/wechat/start', { query: { returnTo, invite } })
export const exchangeWechatTicket = (ticket: string) => post<TicketResult>('/wechat/exchange', { ticket })
const userAuth = (token?: string) => token ? { role: 'user' as const, token } : {}
export type Profile = { id:number|string; uid?:string; nickname?:string; avatar?:string; phone?:string }
export const getProfile = (token:string,signal?:AbortSignal) => request<Profile>('/user/profile',{...userAuth(token),signal})
export type PublicUserHome = {
  id: number|string
  nickname?: string
  avatar?: string
  membership?: { code: string; name: string; rank: number; iconKey?: string; iconUrl?: string; iconSize?: number } | null
  verifiedPlayer?: boolean
  playerId?: number|string|null
  reviewCount?: number
  joinedAt?: string|null
}
export const getPublicUserHome = (id:string, signal?:AbortSignal) =>
  request<PublicUserHome>('/app/users/' + positiveId(id) + '/home', { signal })

const phoneBindingPost = <T>(suffix: string, body: object, token?: string) =>
  request<T>(base + '/wechat/phone/' + suffix, { method:'POST', body, ...userAuth(token) })
export const sendPhoneBindingCode = (ticket: string, body: SmsStart, token?: string) =>
  phoneBindingPost<{ requestId: string; retryAfter?: number }>('code', { ...body, ticket }, token)
export const completePhoneBinding = (ticket: string, body: SmsProof, token?: string) =>
  phoneBindingPost<TicketResult>('complete', { ...body, ticket }, token)
export const confirmPhoneMerge = (ticket: string, token?: string) =>
  phoneBindingPost<TicketResult>('confirm', { ticket }, token)
export type SecurityStatus = {
  phone?: string; phoneBound: boolean; wechatBound: boolean; wechatAvailable: boolean; passwordSet: boolean; passwordLoginEnabled: boolean
}
export const getAccountSecurity = (token: string, signal?: AbortSignal) =>
  request<SecurityStatus>(base + '/wechat/security', { ...userAuth(token), signal })
export const startAccountWechat = (token: string) =>
  request<{ authorizeUrl: string }>(base + '/wechat/bind/start', { method:'POST', ...userAuth(token) })
export const finishAccountWechat = (ticket: string, token: string) =>
  request<{ bindTicket?: string; maskedPhone?: string } | null>(base + '/wechat/bind/complete', {
    method:'POST', body: { ticket }, ...userAuth(token),
  })
export const unbindAccountWechat = (token: string) =>
  request<void>(base + '/wechat/bind', { method:'DELETE', ...userAuth(token) })
export const changePassword = (token: string, body: { currentPassword: string; password: string; confirmation: string }) =>
  request<LoginResponse>(base + '/account-password', { method:'PUT', body, ...userAuth(token) })
export const revokeSession = (role: Role, token: string) =>
  request<void>('/auth/logout', { method: 'POST', role, token })
const notice = '/common/wechat/binding'
export const getNoticeBinding = (role: Role, token: string) => request<BindingStatus>(notice, { role, token })
export const startNoticeBinding = (role: Role, token: string) => request<string>(notice + '/start', { method: 'POST', role, token, body: {} })
export const finishNoticeBinding = (role: Role, token: string, code: string, state: string) =>
  request<void>(notice + '/complete', { method: 'POST', role, token, body: { code, state } })
export const removeNoticeBinding = (role: Role, token: string) =>
  request<void>(notice, { method: 'DELETE', role, token })
