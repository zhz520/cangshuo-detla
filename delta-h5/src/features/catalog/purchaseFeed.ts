export type PurchaseItem = {
  nickname: string; product_name: string; productId: number | string
  avatar?: string | null; purchasedAtMs: number
}
export type PurchaseFeed = { enabled: boolean; items: PurchaseItem[] }

export function publicPurchases(feed?: PurchaseFeed | null): PurchaseItem[] {
  if (feed?.enabled !== true || !Array.isArray(feed.items)) return []
  return feed.items.filter(item => item && typeof item.nickname === 'string' && item.nickname.trim()
    && typeof item.product_name === 'string' && item.product_name.trim()
    && Number.isSafeInteger(item.purchasedAtMs) && item.purchasedAtMs > 0
    && (typeof item.productId === 'string' || Number.isSafeInteger(item.productId))
    && /^[1-9]\d{0,18}$/.test(String(item.productId))).slice(0, 20)
}

export function purchaseLabel(item: PurchaseItem, now: number): string {
  const minutes = Math.max(0,Math.floor((now - item.purchasedAtMs)/60_000))
  const when = minutes < 1 ? '刚刚' : minutes < 60 ? minutes+'分钟前' : minutes < 1440
    ? Math.floor(minutes/60)+'小时前' : Math.floor(minutes/1440)+'天前'
  return item.nickname + ' ' + when + '购买了' + item.product_name
}
