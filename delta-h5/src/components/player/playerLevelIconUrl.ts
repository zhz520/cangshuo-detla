/** Render-safe icon URL syntax. The server additionally checks the owning tenant. */
export function normalizePlayerLevelIconUrl(raw: unknown): string {
  const value = typeof raw === 'string' ? raw.trim() : ''
  if (!value || value.length > 512 || /[\\\s\x00-\x1f\x7f<>"']/.test(value)) return ''
  if (value.startsWith('/file/')) {
    const local = /^(\/file\/(?:(?:[a-z0-9][a-z0-9-]{0,47}\/)?\d{4}\/\d{2}\/\d{2}\/)?[A-Za-z0-9_-]{1,96})\.([a-zA-Z]+)$/.exec(value)
    return local && /^(?:png|jpe?g|gif|webp)$/i.test(local[2]) ? value : ''
  }
  // Inspect the raw path before URL parsing normalizes dot segments.
  const absolute = /^https:\/\/([^/?#]+)([^?#]*)/i.exec(value)
  if (!absolute || absolute[1].includes('@') || /%2f|%5c/i.test(absolute[2])) return ''
  try {
    const url = new URL(value)
    const path = decodeURIComponent(absolute[2]).toLowerCase()
    if (!url.hostname || url.username || url.password || path.startsWith('/file/')
      || /[%\\;\x00-\x1f\x7f]/.test(path)
      || path.split('/').some(segment => segment === '.' || segment === '..' || segment === '.private')) return ''
    return value
  } catch {
    return ''
  }
}
