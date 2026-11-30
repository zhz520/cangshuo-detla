import { request } from '../../integrations/http'
import { imageUpload } from '../../shared/imageUpload'
const auth=(token:string)=>({role:'user' as const,token})
export type IdentityStatus={available:boolean;reason?:string;status:string;realName?:string;idNumberMasked?:string;reviewNote?:string;autoAvailable?:boolean;autoReason?:string;hasFrontImage?:boolean;hasBackImage?:boolean}
export const identity=(token:string,signal:AbortSignal)=>request<IdentityStatus>('/user/identity/status',{...auth(token),signal})
export const identityImage=(token:string,side:'front'|'back',file:File)=>request<{uploaded:boolean}>('/user/identity/image',{
  ...auth(token),method:'POST',query:{side},body:imageUpload(file),
})
export const submitIdentity=(token:string,auto:boolean,realName:string,idNumber:string)=>request<unknown>(
  auto?'/user/identity/auto-verify':'/user/identity/submit',{...auth(token),method:'POST',body:{realName,idNumber,privacyAccepted:true}})
export function validId(raw:string){
  const id=raw.trim().toUpperCase()
  if(!/^[1-9]\d{16}[0-9X]$/.test(id))return false
  const weights=[7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2]
  return id[17]==='10X98765432'[[...id.slice(0,17)].reduce((sum,d,i)=>sum+Number(d)*weights[i]! ,0)%11]
}
