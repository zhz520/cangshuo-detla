import { request } from '../../integrations/http'
type Money=string|number
export type MembershipTier = {
  code?:string; name:string; minSpend?:Money; discountRate?:Money
  rank?:number; iconKey?:string; iconUrl?:string; iconSize?:number
}
export type Membership = {
  enabled:boolean; tier?:MembershipTier | null; nextTier?:MembershipTier | null
  netSpend?:Money; nextThreshold?:Money | null; tiers?:MembershipTier[]
}
export const membership=(token:string,signal:AbortSignal)=>request<Membership>('/user/membership',{role:'user',token,signal})
export const playerApplication=(token:string,signal:AbortSignal)=>request<{registered:boolean;status?:string}>('/player/apply/status',{role:'user',token,signal})
