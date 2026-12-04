import DOMPurify from 'dompurify'

const privateImagePath = (path: string) =>
  /^\/(?:api|ws|admin|upload)(?:\/|$)/i.test(path) ||
  /\/(?:\.private|\.thumbnails|wxpay)(?:\/|$)/i.test(path) || /%2f|%5c|%00/i.test(path)

function safeRichUrl(raw: string | null, image: boolean): string | null {
  if (!raw || raw.includes(String.fromCharCode(92)) || /[\s\u0000-\u001f\u007f]/.test(raw)) return null
  if (!image && raw.startsWith('#')) return raw
  try {
    if (raw.startsWith('/') && !raw.startsWith('//')) {
      const url = new URL(raw, 'https://relative.invalid')
      if (url.origin !== 'https://relative.invalid') return null
      if (image && privateImagePath(url.pathname)) return null
      return url.pathname + url.search + url.hash
    }
    if (!/^https:\/\//i.test(raw)) return null
    const url = new URL(raw)
    if (url.protocol !== 'https:' || url.username || url.password) return null
    if (image && url.origin === window.location.origin && privateImagePath(url.pathname)) return null
    return url.href
  } catch { return null }
}

export function richText(value?: string): string {
  const fragment = DOMPurify.sanitize(value ?? '', {
    RETURN_DOM_FRAGMENT: true,
    ALLOWED_TAGS: ['p','br','div','span','b','strong','i','em','u','s','h2','h3','ul','ol','li','blockquote','a','img','table','thead','tbody','tr','td','th'],
    ALLOWED_ATTR: ['href','src','alt','title','colspan','rowspan'],
    ALLOWED_URI_REGEXP: /^(?:https:\/\/[^\s]+|\/(?!\/)[^\s]*|#[^\s]*)$/i,
    ALLOW_DATA_ATTR: false,
    ALLOW_ARIA_ATTR: false,
  })
  if (!fragment) return ''
  for (const el of fragment.querySelectorAll('[href], [src]')) {
    const image = el.tagName === 'IMG', link = el.tagName === 'A'
    const url = link || image ? safeRichUrl(el.getAttribute(image ? 'src' : 'href'), image) : null
    el.removeAttribute('href')
    el.removeAttribute('src')
    if (!url) continue
    if (image) {
      el.setAttribute('src', url)
      el.setAttribute('referrerpolicy', 'no-referrer')
    } else {
      el.setAttribute('href', url)
      el.setAttribute('rel', 'noopener noreferrer')
    }
  }
  const container = document.createElement('div')
  container.append(fragment)
  return container.innerHTML
}
