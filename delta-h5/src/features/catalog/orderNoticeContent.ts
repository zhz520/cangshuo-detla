import DOMPurify from 'dompurify'

const color = /^(?:#[\da-f]{3,8}|rgba?\([\d.,%\s]+\)|[a-z]{1,20})$/i
const presentation = {
  color, 'background-color':color, 'text-align':/^(?:left|right|center|justify|start|end)$/,
  'font-weight':/^(?:normal|bold|[1-9]00)$/, 'font-style':/^(?:normal|italic)$/,
  'text-decoration':/^(?:none|underline|line-through|underline line-through)$/,
}

function allowedURL(raw: string, image: boolean) {
  if (!raw || /[\\\x00-\x20\x7f]/.test(raw) || raw.startsWith('//')) return
  if (!/^https:\/\//i.test(raw) && !(image ? raw.startsWith('/file/') : raw.startsWith('/'))) return
  try {
    const url = new URL(raw, window.location.origin)
    if (url.username || url.password || (image && url.origin === window.location.origin
      && (!url.pathname.startsWith('/file/') || /\/(?:wxpay|\.private|\.thumbnails)(?:\/|$)/i.test(decodeURIComponent(url.pathname))))) return
    if (raw.startsWith('/') && url.origin !== window.location.origin) return
    return url.href
  } catch { /* invalid link */ }
}

// 运营录入的下单须知只保留允许的标签、样式和地址；过滤后才交给阅读器渲染。
export function orderNoticeFragment(html: string) {
  const fragment = DOMPurify.sanitize(html, {
    RETURN_DOM_FRAGMENT:true,
    ALLOWED_TAGS:['p','br','strong','b','em','i','u','s','strike','ul','ol','li','blockquote','div','span','h1','h2','h3','h4','h5','h6','a','img'],
    ALLOWED_ATTR:['href','src','alt','title','style'],
    ALLOW_DATA_ATTR:false, ALLOW_ARIA_ATTR:false,
    ALLOWED_URI_REGEXP:/^(?:https:\/\/|\/(?!\/))/i,
  })
  if (!fragment) return document.createDocumentFragment()
  for (const el of fragment.querySelectorAll<HTMLElement>('*')) {
    const declarations = Object.entries(presentation).map(([key, rule]) =>
      [key, rule, el.style.getPropertyValue(key).trim()] as const)
    el.removeAttribute('style')
    for (const [key, rule, value] of declarations) if (rule.test(value)) el.style.setProperty(key,value)
    const href = el.tagName === 'A' ? allowedURL(el.getAttribute('href') ?? '',false) : undefined
    const src = el.tagName === 'IMG' ? allowedURL(el.getAttribute('src') ?? '',true) : undefined
    el.removeAttribute('href'); el.removeAttribute('src')
    if (href) {
      el.setAttribute('href',href); el.setAttribute('target','_blank')
      el.setAttribute('rel','noopener noreferrer')
    }
    if (src) {
      el.setAttribute('src',src); el.setAttribute('loading','lazy')
      el.setAttribute('decoding','async'); el.setAttribute('referrerpolicy','no-referrer')
      if (!el.hasAttribute('alt')) el.setAttribute('alt','下单提示图片')
    } else if (el.tagName === 'IMG') el.remove()
  }
  return fragment
}
