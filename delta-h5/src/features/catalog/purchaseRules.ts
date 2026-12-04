export type PurchaseRules = {
  preOrderNotice?: string | null
  noticeRevision?: string | number | null
  minOrderQuantity?: number | null
  maxOrderQuantity?: number | null
  showSales?: boolean | number | null
  displaySales?: number | string | null
  priceHikeEnabled?: boolean | number | null
  currentPrice?: number | string | null
}

export const MAX_QUANTITY = 2_147_483_647
function count(value: unknown) {
  const n = typeof value === 'string' && /^\d+$/.test(value) ? Number(value) : value
  return typeof n === 'number' && Number.isSafeInteger(n) && n >= 0 ? n : undefined
}
// 下单上限同时受商品规则、库存和前端硬上限约束；库存低于起购量时区间为空。
export function quantityBounds(product?: PurchaseRules, stock?: number) {
  const min = Math.max(1, Math.min(MAX_QUANTITY, count(product?.minOrderQuantity) ?? 1))
  const limit = count(product?.maxOrderQuantity) ?? 0
  const max = Math.min(limit || MAX_QUANTITY, count(stock) ?? MAX_QUANTITY, MAX_QUANTITY)
  return { min, max, limit }
}
export type QuantityBounds = ReturnType<typeof quantityBounds>
export const inQuantityRange = (value: number, { min, max }: QuantityBounds) =>
  Number.isInteger(value) && value >= min && value <= max

export function salesToShow(product?: PurchaseRules & { salesCount?: number | string | null }) {
  if (!product || product.showSales === false || Number(product.showSales) === 0 && product.showSales != null) return
  return count(product.displaySales ?? product.salesCount)
}

export function purchaseNotice(product?: PurchaseRules) {
  const html = typeof product?.preOrderNotice === 'string' ? product.preOrderNotice.trim() : ''
  if (!html) return
  const raw = product?.noticeRevision
  const revision = typeof raw === 'string' && raw.trim() && raw.length <= 256 ? raw
    : typeof raw === 'number' && Number.isSafeInteger(raw) && raw >= 0 ? String(raw) : undefined
  return { html, revision }
}
type Notice = NonNullable<ReturnType<typeof purchaseNotice>>
type Intent = { location: string; actor: string; notice: Notice; expiresAt: number }
let handoff: Intent | undefined

// One navigation only, in memory. Direct links and changed notices require confirmation.
export function stageNotice(location: string, actor: string, notice: Notice) {
  const next = { location, actor, notice, expiresAt: Date.now() + 120_000 }
  handoff = next
  return () => { if (handoff === next) handoff = undefined }
}
export function sameNotice(accepted?: Notice, live?: Notice) {
  return !!accepted?.revision && accepted.revision === live?.revision && accepted.html === live.html
}
export function useStagedNotice(location: string, actor: string, live?: Notice) {
  const pending = handoff
  handoff = undefined
  return !!pending && pending.location === location && pending.expiresAt >= Date.now() &&
    pending.actor === actor && sameNotice(pending.notice, live)
}
