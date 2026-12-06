import type { H5LoginRequest, LoginResponse, PasswordLoginRequest, PasswordResetRequest } from '../../../../contracts/api-types'
import { positiveId, request, type Role } from '../../integrations/http'

export type Policy = {
  primaryMethod?: string; phoneEnabled?: boolean; passwordEnabled?: boolean
  wechatEnabled?: boolean; wechatQrEnabled?: boolean; wechatQrMode?: 'OPEN_WEB' | 'BRIDGE_QR' | 'NONE'
  available?: boolean; reason?: string
}
export type WechatQrStart = {
  mode: 'OPEN_WEB' | 'BRIDGE_QR'; authorizeUrl?: string; scanId?: string; pollSecret?: string; qrUrl?: string; expiresInSeconds?: number
}
export type WechatQrStatus = { status: 'PENDING' | 'SCANNED' | 'CONFIRMED' | 'CANCELLED' | 'EXPIRED'; ticket?: string }
export type SmsStart = { phone: string; captchaId: string; captchaCode: string }
export type SmsProof = { phone: string; requestId: string; code: string }
// 微信换票或手机号绑定不一定直接登录：待绑手机号和待确认合并各有独立票据，不能当正式凭据使用。
export type TicketResult = LoginResponse & { bindTicket?: string; confirmationTicket?: string; targetWechatBound?: boolean }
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
export const startWechatQrLogin = (returnTo: string, invite?: string) =>
  post<WechatQrStart>('/wechat/qr/start', { returnTo, invite })
export const pollWechatQrStatus = (scanId: string, pollSecret: string) =>
  request<WechatQrStatus>(base + '/wechat/qr/status', { query: { scanId, pollSecret } })
export const startWechatQrMobileAuth = (scanId: string) =>
  request<{ authorizeUrl: string }>(base + '/wechat/qr/mobile-auth', { query: { scanId } })
export const confirmWechatQrScan = (scanId: string, confirmToken: string) =>
  post<{ status: string }>('/wechat/qr/confirm', { scanId, confirmToken })
export const cancelWechatQrScan = (scanId: string, confirmToken: string) =>
  post<{ status: string }>('/wechat/qr/cancel', { scanId, confirmToken })
const userAuth = (token?: string) => token ? { role: 'user' as const, token } : {}
export type ProfileEdits = { nickname:string; avatar:string; bio:string; publicShowReviews:boolean; publicShowFollows:boolean }
export type ProfileReview = {
  id:number|string; status:'PENDING'|'APPROVED'|'REJECTED'|'CANCELLED'
  requestedNickname?:string|null; requestedAvatar?:string|null
  reviewNote?:string|null; createdAt?:string|null; reviewedAt?:string|null
}
export type Profile = Partial<ProfileEdits> & { id:number|string; uid?:string; phone?:string; profileReview?:ProfileReview|null }
export const updateProfile = (token:string, body:Partial<ProfileEdits>) =>
  request<void>('/user/profile', { role:'user', token, method:'PUT', body })
export const cancelProfileReview = (token:string) =>
  request<void>('/user/profile/review', { role:'user', token, method:'DELETE' })
export type PublicPlayerCard = {
  playerId:string; nickname:string; avatar?:string|null; onlineStatus:boolean
  levelName?:string|null; avgRating?:number|null
}
export type HomeReview = {
  id:string; rating?:number; content?:string; images?:string[]; createdAt?:string
  productId?:string|null; productName?:string|null; playerId?:string|null; playerNickname?:string|null
}
export const getProfile = (token:string,signal?:AbortSignal) => request<Profile>('/user/profile',{...userAuth(token),signal})
export type PublicUserHome = {
  id: number|string
  nickname?: string
  avatar?: string
  membership?: { code: string; name: string; rank: number; iconKey?: string; iconUrl?: string; iconSize?: number } | null
  verifiedPlayer?: boolean
  playerId?: number|string|null
  playerCard?: PublicPlayerCard|null
  bio?: string|null
  companionDays?: number
  showReviews?: boolean
  showFollows?: boolean
  followingCount?: number|null
  reviewCount?: number|null
  joinedAt?: string|null
}
export const getPublicUserHome = (id:string, signal?:AbortSignal) =>
  request<PublicUserHome>('/app/users/' + positiveId(id) + '/home', { signal })

export const homePageSize = 10
async function publicPage<T>(id:string, list:'reviews'|'follows', pageNum:number, signal:AbortSignal) {
  const { rows, total } = await request<{rows:T[];total:number}>('/app/users/' + positiveId(id) + '/' + list,
    { signal, query:{ pageNum, pageSize:homePageSize } })
  return { records:rows, pages:Math.ceil(total/homePageSize) }
}
export const getHomeReviews = (id:string, page:number, signal:AbortSignal) => publicPage<HomeReview>(id,'reviews',page,signal)
export const getHomeFollows = (id:string, page:number, signal:AbortSignal) => publicPage<PublicPlayerCard>(id,'follows',page,signal)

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
