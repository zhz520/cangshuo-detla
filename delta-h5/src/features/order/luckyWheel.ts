import { positiveId,request } from '../../integrations/http'

type Id = string | number
type PrizeType = 'COUPON' | 'PHYSICAL' | 'NONE'
type PrizeStatus = 'PENDING' | 'FULFILLED'
export type WheelPrize = { id:Id; name:string; icon?:string|null; type:PrizeType }
export type WheelResult = { prizeId:Id; prizeName:string; type:PrizeType; status:PrizeStatus; recordId:Id }
export type OrderWheel = {
  activityId:Id|null; activityName:string; rules?:string|null; availableChances:number;
  prizes:WheelPrize[]; result?:WheelResult|null
}
export type WheelRecord = WheelResult & { orderId:Id; activityId:Id; prizeIcon?:string|null; createdAt?:string }
const path = (id:string) => '/user/lucky-wheel/orders/' + positiveId(id)
export const getOrderWheel = (id:string,token:string,signal:AbortSignal) =>
  request<OrderWheel>(path(id),{role:'user',token,signal})
// Backend idempotency is the order's single chance, not a client-computed amount or random seed.
export const drawOrderWheel = (id:string,token:string,signal:AbortSignal) =>
  request<WheelResult>(path(id)+'/draw',{method:'POST',role:'user',token,signal})
export const wheelPageSize = 30
export const getWheelRecords = (token:string,signal:AbortSignal,beforeId?:string) =>
  request<WheelRecord[]>('/user/lucky-wheel/records',
    {role:'user',token,signal,query:{ size:wheelPageSize,beforeId }})

export function wheelResultLabel(result:WheelResult) {
  if (result.type === 'NONE') return '未中奖'
  if (result.type === 'COUPON') return result.status==='FULFILLED' ? '优惠券已发放' : '待发放'
  return result.status==='FULFILLED' ? '已核销' : '待核销'
}
export const canShowWheel = (status?:string) =>
  ['PAID','ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED',
    'CONFIRMED','REVIEWED','SETTLED','ARBITRATED','REFUNDED'].includes(status ?? '')

export function wheelRotation(prizes:readonly WheelPrize[],prizeId:Id) {
  const index=prizes.findIndex(p=>String(p.id)===String(prizeId))
  // When the published prize set changed, show the receipt without pointing at the wrong prize.
  if (index<0)return
  return 1080 + (360 - (index + 0.5)*360/prizes.length)
}
