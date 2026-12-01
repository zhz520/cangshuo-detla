export type SaleWindow = { startsAtMs: number; endsAtMs: number; remainingStock: number }
export type FlashState = 'NONE' | 'DISABLED' | 'UPCOMING' | 'LIVE' | 'SOLD_OUT' | 'ENDED' | 'UNAVAILABLE'

export function flashWindowState(sale: SaleWindow, now: number): FlashState {
  if (now < sale.startsAtMs) return 'UPCOMING'
  if (now >= sale.endsAtMs) return 'ENDED'
  return sale.remainingStock > 0 ? 'LIVE' : 'SOLD_OUT'
}

export function nextFlashBoundary(windows: SaleWindow[], now: number): number | undefined {
  return windows.flatMap(sale => [sale.startsAtMs, sale.endsAtMs])
    .reduce<number | undefined>((earliest, value) =>
      value > now && (earliest === undefined || value < earliest) ? value : earliest, undefined)
}
