import { bindSpringSheet } from '../../../contracts/spring-sheet'

// Native dialogs retain focus trapping/restoration, top-layer ordering and busy cancellation.
export function installSheetGesture(){
  if(import.meta.env.SSR)return {cancel(){},dispose(){}}
  const active=new Map<HTMLDialogElement,()=>void>()
  const removals=new MutationObserver(()=>{for(const el of active.keys())if(!el.isConnected)update(el)})
  function update(el:HTMLDialogElement){
    if(!el.open||!el.isConnected){active.get(el)?.();active.delete(el);if(!active.size)removals.disconnect();return}
    if(!el.matches('dialog[data-presentation=sheet]:modal')||active.has(el))return
    const dismiss=()=>{if(!el.open||el.getAttribute('aria-busy')==='true')return
      if(el.dispatchEvent(new Event('cancel',{cancelable:true})))el.close()}
    const off=bindSpringSheet(el,dismiss)
    if(!active.size)removals.observe(document.body,{subtree:true,childList:true})
    function backdrop(e:MouseEvent){
      if(e.target!==el||!e.detail)return
      const r=el.getBoundingClientRect()
      if(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom)dismiss()
    }
    el.addEventListener('click',backdrop)
    active.set(el,()=>{off();el.removeEventListener('click',backdrop)})
  }
  const observer=new MutationObserver(records=>{
    for(const r of records)if(r.target instanceof HTMLDialogElement)update(r.target)
  })
  observer.observe(document.body,{subtree:true,attributes:true,attributeFilter:['open']})
  const cancel=()=>{removals.disconnect();for(const [el,off] of active){off();active.delete(el)}}
  return {cancel,dispose(){observer.disconnect();cancel()}}
}
