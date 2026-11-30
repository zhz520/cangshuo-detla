declare const __BUNDLED_AVATARS__: Readonly<Record<string, string>>
const bundledAvatars = __BUNDLED_AVATARS__

export function safeImage(raw?: string): string {
  if (!raw || /[\\\s]/.test(raw)) return ''
  try {
    // Vitest may supply a browser window even when importing the server transform.
    // Without a browser, the internal base is for relative paths only, never an origin of trust.
    const origin=import.meta.env.SSR && typeof window==='undefined'
      ? (/^(?:[a-z][a-z0-9+.-]*:|\/\/)/i.test(raw) ? undefined : 'https://relative.invalid')
      : window.location.origin
    const url = new URL(raw, origin)
    if (url.username || url.password) return ''
    if (url.origin === origin) {
      if (!url.search) {
        // Normalize only the lookup key, never the URL returned for unknown files.
        const key = url.pathname.replace(/\.jpg$/, '.webp')
        if (Object.hasOwn(bundledAvatars, key)) return bundledAvatars[key]
      }
      return url.pathname + url.search
    }
    if (url.protocol === 'https:') return url.href
  } catch { /* invalid URLs are rendered as placeholders */ }
  return ''
}
