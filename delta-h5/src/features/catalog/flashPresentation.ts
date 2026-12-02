import type { HomeFlashSale } from './api'
import { flashWindowState, type FlashState } from './flashWindow'
import { displayPrice } from '../../shared/displayPrice'

export type FlashRow = HomeFlashSale & {state: FlashState}
export function saleRows(items: HomeFlashSale[], now: number): FlashRow[] {
  if (!Number.isFinite(now) || now <= 0 || !Array.isArray(items)) return []
  return items.flatMap(item => {
    if (!item || !['LIVE','UPCOMING','SOLD_OUT'].includes(item.state)
        || !Number.isFinite(item.startsAtMs) || !Number.isFinite(item.endsAtMs)
        || item.startsAtMs >= item.endsAtMs || now >= item.endsAtMs) return []
    return [{...item, state:flashWindowState(item, now)}]
  })
}

export function countdown(until: number, now: number) {
  const seconds = Math.max(0, Math.ceil((until-now)/1000))
  return [Math.floor(seconds/3600),Math.floor(seconds/60)%60,seconds%60]
    .map(n => String(n).padStart(2,'0')).join(':')
}

export function flashPrice(price: HomeFlashSale['price'], originalPrice: HomeFlashSale['originalPrice']) {
  const current = displayPrice(price), original = displayPrice(originalPrice)
  const selling = Number(current), retail = Number(original)
  if (!current || selling <= 0 || retail <= selling) return {current}
  // Integer cents keep decimal ties stable; these values never enter checkout.
  const tenths = Math.round(Math.round(selling * 100) * 100 / Math.round(retail * 100))
  return {current, original, discount:tenths === 0 ? '低于0.1折' : tenths === 100 ? '高于9.9折' : (tenths/10) + '折'}
}

export function stockPercent(sold: number, total: number) {
  if (!Number.isSafeInteger(sold) || !Number.isSafeInteger(total) || total <= 0) return undefined
  return Math.min(100,Math.max(0,100 * sold/total))
}
