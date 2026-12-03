import DOMPurify from 'dompurify'

const sizes = { 1: '12px', 2: '14px', 3: '16px', 4: '18px', 5: '24px', 6: '32px', 7: '48px' }
const color = value => /^(#[a-f\d]{3,8}|rgba?\([\d.,%\s]+\)|[a-z]{1,20})$/i.test(value)
const allowedStyles = {
  'font-size': value => /^(?:1[0-9]|[2-6][0-9]|7[0-2])px$/.test(value),
  color,
  'background-color': color,
  'font-weight': value => /^(normal|bold|[1-9]00)$/.test(value),
  'font-style': value => /^(normal|italic)$/.test(value),
  'text-decoration': value => /^(none|underline|line-through|underline line-through)$/.test(value),
  'text-align': value => /^(left|center|right|justify)$/.test(value),
  'line-height': value => /^(1|1\.5|1\.6|1\.8|2|2\.5|3)$/.test(value)
}

export function sanitizeRichText(html, productNotice = false) {
  const fragment = DOMPurify.sanitize(html || '', {
    RETURN_DOM_FRAGMENT: true,
    ALLOWED_TAGS: ['p', 'div', 'span', 'font', 'br', 'strong', 'b', 'em', 'i', 'u', 's', 'strike', 'h1', 'h2', 'h3', 'h4', 'blockquote', 'ul', 'ol', 'li', 'a', 'img', 'hr', 'table', 'thead', 'tbody', 'tr', 'td', 'th'],
    ALLOWED_ATTR: ['href', 'src', 'alt', 'title', 'style', 'color', 'size', 'width', 'height', 'colspan', 'rowspan'],
    ALLOWED_URI_REGEXP: productNotice ? /^(?:https:\/\/|\/(?!\/))/i : /^(?:(?:https?|mailto|tel):|\/file\/)/i
  })
  fragment.querySelectorAll('*').forEach(element => {
    if (element.tagName === 'FONT') {
      const span = document.createElement('span')
      span.setAttribute('style', element.getAttribute('style') || '')
      if (sizes[element.getAttribute('size')]) span.style.fontSize = sizes[element.getAttribute('size')]
      if (color(element.getAttribute('color') || '')) span.style.color = element.getAttribute('color')
      span.append(...element.childNodes)
      element.replaceWith(span)
      element = span
    }
    const safe = []
    for (const [property, validate] of Object.entries(allowedStyles)) {
      const value = element.style.getPropertyValue(property).trim()
      if (validate(value)) safe.push(`${property}: ${value}`)
    }
    element.removeAttribute('style'); element.removeAttribute('color'); element.removeAttribute('size')
    if (safe.length) element.setAttribute('style', safe.join('; '))
    if (element.tagName === 'A') element.setAttribute('rel', 'noopener noreferrer')
    if (element.tagName === 'IMG') {
      if (!/^(?:https?:\/\/|\/file\/)/i.test(element.getAttribute('src') || '')) element.removeAttribute('src')
      element.setAttribute('loading', 'lazy'); element.setAttribute('decoding', 'async')
      element.removeAttribute('width'); element.removeAttribute('height')
    }
  })
  const container = document.createElement('div')
  container.append(fragment)
  return container.innerHTML
}

function safeNoticeUrl(value, image = false) {
  if (!value || value.length > 2048 || /[\x00-\x20\x7f\\\s]/.test(value)) return false
  if (/^\/(?!\/)/.test(value)) {
    try {
      const path = decodeURIComponent(new URL(value, 'https://local.invalid').pathname)
      return path.startsWith('/') && !path.startsWith('//') && !path.includes('\\') &&
        (!image || path.startsWith('/file/') && !path.includes('%') && !path.split('/').includes('..'))
    } catch { return false }
  }
  if (!/^https:\/\//i.test(value)) return false
  try {
    const url = new URL(value)
    return Boolean(url.hostname && !url.username && !url.password)
  } catch { return false }
}

const noticeColorNames = new Set(['black', 'white', 'gray', 'red', 'green', 'blue', 'yellow', 'orange', 'purple', 'transparent', 'currentcolor'])
function noticeColor(value) {
  value = value.toLowerCase()
  const rgb = /^rgb\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*\)$/.exec(value)
  return noticeColorNames.has(value) || /^#(?:[a-f\d]{3}|[a-f\d]{6})$/.test(value) ||
    Boolean(rgb && rgb.slice(1).every(n => Number(n) <= 255))
}

export function sanitizeProductNotice(html) {
  // Preserve safe same-origin links for this editor; the generic editor uses a different contract.
  const fragment = DOMPurify.sanitize(sanitizeRichText(html, true), {
    RETURN_DOM_FRAGMENT: true,
    ALLOWED_TAGS: ['p', 'div', 'br', 'strong', 'b', 'em', 'i', 'u', 's', 'strike', 'ul', 'ol', 'li', 'blockquote', 'span', 'h1', 'h2', 'h3', 'h4', 'a', 'img'],
    ALLOWED_ATTR: ['href', 'src', 'alt', 'style'],
    ALLOW_DATA_ATTR: false,
    ALLOW_ARIA_ATTR: false
  })
  const semanticTags = { B: 'strong', I: 'em', STRIKE: 's' }
  fragment.querySelectorAll('*').forEach(node => {
    const replacement = semanticTags[node.tagName]
    if (replacement) {
      const el = document.createElement(replacement)
      if (node.hasAttribute('style')) el.setAttribute('style', node.getAttribute('style'))
      el.append(...node.childNodes)
      node.replaceWith(el)
      node = el
    }
    if (node.tagName === 'A' && !safeNoticeUrl(node.getAttribute('href'))) node.removeAttribute('href')
    if (node.tagName !== 'A') node.removeAttribute('href')
    if (node.tagName !== 'IMG') node.removeAttribute('src')
    if (node.tagName === 'IMG') {
      if (!safeNoticeUrl(node.getAttribute('src'), true)) node.remove()
      else node.setAttribute('referrerpolicy', 'no-referrer')
    }
    const style = ['color', 'background-color', 'text-align'].map(property => [property, node.style.getPropertyValue(property).trim()])
      .filter(([property, value]) => property === 'text-align' ? /^(left|right|center|justify|start|end)$/.test(value) : noticeColor(value))
    node.removeAttribute('style')
    if (style.length) node.setAttribute('style', style.map(([key, value]) => key + ': ' + value).join('; '))
  })
  if (!fragment.textContent.replace(/[\s\u200b-\u200d\ufeff]/g, '') && !fragment.querySelector('img[src]')) return ''
  const container = document.createElement('div')
  container.append(fragment)
  return container.innerHTML
}
