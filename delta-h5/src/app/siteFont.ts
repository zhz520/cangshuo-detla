const faces = {
  'lxgw-wenkai': 'DeltaScript',
  'smiley-sans': 'DeltaDisplay',
  'source-han-sans': 'DeltaSans',
  'source-han-sans-heavy': 'DeltaHeavy',
  'source-han-serif': 'DeltaSerif',
  'resource-han-rounded': 'DeltaRound',
} as const

export function siteFont(value: unknown): keyof typeof faces | 'system' {
  return typeof value === 'string' && Object.hasOwn(faces, value) ? value as keyof typeof faces : 'system'
}

export function coreFontUrl(value: unknown) {
  const id = siteFont(value)
  return id === 'system' ? undefined : '/static/site-fonts/' + faces[id] + '-core.woff2'
}

export function applySiteFont(value: unknown) {
  const id = siteFont(value)
  document.documentElement.dataset.siteFont = id
  delete document.documentElement.dataset.siteFontPending
  try {
    const key = 'delta-h5:site-font:' + location.host
    if (id === 'system') localStorage.removeItem(key)
    else localStorage.setItem(key, id)
  } catch { /* Private browsing: live settings still apply. */ }
}
