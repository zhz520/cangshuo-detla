import type { Order } from '../../../../contracts/api-types'
import { positiveId, request } from '../../integrations/http'
import type { PurchaseRules } from '../catalog/purchaseRules'

export interface FormField {
  id: number | string
  fieldLabel: string
  fieldType: string
  options?: string
  placeholder?: string
  required?: number
}
// 报价是服务端计算的当前购买方案快照，包含规格、数量、选人、优惠及适用的秒杀时限。
export interface SelectedAddon {
  id: number | string
  name: string
  price: number | string
}
export interface Quote {
  productId: number | string
  productName: string
  skuId?: number | string
  skuName?: string
  quantity?: number
  unitPrice?: number | string
  flashSale?: boolean
  flashActivityId?: number | string
  flashEndsAtMs?: number
  serverNow?: number
  amount: number | string
  designatedPlayerId?: number | string
  playerLevelId?: number | string
  playerLevelName?: string
  baseAmount?: number | string
  addons?: SelectedAddon[]
  addonAmount?: number | string
  priceIncreaseRate?: number | string
  memberTier?: string
  couponName?: string
  priceIncreaseAmount?: number | string
  memberDiscountAmount?: number | string
  couponDiscountAmount?: number | string
}
export interface Coupon { id: number | string; name: string; status: string; expires_at?: string }
export interface PurchasePolicy {
  product_detail_media?: string
  order_purchase_enabled?: string
  order_contact_purchase_enabled?: string
  order_guest_checkout_enabled?: string
  order_cooperation_enabled?: string
  identity_prompt_mode?: string
  coupon_issue_enabled?: string
  coupon_redeem_enabled?: string
  wx_pay_enabled?: string
  wx_pay_official_enabled?: string
  wx_pay_h5_enabled?: string
  customer_service_mode?: string
  customer_service_external_url?: string
}
export const getPurchasePolicy = (signal?: AbortSignal) => request<PurchasePolicy>('/system/config/site', { signal })
export const getCheckoutProduct = (id: string, signal: AbortSignal) =>
  request<PurchaseRules & { categoryId?: string | number; coverImage?: string; name?: string }>('/product/' + positiveId(id), { signal })
export const getFormFields = (categoryId: string | number, signal: AbortSignal) =>
  request<FormField[]>('/product/category/' + positiveId(categoryId) + '/form-fields', { signal })
export const getCheckoutCoupons = (token: string, signal: AbortSignal) =>
  request<Coupon[]>('/user/coupons/mine', { role: 'user', token, signal })
export type PlayerSelection={ designatedPlayerId?:string; playerLevelId?:string }
export type SelectablePlayer={id:number|string;nickname?:string;levelName?:string;priceIncreaseRate?:number;completedOrders?:number;activeOrders?:number;isOnline?:number}
export type PlayerLevel={id:number|string;name:string;priceIncreaseRate?:number}
export type SavedForm={id:number|string;label?:string;savedFields?:unknown}
export const getCheckoutLevels = (signal: AbortSignal) => request<PlayerLevel[]>('/app/players/categories',{signal})
export const getCheckoutPlayers = (token:string,keyword:string,pageNum:number,signal:AbortSignal) =>
  request<{players:{records:SelectablePlayer[];pages:number|string};maxConcurrent:number}>('/order/available-players',
    {role:'user',token,query:{keyword,pageNum,pageSize:12},signal})
export const getSavedForms = (categoryId:string|number,token:string,signal:AbortSignal) =>
  request<SavedForm[]>('/user/game-info/list/'+positiveId(categoryId),{role:'user',token,signal})
export const saveForm = (categoryId:string, label:string, savedFields:Record<string,string>,token:string,signal:AbortSignal) =>
  request('/user/game-info/dynamic',{role:'user',token,method:'POST',signal,body:{categoryId:positiveId(categoryId),label,savedFields}})
