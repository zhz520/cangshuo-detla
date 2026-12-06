// 用户钱包读取与充值发起分开；真实入账状态以服务端钱包和流水为准。
import { request } from '../../integrations/http'

export interface Transaction {
  id: number | string
  type: string
  amount: number | string
  createdAt?: string
  remark?: string
  balanceAfter?: number | string
}
export interface RechargePackage {
  id: string
  name?: string
  amount: number | string
  bonus: number | string
  enabled?: boolean
  effectPreset?: string
  badgeText?: string
  subtitle?: string
  customCss?: string
}
const auth = (token: string) => ({ role: 'user' as const, token })
export const wallet = (token: string, signal: AbortSignal) =>
  request<{ balance: number | string }>('/user/wallet', { ...auth(token), signal })
export const ledger = (token: string, pageNum: number, signal: AbortSignal) =>
  request<{ records: Transaction[]; pages: number | string }>('/pay/transactions', {
    ...auth(token), signal, query: { pageNum, pageSize:20 },
  })
export const packages = (signal: AbortSignal) =>
  request<RechargePackage[]>('/system/recharge-packages', { signal })

function packagePath(id: string) {
  if (!/^[A-Za-z0-9_-]{1,100}$/.test(id)) throw new Error('充值套餐编号无效，请联系客服')
  return id
}
export const rechargeOfficial = (token: string, id: string) =>
  request<{ authorizeUrl: string; paymentNo: string }>('/pay/recharge/official/' + packagePath(id), { ...auth(token), method: 'POST' })
export const rechargeH5 = (token: string, id: string) =>
  request<{ h5Url: string; paymentNo: string }>('/pay/recharge/h5/' + packagePath(id), { ...auth(token), method:'POST' })

export const availablePackages = (rows: RechargePackage[]) =>
  rows.filter(row => /^[A-Za-z0-9_-]{1,100}$/.test(row.id) && row.enabled !== false)
