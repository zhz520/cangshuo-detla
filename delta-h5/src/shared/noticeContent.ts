import { wrapTables } from './localTables'
import DOMPurify from 'dompurify'
import { richText } from './richText'
import { safeImage } from './media'

// Notice-only policy: NoticeList stores sanitized editor HTML, but the public response is
// still untrusted. Copy only the editor's presentation values, not its entire style attribute.
const color=/^(?:#[\da-f]{3,8}|rgba?\([\d.,%\s]+\)|[a-z]{1,20})$/i
const styles:Record<string,RegExp>={
  color,'background-color':color,'font-size':/^(?:1\d|[2-6]\d|7[0-2])px$/,
  'font-weight':/^(?:normal|bold|[1-9]00)$/,'font-style':/^(?:normal|italic)$/,
  'text-decoration':/^(?:none|underline|line-through|underline line-through)$/,
  'text-align':/^(?:left|center|right|justify)$/,'line-height':/^(?:1|1\.5|1\.6|1\.8|2|2\.5|3)$/,
}
export function noticeHTML(html=''){
  if(!html.includes('<'))return richText(html)
  const fragment=DOMPurify.sanitize(html,{
    RETURN_DOM_FRAGMENT:true,
    ALLOWED_TAGS:['p','div','span','br','strong','b','em','i','u','s','strike','h1','h2','h3','h4','blockquote','ul','ol','li','a','img','hr','table','thead','tbody','tr','td','th'],
    ALLOWED_ATTR:['style','href','src','alt','title','colspan','rowspan'],
    ALLOWED_URI_REGEXP:/^(?:https?:\/\/|mailto:|tel:|\/(?!\/)|#)/i,
    ALLOW_DATA_ATTR:false,ALLOW_ARIA_ATTR:false,
  })
  if (!fragment) return ''
  for(const el of fragment.querySelectorAll<HTMLElement>('*')){
    const allowed=Object.entries(styles).map(([key,rule])=>[key,el.style.getPropertyValue(key).trim(),rule] as const)
    el.removeAttribute('style')
    for(const [key,value,rule] of allowed)if(rule.test(value))el.style.setProperty(key,value)
    if(el.tagName==='IMG'){
      const raw=el.getAttribute('src')||'',src=/^(?:https:\/\/|\/file\/)/i.test(raw)&&safeImage(raw)
      if(src && (src.startsWith('https://') || src.startsWith('/file/'))){
        el.setAttribute('src',src);el.setAttribute('loading','lazy');el.setAttribute('decoding','async');el.setAttribute('referrerpolicy','no-referrer')
      }
      else el.removeAttribute('src')
    }else el.removeAttribute('src')
    if(el.tagName==='A'){
      const href=el.getAttribute('href')||''
      if(!href||/[\\\s\u0000-\u001f]/.test(href)||/^\/\//.test(href))el.removeAttribute('href')
      el.setAttribute('rel','noopener noreferrer')
    }else el.removeAttribute('href')
  }
  wrapTables(fragment)
  const box=document.createElement('div');box.append(fragment);return box.innerHTML
}
