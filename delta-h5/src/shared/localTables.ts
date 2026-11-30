import type { ObjectDirective } from 'vue'
import './localTables.css'

// Enhance the already sanitized nodes, not the incoming HTML. Scrolling a wide
// table must never move the headings and paragraphs alongside it.
export function wrapTables(host:ParentNode){
  host.querySelectorAll('table').forEach((table,i)=>{
    if(table.parentElement?.classList.contains('rich-table-wrap'))return
    const wrap=table.ownerDocument.createElement('div')
    wrap.className='rich-table-wrap';wrap.tabIndex=0;wrap.setAttribute('role','region')
    wrap.setAttribute('aria-label','表格 '+(i+1))
    table.before(wrap);wrap.append(table)
  })
}
export const localTables:ObjectDirective<HTMLElement>={mounted:wrapTables,updated:wrapTables}
