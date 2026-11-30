import type { SitePayment } from './api'
import { inWechat } from '../account/wechat'
export type Channel = 'official' | 'qr' | 'h5'
export function paymentChannel(config: SitePayment, ua: string): Channel | undefined {
  if (config.wx_pay_enabled !== 'true') return
  const mobile = /Android|iPhone|iPad|iPod|Mobile/i.test(ua)
  if (config.wx_pay_official_enabled === 'true') return mobile && inWechat(ua) ? 'official' : 'qr'
  if (config.wx_pay_h5_enabled === 'true' && mobile && !inWechat(ua)) return 'h5'
}
export function mobileH5Url(raw: string, returnTo: URL): string {
  const url = new URL(raw)
  if (url.origin !== 'https://wx.tenpay.com' || url.username || url.password || url.hash)
    throw new Error('微信支付地址无效')
  url.searchParams.set('redirect_url', returnTo.href)
  return url.href
}
export function isPaidOrder(status?: string): boolean {
  return ['PAID','ASSIGNED','ACCEPTED','IN_PROGRESS','COMPLETED','CONFIRMED','REVIEWED','SETTLED'].includes(status ?? '')
}
