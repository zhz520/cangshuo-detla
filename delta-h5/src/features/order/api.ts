// 订单读写显式传用户或游客角色；角色选择不改变后端对订单归属的校验。
import type { Order, PageOrder } from '../../../../contracts/api-types'
import { positiveId, request } from '../../integrations/http'
import type { CustomerRole } from '../../integrations/session'
import type { PublicUserIdentity } from '../../shared/publicUser'
export type CustomerOrder = Order & { playerUserId?: PublicUserIdentity['userId'] }
export type SitePayment = {
  wx_pay_enabled?: string
  wx_pay_official_enabled?: string
  wx_pay_h5_enabled?: string
}
export const getOrder = (id: string, token: string, signal?: AbortSignal, role: CustomerRole='user') =>
  request<CustomerOrder>('/order/' + positiveId(id), { role, token, signal })
export const getSitePayment = () => request<SitePayment>('/system/config/site')
export const getOrderList = (pageNum: number, token: string, signal?: AbortSignal, role: CustomerRole='user',status?:string) =>
  request<Omit<PageOrder, 'records'> & { records?: CustomerOrder[] }>('/order/my', { role, token, signal, query:{ pageNum, pageSize:20, status } })
export const getWallet = (token: string) => request<{balance?: number|string}>('/user/wallet', { role: 'user', token })
export const balancePay = (id: string, token: string) =>
  request<unknown>('/pay/balance/' + positiveId(id), { method: 'POST', role:'user', token, body:{} })
export const startOfficialPayment = (id: string, token: string, role: CustomerRole='user') =>
  request<{ authorizeUrl: string }>('/pay/wx/official/' + positiveId(id), { method: 'POST', role, token, body: {} })
export const startMobileH5Payment = (id: string, token: string, role: CustomerRole='user') =>
  request<{ h5Url: string }>('/pay/h5/' + positiveId(id), { method: 'POST', role, token, body: {} })
