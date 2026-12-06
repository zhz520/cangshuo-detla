export const RECHARGE_EFFECT_PRESETS = [
  { id: 'pearl-mist', level: 1, name: '1档 · 珠光白瓷', desc: '纯净微光陶瓷质感', swatch: 'linear-gradient(135deg,#ffffff,#f2f4f8)' },
  { id: 'slate-silk', level: 2, name: '2档 · 雾岩丝绸', desc: '冷银拉丝金属光泽', swatch: 'linear-gradient(135deg,#f4f6fa,#dfe5ef)' },
  { id: 'frost-glass', level: 3, name: '3档 · 冰晶琉璃', desc: '冰青透明折射光晕', swatch: 'linear-gradient(135deg,#eef9ff,#d3eeff)' },
  { id: 'azure-metal', level: 4, name: '4档 · 蔚蓝钛金', desc: '深海蓝银斜向流光', swatch: 'linear-gradient(135deg,#1d4ed8,#0f172a)' },
  { id: 'emerald-jade', level: 5, name: '5档 · 翠玉流光', desc: '翡翠暗金温润脉动', swatch: 'linear-gradient(135deg,#047857,#06281e)' },
  { id: 'amethyst-aura', level: 6, name: '6档 · 紫晶星辉', desc: '深空紫晶星芒辉光', swatch: 'linear-gradient(135deg,#6d28d9,#1e1136)' },
  { id: 'rose-champagne', level: 7, name: '7档 · 玫瑰香槟', desc: '暖金玫瑰金属扫光', swatch: 'linear-gradient(135deg,#b4695c,#3d1d1c)' },
  { id: 'obsidian-gold', level: 8, name: '8档 · 黑曜鎏金', desc: '黑曜石与24K金双扫光', swatch: 'linear-gradient(135deg,#d4a94e,#18181b)' },
  { id: 'crimson-carbon', level: 9, name: '9档 · 曜红碳纤', desc: '碳纤暗纹与炽焰呼吸边', swatch: 'linear-gradient(135deg,#b91c1c,#14090b)' },
  { id: 'celestial-prism', level: 10, name: '10档 · 穹顶棱镜', desc: '全息虹彩流光尊享旗舰', swatch: 'linear-gradient(135deg,#38bdf8,#a855f7,#f59e0b)' },
  { id: 'custom', level: 11, name: '自定义特效代码', desc: '使用安全 CSS 变量/规则定制专属视觉', swatch: 'conic-gradient(from 90deg,#171717,#d4a94e,#38bdf8,#171717)' }
]

export const CUSTOM_CSS_TEMPLATE = `/* 仅作用于当前套餐卡片（自动隔离，不影响全局）
 * 可用变量：--rc-bg / --rc-border / --rc-text / --rc-muted / --rc-accent / --rc-glow
 */
--rc-bg: linear-gradient(135deg, #12151f 0%, #232b42 52%, #0e1018 100%);
--rc-border: rgba(240, 200, 115, 0.55);
--rc-text: #fff9ec;
--rc-muted: rgba(255, 240, 208, 0.76);
--rc-accent: #f4ca74;
--rc-glow: 0 14px 30px rgba(212, 169, 78, 0.24);`

function safeCardDeclarations(raw) {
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

export function validateCustomCss(raw) {
  if (String(raw ?? '').length > 2000) return '自定义代码不能超过 2000 个字符'
  return safeCardDeclarations(raw ?? '') === null ? '只允许套餐卡片的颜色、渐变和阴影变量，不支持选择器、规则或外链' : ''
}

export function buildScopedPreviewCss(scopeAttr, raw) {
  if (!/^[A-Za-z0-9_-]+$/.test(scopeAttr)) return ''
  const css = safeCardDeclarations(raw ?? '')
  return css ? '[data-rc-scope="' + scopeAttr + '"] { ' + css + ' }' : ''
}
