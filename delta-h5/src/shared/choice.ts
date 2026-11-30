import type { ObjectDirective } from 'vue'
import { closeChoice, setChoiceCloser } from './choiceLifecycle'
import './choice.css'

// The select is still the sole source of values, validation, v-model modifiers and change events.
// The picker edits selection by option index, never by serialising a number, object or empty value.
let owner: HTMLSelectElement | null = null
const handlers = new WeakMap<HTMLSelectElement, AbortController>()
function open(select: HTMLSelectElement) {
  if (!select.isConnected || select.disabled || !select.options.length || owner === select) return
  closeChoice()
  owner = select
  const controller = new AbortController(), events = { signal: controller.signal }
  const panel = document.createElement('dialog'), list = document.createElement('div')
  const title = select.getAttribute('aria-label') || select.labels?.[0]?.firstChild?.textContent?.trim() || '选择选项'
  const sheet = select.options.length > 7 || matchMedia('(max-height: 320px)').matches
  panel.className = 'choice-panel' + (sheet ? ' choice-sheet' : '')
  panel.dataset.presentation = sheet ? 'sheet' : 'menu'
  panel.setAttribute('aria-label', title)
  list.className = 'choice-list'; list.setAttribute('role','listbox'); list.setAttribute('aria-label',title)
  const search = document.createElement('input')
  if (sheet) {
    const head = document.createElement('header'), heading = document.createElement('strong'), cancel = document.createElement('button')
    heading.textContent = title; cancel.type = 'button'; cancel.textContent = '取消'
    head.className='ui-overlay-head';heading.className='ui-overlay-title'
    cancel.autofocus=true // Don't summon the phone keyboard until the user wants to search.
    cancel.addEventListener('click', () => close(true), events)
    head.append(heading,cancel); search.type='search'; search.placeholder='搜索选项'; search.setAttribute('aria-label','搜索选项')
    panel.append(head, search)
  }
  panel.append(list); document.body.append(panel)
  const restore = () => {
    if (select.isConnected && !select.matches(':disabled') && !select.closest('[inert],dialog:not([open])')
      && (document.activeElement===document.body || panel.contains(document.activeElement))) select.focus({preventScroll:true})
  }
  function close(animate=false) {
    if (owner !== select) return
    observer.disconnect(); controller.abort(); owner=null; setChoiceCloser()
    select.setAttribute('aria-expanded','false')
    if (panel.open) panel.close()
    restore()
    // Vue or the router may remove this field as soon as its value changes.
    // Only a user-cancelled sheet can finish painting; it never owns focus/events.
    const exits=animate && sheet ? panel.getAnimations() : []
    if(!exits.length){panel.remove();return}
    panel.inert=true;panel.setAttribute('aria-hidden','true')
    let retired=false
    const retire=()=>{if(retired)return;retired=true;panel.remove();setChoiceCloser()}
    setChoiceCloser(retire)
    void Promise.allSettled(exits.map(a=>a.finished)).then(retire)
  }
  setChoiceCloser(close)
  function place() {
    if (!select.isConnected || !select.getClientRects().length || select.disabled) { close(); return }
    const r=select.getBoundingClientRect(), shell=select.closest('.shell')?.getBoundingClientRect(), vv=window.visualViewport
    const vx=vv?.offsetLeft??0, vy=vv?.offsetTop??0, height=vv?.height??innerHeight
    const right=Math.min(vx+(vv?.width??document.documentElement.clientWidth),shell?.right??Infinity)-8, left=Math.max(vx,shell?.left??0)+8
    const width=sheet?Math.min(480,right-left):Math.min(Math.max(r.width,180),320,right-left)
    panel.style.width=width+'px'; panel.style.left=(sheet?(right+left-width)/2:Math.max(left,Math.min(r.left,right-width)))+'px'
    if(sheet){
      panel.style.setProperty('--choice-viewport',height+'px')
      panel.style.setProperty('--choice-covered',Math.max(0,document.documentElement.clientHeight-vy-height)+'px')
      return
    }
    const below=vy+height-r.bottom-8, above=r.top-vy-8, down=below>=Math.min(panel.scrollHeight,280)||below>=above
    panel.style.maxHeight=Math.max(48,down?below:above)+'px'
    panel.style.top=(down?r.bottom+3:Math.max(vy+4,r.top-panel.offsetHeight-3))+'px'
  }
  function render() {
    const frag=document.createDocumentFragment(), q=search.value.trim().toLocaleLowerCase()
    for(const opt of select.options) {
      if(opt.hidden || (q && !opt.label.toLocaleLowerCase().includes(q)))continue
      const item=document.createElement('button'); item.type='button'; item.setAttribute('role','option')
      item.setAttribute('aria-selected',String(opt.selected)); item.disabled=opt.disabled || !!opt.closest('optgroup[disabled]')
      item.textContent=opt.label
      item.onclick=()=>{
        if(!panel.open || owner!==select || !select.isConnected || select.disabled || !select.contains(opt) || opt.disabled || opt.closest('optgroup[disabled]'))return
        const changed = select.selectedIndex !== opt.index
        select.selectedIndex=opt.index; close()
        if(changed) {
          select.dispatchEvent(new Event('input',{bubbles:true}))
          select.dispatchEvent(new Event('change',{bubbles:true}))
        }
      }
      frag.append(item)
    }
    if(!frag.childNodes.length){const empty=document.createElement('p');empty.textContent='没有匹配的选项';empty.setAttribute('role','status');frag.append(empty)}
    list.replaceChildren(frag)
  }
  const observer = new MutationObserver(()=>{ render(); place() })
  observer.observe(select,{childList:true,subtree:true,attributes:true,attributeFilter:['disabled','label','hidden','value']})
  search.addEventListener('input', render, events)
  panel.addEventListener('cancel',e=>{e.preventDefault();close(true)},events)
  panel.addEventListener('close',()=>close(),events)
  const outside=(e:MouseEvent)=>{
    const r=panel.getBoundingClientRect()
    return e.target===panel && (e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom)
  }
  let beganOutside=false
  panel.addEventListener('pointerdown',e=>{beganOutside=e.isPrimary && outside(e)},events)
  panel.addEventListener('pointercancel',()=>{beganOutside=false},events)
  panel.addEventListener('click',e=>{if(beganOutside && outside(e))close(true);beganOutside=false},events)
  panel.addEventListener('keydown',e=>{
    // Search inputs otherwise consume the first Escape to clear their value.
    // Leave composing text to the IME; a real cancel dismisses without choosing.
    if(e.isComposing)return
    if(e.key==='Escape'){e.preventDefault();close(true);return}
    const items=Array.from(list.querySelectorAll<HTMLButtonElement>('button:not(:disabled)'))
    if(!items.length)return
    const i=items.indexOf(document.activeElement as HTMLButtonElement)
    if(document.activeElement===search && !['ArrowDown','ArrowUp'].includes(e.key))return
    let next:number
    if(e.key==='ArrowDown')next=(i+1)%items.length
    else if(e.key==='ArrowUp')next=i<=0?items.length-1:i-1
    else if(e.key==='Home')next=0
    else if(e.key==='End')next=items.length-1
    else return
    e.preventDefault();items[next]?.focus()
  },events)
  select.setAttribute('aria-expanded','true'); render(); panel.showModal(); place()
  if(!sheet)(list.querySelector<HTMLButtonElement>('[aria-selected=true]:not(:disabled)')??list.querySelector<HTMLButtonElement>('button:not(:disabled)'))?.focus({preventScroll:true})
  else list.scrollTop=0
  window.addEventListener('resize',place,events)
  window.visualViewport?.addEventListener('resize',place,events)
  window.visualViewport?.addEventListener('scroll',place,events)
  window.addEventListener('popstate',()=>close(),events)
}
// Native remains usable when dialogs are unavailable or a future view uses a native multi-select.
export const choice: ObjectDirective<HTMLSelectElement> = {
  mounted(select) {
    if(typeof HTMLDialogElement==='undefined'||!HTMLDialogElement.prototype.showModal||select.multiple||select.size>1)return
    const ctl=new AbortController(), opts={signal:ctl.signal};handlers.set(select,ctl)
    select.classList.add('choice-trigger');select.setAttribute('aria-haspopup','dialog');select.setAttribute('aria-expanded','false')
    select.addEventListener('pointerdown',e=>{if(e.button===0){e.preventDefault();select.focus({preventScroll:true})}},opts)
    select.addEventListener('mousedown',e=>{if(e.button===0)e.preventDefault()},opts)
    select.addEventListener('click',e=>{e.preventDefault();open(select)},opts)
    select.addEventListener('keydown',e=>{
      if(['Enter',' ','ArrowDown','ArrowUp','F4'].includes(e.key)){e.preventDefault();open(select)}
    },opts)
  },
  beforeUnmount(select){if(owner===select)closeChoice();handlers.get(select)?.abort();handlers.delete(select)}
}