export const getQuote = (
  productId: string,
  couponId: string,
  token: string,
  signal: AbortSignal,
  selection: PlayerSelection = {},
  skuId = '',
  quantity = 1,
  addonIds: string[] = [],
) =>
  request<Quote>('/order/quote', {
    query: {
      productId: positiveId(productId),
      couponId: couponId ? positiveId(couponId) : undefined,
      ...selection,
      quantity,
      skuId: skuId ? positiveId(skuId) : undefined,
      addonIds: addonIds.length ? addonIds.map(positiveId).join(',') : undefined,
    },
    role: 'user',
    token,
    signal,
  })
export const createOrder = (
  token: string,
  body: PlayerSelection & {
    productId: string
    amount: string
    extraFields: Record<string, string>
    couponId?: string
    specInfo?: string
    skuId?: string
    flashActivityId?: string
    quantity: number
    noticeRevision?: string
    addonIds?: string[]
    preferredTime?: string
  },
) =>
  request<Order>('/order', { method: 'POST', role: 'user', token, body })

export interface BatchQuoteLineInput {
  productId: string
  skuId?: string
  quantity: number
  addonIds?: string[]
  designatedPlayerId?: string
  playerLevelId?: string
}

export interface BatchQuoteResult {
  items: Quote[]
  totalAmount: number | string
  totalQuantity: number
}

export interface BatchCreateLineInput extends BatchQuoteLineInput {
  specInfo?: string
  noticeRevision?: string
  expectedAmount: string
  extraFields?: Record<string, string>
}

export interface OrderBatchDetail {
  batchNo: string
  totalAmount: number | string
  itemCount: number
  status: string
  payMethod?: string
  payDeadline?: string
  paidAt?: string
  createdAt?: string
  orders: Order[]
}

export const getBatchQuote = (token: string, items: BatchQuoteLineInput[], signal?: AbortSignal) =>
  request<BatchQuoteResult>('/order/batch/quote', { method: 'POST', role: 'user', token, signal, body: { items } })

export const createOrderBatch = (
  token: string,
  body: { items: BatchCreateLineInput[]; expectedTotalAmount: string; preferredTime?: string; remark?: string },
) => request<OrderBatchDetail>('/order/batch', { method: 'POST', role: 'user', token, body })

export const getOrderBatch = (batchNo: string, token: string, signal?: AbortSignal) =>
  request<OrderBatchDetail>('/order/batch/' + encodeURIComponent(batchNo), { role: 'user', token, signal })

export const payOrderBatchByBalance = (batchNo: string, token: string) =>
  request<{ batchNo: string; paidCount: number; totalAmount: number | string }>(
    '/pay/batch/' + encodeURIComponent(batchNo) + '/balance',
    { method: 'POST', role: 'user', token },
  )

export function money(value: number | string) {
  const raw = String(value)
  if (!/^(?:0|[1-9]\d{0,6})(?:\.\d{1,2})?$/.test(raw)) throw new Error('服务端返回的订单金额无效')
  const [whole, cents = ''] = raw.split('.')
  return whole + '.' + cents.padEnd(2, '0')
}
export function contactURL(policy?: PurchasePolicy) {
  if (policy?.customer_service_mode !== 'external') return
  try {
    const raw = policy.customer_service_external_url
    if (!raw || !/^https:\/\//i.test(raw) || /[\s\\#]/.test(raw)) return
    const url = new URL(raw)
    if (url.protocol === 'https:' && !url.username && !url.password) return url.href
  } catch { /* no configured external service link */ }
}
export function hydrateForm(fields:FormField[],source:unknown) {
  if(typeof source==='string'){try {source=JSON.parse(source)} catch {source=null}}
  const result:Record<string,string>=Object.create(null)
  if(!source || typeof source!=='object' || Array.isArray(source)) return result
  for(const field of fields) {
    if(!Object.hasOwn(source,field.fieldLabel))continue
    const value=(source as Record<string,unknown>)[field.fieldLabel]
    if(typeof value==='string' && value.length<=500 && (field.fieldType!=='SELECT' || fieldOptions(field).includes(value)))
      result[String(field.id)]=value
  }
  return result
}
export const fieldOptions = (field: FormField) => (field.options ?? '').split(',').map(s => s.trim()).filter(Boolean)
