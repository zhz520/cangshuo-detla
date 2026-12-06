const UNSAFE_CSS = /(<\/?|<|>|javascript\s*:|vbscript\s*:|data\s*:|expression\s*\(|url\s*\(|@import|@charset|@namespace|behavior\s*:|-moz-binding|\\[0-9a-f]{1,6})/i

export const RECHARGE_PRESET_ORDER = [
  'pearl-mist',
  'slate-silk',
  'frost-glass',
  'azure-metal',
  'emerald-jade',
  'amethyst-aura',
  'rose-champagne',
  'obsidian-gold',
  'crimson-carbon',
  'celestial-prism',
] as const

const ALLOWED = new Set<string>([...RECHARGE_PRESET_ORDER, 'custom'])

export function resolveRechargeEffect(preset: string | undefined, index: number, total: number): string {
  const key = (preset || '').trim().toLowerCase()
  if (ALLOWED.has(key)) return key
  if (total <= 1) return 'pearl-mist'
  if (total === 2) return index === 0 ? 'pearl-mist' : 'obsidian-gold'
  if (total === 3) return index === 0 ? 'pearl-mist' : index === 1 ? 'azure-metal' : 'obsidian-gold'
  const mapped = Math.min(RECHARGE_PRESET_ORDER.length - 1, Math.max(0, Math.round((index * (RECHARGE_PRESET_ORDER.length - 1)) / Math.max(1, total - 1))))
  return RECHARGE_PRESET_ORDER[mapped]
}

export function buildScopedRechargeCss(scope: string, raw?: string): string {
  const css = String(raw || '').trim()
  if (!css || css.length > 2000 || UNSAFE_CSS.test(css)) return ''
  const safeScope = scope.replace(/[^A-Za-z0-9_-]/g, '')
  if (!safeScope) return ''
  if (!css.includes('{')) {
    return `[data-rc-scope="${safeScope}"] { ${css} }`
  }
  return css.replace(/(^|\})\s*([^{}@]+)\{/g, (_full, lead: string, sel: string) => {
    const scoped = sel
      .split(',')
      .map(s => s.trim())
      .filter(Boolean)
      .map(s => (s.includes('.rc-card') ? s.replace(/\.rc-card/g, `[data-rc-scope="${safeScope}"]`) : `[data-rc-scope="${safeScope}"] ${s}`))
      .join(', ')
    return `${lead} ${scoped} {`
  })
}
