export const QUICK_TIME_SLOTS = [
  '随时开打',
  '今晚 20:00',
  '今晚 22:00',
  '明天下午',
  '周末全天',
] as const

export const DEFAULT_GAME_REGIONS = [
  '微信区',
  'QQ区',
  'PC / Steam',
  '国服',
  '亚服',
] as const

const STORAGE_PREFIX = 'delta-h5:recent-regions:'

export function isRegionFieldLabel(label: string): boolean {
  return /(大区|区服|服务器|平台|游戏区|端口|渠道)/.test(label)
}

export function loadRecentRegions(scope: string): string[] {
  if (!scope || typeof localStorage === 'undefined') return []
  try {
    const parsed: unknown = JSON.parse(localStorage.getItem(STORAGE_PREFIX + scope) || '[]')
    if (!Array.isArray(parsed)) return []
    return parsed
      .filter((v): v is string => typeof v === 'string' && v.trim().length > 0 && v.trim().length <= 32)
      .slice(0, 6)
  } catch {
    return []
  }
}

export function rememberRegion(scope: string, region: string): string[] {
  const clean = region.trim().slice(0, 32)
  if (!scope || !clean || typeof localStorage === 'undefined') return loadRecentRegions(scope)
  const existing = loadRecentRegions(scope).filter(item => item !== clean)
  const next = [clean, ...existing].slice(0, 6)
  try {
    localStorage.setItem(STORAGE_PREFIX + scope, JSON.stringify(next))
  } catch {
    /* localStorage optional */
  }
  return next
}

export function mergedRegionSuggestions(recent: string[]): string[] {
  const seen = new Set<string>()
  const out: string[] = []
  for (const item of [...recent, ...DEFAULT_GAME_REGIONS]) {
    const clean = item.trim()
    if (!clean || seen.has(clean)) continue
    seen.add(clean)
    out.push(clean)
  }
  return out.slice(0, 8)
}
