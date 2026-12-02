import { positiveId,request } from '../../integrations/http'
import { imageUpload } from '../../shared/imageUpload'
import type { CustomerRole } from '../../integrations/session'
type Id=number|string
const auth=(token:string,role:CustomerRole='user')=>({role,token})
const order=(id:Id)=>'/order/'+positiveId(id)
const complaint='/order/complaint'
export type Refund={id:Id;amount?:number|string;status:string;reason?:string;publicNote?:string;canCancel?:boolean;refundNo?:string;createdAt?:string;updatedAt?:string}
export type Timeline={id:Id;type:string;content?:string;images?:string;createdAt?:string}
export type Complaint={id:Id;orderId:Id;type:string;content:string;status:string;expectedResult?:string;refundAmount?:number|string;playerPenalty?:string;resolvedAt?:string;appealResult?:string;appealResolvedAt?:string;result?:string;resultReason?:string|null;appealReason?:string;createdAt?:string}
export type Evidence={token?:string;kind?:string}
export type ComplaintDetail={complaint:Complaint;attachments?:Evidence[];appealAttachments?:Evidence[]}
export const orderAction=(token:string,id:Id,action:'cancel'|'confirm'|'replace'|'refunds',reason?:string,role:CustomerRole='user')=>
  request<void>(order(id)+'/'+action,{...auth(token,role),method:'POST',body:reason?{reason}:{}})
export const orderRefunds=(token:string,id:Id,signal:AbortSignal,role:CustomerRole='user')=>request<Refund[]>(order(id)+'/refunds',{...auth(token,role),signal})
export const cancelRefund=(token:string,refundId:Id,role:CustomerRole)=>
  request<Refund>('/refund/'+positiveId(refundId)+'/cancel',{...auth(token,role),method:'POST'})
export const orderTimeline=(token:string,id:Id,signal:AbortSignal,role:CustomerRole='user')=>request<Timeline[]>(order(id)+'/progress',{...auth(token,role),signal})
export const complaints=(token:string,pageNum:number,signal:AbortSignal,role:CustomerRole='user')=>request<{records:Complaint[];pages:number|string}>(complaint+'/my',{
  ...auth(token,role),signal,query:{pageNum,pageSize:20},
})
export const complaintDetail=(token:string,id:Id,signal:AbortSignal,role:CustomerRole='user')=>request<ComplaintDetail>(complaint+'/'+positiveId(id),{...auth(token,role),signal})
export const createComplaint=(token:string,body:{orderId:Id;type:string;content:string;expectedResult:string|null;attachmentIds:string[]},role:CustomerRole='user')=>
  request<void>(complaint,{...auth(token,role),method:'POST',body:{...body,orderId:positiveId(body.orderId)}})
export const appealComplaint=(token:string,id:Id,appealReason:string,attachmentIds:string[],role:CustomerRole='user')=>
  request<void>(complaint+'/'+positiveId(id)+'/appeal',{...auth(token,role),method:'POST',body:{appealReason,attachmentIds}})
export async function uploadEvidence(token:string,orderId:Id,file:File,role:CustomerRole='user'){
  const value=await request<string>(complaint+'/attachment',{...auth(token,role),method:'POST',query:{orderId:positiveId(orderId)},body:imageUpload(file)})
  if(!safeEvidence(value))throw new Error('没有取得私有附件凭据')
  return value
}
function safeEvidence(value?:string):value is string {return typeof value==='string'&&/^ca1\.[A-Za-z0-9_-]{1,2044}$/.test(value)}
export async function readEvidence(token:string,evidence:Evidence,signal:AbortSignal) {
  if(!token||!safeEvidence(evidence.token)||evidence.kind==='UNAVAILABLE')throw new Error('附件不可预览')
  const response=await fetch('/api'+complaint+'/attachment/'+evidence.token,{
    credentials:'same-origin',redirect:'error',cache:'no-store',referrerPolicy:'no-referrer',
    headers:{Authorization:'Bearer '+token,Accept:'image/jpeg,image/png,image/webp'},signal,
  })
  if(!response.ok||!/^image\/(jpeg|png|webp)(;|$)/i.test(response.headers.get('content-type')??''))throw new Error('附件不可预览')
  const blob=await response.blob()
  if(!blob.size||blob.size>8*1024*1024)throw new Error('附件不可预览')
  return URL.createObjectURL(blob)
}
// CONFIRMED/REVIEWED also require a pending settlement window, checked by Java on submit.
export const mayComplain=(status?:string)=>['IN_PROGRESS','COMPLETED','CONFIRMED','REVIEWED'].includes(status??'')
export const refundLabels:Record<string,string>={REQUESTED:'待审批',CS_REVIEWING:'客服核验中',CS_REVIEWED:'待审批决定',
  ADMIN_APPROVED:'已批准',PROCESSING:'退款处理中',REFUNDED:'退款成功',FAILED:'退款失败',ADMIN_REJECTED:'已驳回',REJECTED:'已拒绝',CANCELLED:'已撤销'}
