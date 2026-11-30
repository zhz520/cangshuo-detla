import { positiveId,request } from '../../integrations/http'
import { imageUpload } from '../../shared/imageUpload'
import type { Id,Page } from './api'
type Money=number|string
const auth=(token:string)=>({role:'player' as const,token})
export type Deposit={mode?:string;requiredAmount:Money;paidAmount:Money;outstandingAmount:Money;needsPayment:boolean}
export type PayoutAccount={id:Id;type:string;accountName:string;accountNo:string;qrcodeUrl?:string;isDefault?:number;identityMatched?:boolean}
export type Withdrawal={id:Id;amount:Money;status:string;createdAt?:string;reviewNote?:string;rejectReason?:string;accountTypeSnapshot?:string;accountType?:string;accountNoSnapshot?:string;accountNo?:string;accountNameSnapshot?:string;accountName?:string;processedAt?:string;proofImage?:string}
export type DepositPayment={paymentId:Id;paymentNo:string;amount:Money;eligible:boolean;blockReason?:string;paidAt?:string;refundStatus?:string}
export type Refund={id:Id;amount:Money;status:string;reason:string;reviewNote?:string;lastError?:string;refundNo?:string;createdAt?:string;completedAt?:string}
export type Earnings={
  balance:Money;pendingIncome?:Money;totalIncome?:Money;frozenAmount?:Money;rewardIncome?:Money;pendingRefundRecovery?:Money
  monthIncome?:Money;weekIncome?:Money;todayIncome?:Money;avgOrderAmount?:Money
  totalOrders?:number;monthOrders?:number;completionRate?:string|number
}
export type Ledger={id:Id;type:string;amount:Money;createdAt?:string;relatedOrderId?:Id;relatedWithdrawId?:Id;remark?:string}
export type PendingIncome={orderId:Id;orderNo?:string;productName?:string;amount:Money;releaseAt?:string}
const base='/player/withdraw'
export const earnings=(token:string,signal:AbortSignal)=>request<Earnings>('/player/earnings/summary',{...auth(token),signal})
export const earningRows=(token:string,pageNum:number,signal:AbortSignal,startDate?:string,endDate?:string)=>
  request<Page<Ledger>>('/player/earnings/detail',{...auth(token),signal,query:{pageNum,pageSize:20,startDate,endDate}})
export const pendingIncome=(token:string,signal:AbortSignal)=>request<PendingIncome[]>('/player/earnings/pending',{...auth(token),signal})
export const payoutAccounts=(token:string,signal:AbortSignal)=>request<PayoutAccount[]>('/player/account',{...auth(token),signal})
export const deposit=(token:string,signal?:AbortSignal)=>request<Deposit>(base+'/deposit-status',{...auth(token),signal})
export const withdrawal=(token:string,id:Id,signal:AbortSignal)=>request<Withdrawal>(base+'/'+positiveId(id),{...auth(token),signal})
export async function withdrawalProof(token:string,id:Id,signal:AbortSignal):Promise<Blob> {
  const unavailable='打款凭证暂不可预览，请重试或联系客服'
  if(!token)throw new Error(unavailable)
  const request=new AbortController(),cancel=()=>request.abort()
  if(signal.aborted)cancel()
  signal.addEventListener('abort',cancel,{once:true})
  const timeout=setTimeout(cancel,15000)
  try{
    const response=await fetch('/api'+base+'/'+positiveId(id)+'/proof',{
      signal:request.signal,credentials:'same-origin',redirect:'error',cache:'no-store',referrerPolicy:'no-referrer',
      headers:{Authorization:'Bearer '+token,Accept:'image/png,image/jpeg,image/gif'},
    })
    if(!response.ok||!/^image\/(png|jpeg|gif)(?:;|$)/i.test(response.headers.get('content-type')??''))throw new Error(unavailable)
    const limit=10*1024*1024
    const type=response.headers.get('content-type')!.split(';')[0],stream=response.body?.getReader()
    if(!stream||Number(response.headers.get('content-length'))>limit){await stream?.cancel();throw new Error(unavailable)}
    const parts:BlobPart[]=[]
    let size=0
    try{
      for(;;){
        const part=await stream.read()
        if(part.done)break
        size+=part.value.byteLength
        if(size>limit){await stream.cancel();throw new Error(unavailable)}
        parts.push(Uint8Array.from(part.value))
      }
    }finally{stream.releaseLock()}
    if(!size)throw new Error(unavailable)
    return new Blob(parts,{type})
  }catch(err){
    if(signal.aborted)throw err
    throw new Error(unavailable)
  }finally{
    clearTimeout(timeout)
    signal.removeEventListener('abort',cancel)
  }
}
export const withdrawHistory=(token:string,pageNum:number,signal:AbortSignal)=>request<Page<Withdrawal>>(base,{...auth(token),signal,query:{pageNum,pageSize:20}})
export const withdraw=(token:string,accountId:Id,amount:string)=>request<void>(base,{...auth(token),method:'POST',body:{accountId:positiveId(accountId),amount}})
export const depositPayment=(token:string,mode:'h5'|'official')=>request<{authorizeUrl?:string;h5Url?:string}>(mode==='h5'?'/pay/player-deposit/h5':'/pay/player-deposit/official',{
  ...auth(token),method:'POST',body:mode==='official'?{scene:'WITHDRAW'}:{},
})
export const refundContext=(token:string,signal:AbortSignal)=>request<Omit<Deposit,'needsPayment'> & {payments:DepositPayment[];history:Refund[]}>('/player/deposit/refund/context',{...auth(token),signal})
export const applyDepositRefund=(token:string,paymentId:Id,reason:string)=>request<Refund>('/player/deposit/refund',{...auth(token),method:'POST',body:{paymentId:positiveId(paymentId),reason}})
export const cancelDepositRefund=(token:string,id:Id)=>request<void>('/player/deposit/refund/'+positiveId(id)+'/cancel',{...auth(token),method:'POST',body:{}})
export const savePayout=(token:string,account:Omit<PayoutAccount,'id'> & {id?:Id})=>request<void>('/player/account',{
  ...auth(token),method:account.id?'PUT':'POST',body:account,
})
export const dropPayout=(token:string,id:Id)=>request<void>('/player/account/'+positiveId(id),{...auth(token),method:'DELETE'})
export const uploadPlayerImage=(token:string,file:File)=>request<string>('/common/file/upload',{...auth(token),method:'POST',body:imageUpload(file)})
export function money(value:unknown){
  return (typeof value==='number'||(typeof value==='string'&&value.trim()!==''))&&Number.isFinite(Number(value))
    ?'¥'+Number(value).toFixed(2):'—'
}
export const statusName=(value:string)=>({PENDING:'待审核',APPROVED:'审核通过',REJECTED:'已驳回',REFUNDING:'退款中',
  REFUNDED:'已退款',COMPLETED:'已完成',SUCCESS:'已到账',FAILED:'失败',CANCELLED:'已取消'} as Record<string,string>)[value] || value
export const accountKind=(type:string)=>({ALIPAY:'支付宝',WECHAT:'微信',BANK:'银行卡'} as Record<string,string>)[type] || '收款账户'
export const accountLabel=(a:PayoutAccount)=>accountKind(a.type)+' · 尾号 '+(a.accountNo.length>4?a.accountNo.slice(-4):'****')
