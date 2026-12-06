import { positiveId,request } from '../../integrations/http'
import { money } from './checkout'

type Money=number|string
export type RewardRole='user'|'player'
export type RewardPayMethod='BALANCE'|'WECHAT'
export type Receipt={id:string|number;orderId:string|number;orderNo:string;rewardNo:string;amount:Money;fee:Money;income:Money;feePercent:Money;remark?:string;status:string;paymentMethod?:string;createdAt?:string}
export type RewardOptions={eligible:boolean;reason?:string;minAmount:Money;maxAmount:Money;balance:Money;feePercent:Money;paymentMethods?:string[];wechatPayEnabled?:boolean;reward?:Receipt|null}
type RewardPage={records:Receipt[];total:number;size:number;current:number}
const path=(id:string)=>'/order/'+positiveId(id)+'/reward'
export const options=(id:string,token:string,signal:AbortSignal)=>request<RewardOptions>(path(id),{role:'user',token,signal})
export const playerReceipt=(id:string,token:string,signal:AbortSignal)=>request<Receipt|null>('/player/orders/'+positiveId(id)+'/reward',{role:'player',token,signal})
export const receipts=(role:RewardRole,token:string,pageNum:number,signal:AbortSignal)=>request<RewardPage>('/'+role+'/rewards',{role,token,signal,query:{pageNum,pageSize:10}})
export const sendReward=(id:string,token:string,body:RewardIntent,signal:AbortSignal)=>request<Receipt>(path(id),{role:'user',token,signal,body,method:'POST'})
export const startWechatOfficialReward=(id:string,token:string,body:RewardIntent,signal:AbortSignal)=>request<{authorizeUrl:string;paymentNo:string}>(path(id)+'/wechat/official',{role:'user',token,signal,body,method:'POST'})
export const startWechatH5Reward=(id:string,token:string,body:RewardIntent,signal:AbortSignal)=>request<{h5Url:string;paymentNo:string}>(path(id)+'/wechat/h5',{role:'user',token,signal,body,method:'POST'})
export type RewardIntent={amount:string;remark:string;requestId:string}
export const quickNotes=['配合默契','指挥很稳','感谢陪伴']
const gifts=[{name:'鲜花',value:6},{name:'喝杯奶茶',value:18},{name:'加鸡腿',value:30}]
export const giftOptions=(rule:RewardOptions)=>gifts.filter(g=>checkAmount(String(g.value),rule,'WECHAT')!=='range')
export function allowedMethods(rule?:RewardOptions):RewardPayMethod[] {
  const raw = Array.isArray(rule?.paymentMethods) && rule.paymentMethods.length ? rule.paymentMethods : ['BALANCE']
  const list: RewardPayMethod[] = []
  if (raw.includes('BALANCE')) list.push('BALANCE')
  if (raw.includes('WECHAT') && rule?.wechatPayEnabled !== false) list.push('WECHAT')
  return list.length ? list : ['BALANCE']
}
export function checkAmount(raw:string,rule:RewardOptions,method:RewardPayMethod='BALANCE'):'range'|'balance'|'ok' {
  try{
    const n=Number(money(raw)),lo=Number(money(rule.minAmount)),hi=Number(money(rule.maxAmount))
    if(n<=0||n<lo||n>hi)return 'range'
    if(method==='WECHAT')return 'ok'
    return n<=Number(money(rule.balance))?'ok':'balance'
  }catch{return 'range'}
}
// Store only an opaque key and fingerprint, never the credential, amount or message.
// The same tab can re-confirm the identical payload even after reloading the page.
export async function rewardIntent(id:string,token:string,raw:string,note:string):Promise<RewardIntent>{
  const amount=money(raw),remark=note.trim()
  const digest=async(parts:string[])=>Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(JSON.stringify(parts)))),x=>x.toString(16).padStart(2,'0')).join('')
  const key='delta-h5:reward:'+await digest([location.host,'user',token,positiveId(id)])
  const fingerprint=await digest([key,amount,remark])
  const requestId='reward-'+crypto.randomUUID()
  try{
    const cached=sessionStorage.getItem(key)?.split(':')
    if(cached?.[0]===fingerprint && /^reward-[0-9a-f-]{36}$/.test(cached[1]??''))return {amount,remark,requestId:cached[1]!}
    sessionStorage.setItem(key,fingerprint+':'+requestId)
  }catch{/* In private mode the active form still retains the original intent. */}
  return {amount,remark,requestId}
}
export const rewardStatus=(status:string)=>({PAID:'已到账',REVERSAL_PENDING:'冲正处理中',REVERSAL_REFUNDING:'原路退款中',REVERSAL_REFUND_FAILED:'退款待核查',REVERSED:'已冲正退款'}[status]||'状态待核对')
export const rewardPayMethodLabel=(method?:string)=>!method||method.toUpperCase()==='BALANCE'?'余额打赏':'微信打赏'
