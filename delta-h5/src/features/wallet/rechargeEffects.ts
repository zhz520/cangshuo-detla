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

function safeCardDeclarations(raw: string) {
  if (typeof raw !== 'string' || raw.length > 2000) return null
  const output = []
  for (const entry of raw.replace(/\/\*[\s\S]*?\*\//g, ' ').split(';')) {
    if (!entry.trim()) continue
    const match = /^\s*(--rc-(?:bg|border|text|muted|accent|glow))\s*:\s*([A-Za-z0-9#.%(),+\-\s]+)$/.exec(entry)
    if (!match || !match[2].trim()) return null
    const value = match[2].trim()
    const functions = [...value.matchAll(/([A-Za-z][A-Za-z0-9-]*)\s*\(/g)]
    if (functions.some(([, name]) => !/^(rgb|rgba|hsl|hsla|linear-gradient|radial-gradient|conic-gradient)$/i.test(name))) return null
    let depth = 0, count = 0
    for (const ch of value) {
      if (ch === '(') { depth++; count++ }
      if (ch === ')' && --depth < 0) return null
    }
    if (depth || count !== functions.length) return null
    output.push(match[1] + ': ' + value + ';')
  }
  return output.join('\n')
}

export function buildScopedRechargeCss(scope: string, raw?: string): string {
  if (!/^[A-Za-z0-9_-]+$/.test(scope)) return ''
  const css = safeCardDeclarations(raw ?? '')
  return css ? '[data-rc-scope="' + scope + '"] { ' + css + ' }' : ''
}
