import type { CustomerMembershipBadge } from '../../components/membership/customerMembership'
import type { PublicUserIdentity } from '../../shared/publicUser'
import { positiveId, request, type Role } from '../../integrations/http'
export type Id = string | number
export type Page<T> = { records: T[]; pages: number | string }
export type Profile = { id: Id; nickname?: string; isOnline: number; status: string; levelName?: string; avatar?:string; balance?: string | number }
// 协同操作区分成员记录与打手账号；换人通过原成员记录关联，分成与状态按成员返回。
export type Member = { id: Id; orderId: Id; playerId: Id; orderNo?: string; nickname?: string; fromNickname?: string; toNickname?: string; status: string; replacesParticipantId?: Id; splitType?: string; splitAmount?: number|string }
export type ServiceOrder = PublicUserIdentity & {
  id: Id; orderNo?: string; productName?: string; createdAt?:string; status: string; playerId?: Id; gameAccount?: string;
  contact?: string; remark?: string; amount?: string | number; requiredPlayerCount?:number; designatedPlayerId?:Id | null; teammates?: Member[]
  specInfo?:string;extraFields?:unknown;userNickname?:string;userAvatar?:string;settleAmount?:number|string;commissionRate?:number|string
}
export type Progress = { id: Id; type: string; content?: string; images?: string; createdAt?: string }
export type Candidate = { id: Id; nickname: string; levelName?: string; activeOrders?: number }
export type Challenge = { required: boolean; captchaId?: string; image?: string; expiresIn?: number; refreshSeconds?: number }
export type Task = { kind: string; id: string; version: string; title: string; reference?: string; unread?: boolean; urgent?: boolean; customerMembership?: CustomerMembershipBadge }
const auth = (token: string, role: Role = 'player') => ({ role, token })
const read = <T>(path: string, token: string, signal: AbortSignal) => request<T>(path, { ...auth(token), signal })
function order(id: Id) { return '/player/order/' + positiveId(id) }
export const switchPlayer = (token: string) => request<{ token: string }>('/user/auth/switch-to-player', { ...auth(token,'user'), method:'POST', body:{} })
export const profile = (token: string, signal: AbortSignal) => read<Profile>('/player/profile',token,signal)
export const setOnline = (token: string, online: boolean) =>
  request<void>('/player/online-status', { ...auth(token), method:'POST', query:{ online }, body:{} })
export type PlayerHomeStats={wallet?:{totalIncome?:number|string;balance?:number|string};todayIncome?:number|string;todayCompleted?:number}
export const workOverview = (token:string,signal:AbortSignal) => read<PlayerHomeStats>('/player/home',token,signal)
export const workList = (token: string, hall: boolean, pageNum: number, signal: AbortSignal, filters:{categoryIds?:string;status?:string;pageSize?:number}={}) =>
  request<Page<ServiceOrder>>(hall ? '/player/order/hall' : '/player/work/my', { ...auth(token), signal, query:{pageNum,pageSize:filters.pageSize??20,
    categoryIds:hall?filters.categoryIds:undefined,status:hall?undefined:filters.status} })
export const workOrder = (token: string, id: Id, signal: AbortSignal) => read<ServiceOrder>('/player/work/' + positiveId(id), token, signal)
export const progress = (token: string, id: Id, signal: AbortSignal) => read<Progress[]>(order(id) + '/progress',token,signal)
export const challenge = (token: string, id: Id, deviceId: string, signal?:AbortSignal) =>
  request<Challenge>(order(id) + '/accept-challenge', { ...auth(token), query:{ deviceId },signal })
// 列举工作台可发起的履约动作；订单状态、成员归属和动作资格仍由服务端校验。
export type OrderAction = 'accept' | 'reject-assign' | 'start' | 'complete' | 'progress' | 'invite-teammate' | 'accept-invite' | 'reject-invite' | 'replace-self' | 'replace-all'
export const actOrder = (token: string, id: Id, action: OrderAction, body: object = {}) =>
  request<void>(order(id) + '/' + action, { ...auth(token), method:'POST', body })
export const actMember = (token: string, id: Id, memberId: Id, action: 'revoke' | 'remove', reason?: string) =>
  request<void>(order(id) + '/teammates/' + positiveId(memberId) + '/' + action, { ...auth(token), method:'POST', body:reason ? { reason } : {} })
export const invites = (token: string, type: 'received' | 'sent', signal: AbortSignal) =>
  request<Member[]>('/player/order/invite-list', { ...auth(token), signal, query:{ type } })
export const candidates = (token: string, id: Id, pageNum: number, keyword: string, signal: AbortSignal) =>
  request<{ players:Page<Candidate>; maxConcurrent:number; requiredLevelName?:string }>('/player/order/teammate/available', {
    ...auth(token), signal, query:{ orderId:positiveId(id), pageNum, pageSize:20, keyword },
  })
export const tasks = (role: 'user'|'player', token: string, filter: string, page: number, signal: AbortSignal, kind='') =>
  request<{ tasks:Task[]; hasMore:boolean }>('/workbench/tasks', { ...auth(token,role), signal, query:{ filter, page,kind:kind||undefined } })
export const seen = (role: 'user'|'player', token: string, task?: Task) =>
  request<void>(task ? '/workbench/read' : '/workbench/read-all', {
    ...auth(token,role), method:'POST', body:task ? [{ kind:task.kind,id:task.id,version:task.version }] : {},
  })
export const staffSite = (signal: AbortSignal) => request<{ staff_web_url?: string }>('/system/config/site', { signal })

export function staffDestination(raw: string | undefined, customerOrigin: string) {
  try {
    const url = new URL(raw?.trim() ?? '')
    if (url.protocol !== 'https:' || url.origin === customerOrigin || url.pathname !== '/' || url.username || url.password || url.search || url.hash) return ''
    return url.origin + '/h5/login?from=customer-h5'
  } catch { return '' }
}
