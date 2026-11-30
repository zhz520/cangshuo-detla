import DOMPurify from 'dompurify'
export function richText(value?: string): string {
  return DOMPurify.sanitize(value ?? '', {
    ALLOWED_TAGS: ['p','br','div','span','b','strong','i','em','u','s','h2','h3','ul','ol','li','blockquote','a','img','table','thead','tbody','tr','td','th'],
    ALLOWED_ATTR: ['href','src','alt','title','colspan','rowspan'],
    ALLOWED_URI_REGEXP: /^(?:https:\/\/[^\s]+|\/(?!\/)[^\s]*|#[^\s]*)$/i,
    ALLOW_DATA_ATTR: false,
    ALLOW_ARIA_ATTR: false,
  })
}
