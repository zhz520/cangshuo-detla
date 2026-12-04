// 会话接口沿用当前角色凭据；会话 ID 不替代后端的聊天成员校验。
import type { CustomerMembershipBadge } from '../../components/membership/customerMembership'
import type { PublicUserIdentity } from '../../shared/publicUser'
import { positiveId, request } from '../../integrations/http'

export interface Conversation extends Omit<PublicUserIdentity, 'userId'> {
  id: number | string
  targetName?: string
  targetUserId?: number | string | null
  avatar?: string
  lastMessage?: string
  lastMessageAt?: string
  unreadCount?: number
  status?: string
  targetType?: string
  targetId?: number | string
  rating?: number
}
export function chatTargetType(room:Conversation|undefined){
  return room?.targetType || ({1:'USER',2:'PLAYER',3:'CS'} as Record<number,string>)[Math.floor(Number(room?.targetId)/1_000_000_000)]
}
export function chatPublicUser(room: Conversation | undefined): PublicUserIdentity | undefined {
  if (room && chatTargetType(room) === 'USER') {
    // USER and GUEST share the encoded targetId range; only use the public projection.
    return { userId: room.targetUserId, anonymous: room.anonymous, isGuest: room.isGuest }
  }
}
export interface Message {
  id: number | string
  type: string
  content: string
  senderType: string
  customerMembership?: CustomerMembershipBadge
  createdAt?: string
}
type MessagePage = { records: Message[]; pages: number | string }
export type ChatActor='user'|'player'
const auth = (token: string,role:ChatActor) => ({ role, token })
const chatRole = (role:ChatActor)=>role==='player'?'PLAYER':'USER'
export const getConversations = (token: string, signal: AbortSignal, role:ChatActor='user') =>
  request<Conversation[]>('/common/chat/session/list', { ...auth(token,role), query: { chatRole:chatRole(role) }, signal })
export const getConversation = (id: string, token: string, signal: AbortSignal, role:ChatActor='user') =>
  request<Conversation>('/common/chat/session/' + positiveId(id), { ...auth(token,role), query: { chatRole:chatRole(role) }, signal })
export const getMessages = (id: string, pageNum: number, token: string, signal: AbortSignal, role:ChatActor='user') =>
  request<MessagePage>('/common/chat/message/list', {
    ...auth(token,role), query: { sessionId: positiveId(id), chatRole:chatRole(role), pageNum, pageSize: 20 }, signal,
  })
export const getOrderConversation = (id: string, token: string, signal: AbortSignal, role:ChatActor) =>
  request<Conversation>('/common/chat/session/by-order/' + positiveId(id), { ...auth(token,role), query:{ chatRole:chatRole(role) }, signal })
export const getCustomerService = (token: string, signal: AbortSignal, subject:{productId?:string;orderId?:string}={}) =>
  request<Conversation>('/common/chat/session/cs',{ ...auth(token,'user'), method:'POST', query:subject, signal })
export const sendMessage = (id:string, type:'TEXT'|'IMAGE'|'PRODUCT'|'ORDER', content:string, token:string, role:ChatActor, signal:AbortSignal) =>
  request('/common/chat/message/send',{ ...auth(token,role),method:'POST',query:{chatRole:chatRole(role)},
    body:{sessionId:positiveId(id),type,content},signal })
export const endConversation = (id:string,token:string,role:ChatActor,signal:AbortSignal) =>
  request('/common/chat/session/'+positiveId(id)+'/close',{...auth(token,role),method:'POST',query:{chatRole:chatRole(role)},signal})
export const rateConversation = (id:string,rating:number,comment:string,token:string,signal:AbortSignal) =>
  request('/common/chat/session/'+positiveId(id)+'/rate',{...auth(token,'user'),method:'POST',query:{chatRole:'USER'},body:{rating,comment},signal})
export const remindBySms = (id:string,reminderCode:string,token:string,role:ChatActor,signal:AbortSignal) =>
  request('/common/chat/sms-reminder',{...auth(token,role),method:'POST',query:{chatRole:chatRole(role)},
    body:{sessionId:positiveId(id),reminderCode},signal})
export const markRead = (id: string, token: string, signal: AbortSignal, role:ChatActor='user') =>
  request<number>('/common/chat/message/read', {
    ...auth(token,role), method: 'POST', query: { sessionId: positiveId(id), chatRole:chatRole(role) }, signal,
  })
