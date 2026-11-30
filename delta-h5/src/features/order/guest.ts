import { request } from '../../integrations/http'
export type GuestProof={phone:string;lookupCode:string}
export type GuestResponse={token:string;orderId:number|string}
export function validGuest(proof:GuestProof){return /^1\d{10}$/.test(proof.phone)&&/^[A-Za-z0-9]{6,12}$/.test(proof.lookupCode)}
export const lookupGuest=(proof:GuestProof)=>request<GuestResponse>('/guest/lookup',{method:'POST',body:proof})
export const bindGuest=(token:string,proof:GuestProof)=>request<void>('/guest/bind',{role:'user',token,method:'POST',body:proof})
export const createGuest=(proof:GuestProof,order:object)=>request<GuestResponse>('/guest/orders',{
  method:'POST',body:{...proof,privacyAccepted:true,order},
})
