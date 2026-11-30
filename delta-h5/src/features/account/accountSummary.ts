import { request } from '../../integrations/http'
type Money=string|number
export type Membership={enabled:boolean;tier?:{name:string;discountRate?:Money;minSpend?:Money};nextTier?:{name:string};netSpend?:Money;nextThreshold?:Money}
export const membership=(token:string,signal:AbortSignal)=>request<Membership>('/user/membership',{role:'user',token,signal})
export const playerApplication=(token:string,signal:AbortSignal)=>request<{registered:boolean;status?:string}>('/player/apply/status',{role:'user',token,signal})
