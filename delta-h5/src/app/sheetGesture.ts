// Enhance only dismissible browsing sheets, never identity/payment/confirmation dialogs.
// Listen on the grab area, not on scrollable content or its buttons.
export function installSheetGesture(){
  if(import.meta.env.SSR)return {cancel(){},dispose(){}}
  let release:(()=>void)|undefined
  function start(e:PointerEvent){
    if(!e.isPrimary || e.pointerType!=='touch' || !(e.target instanceof Element))return
    const grip=e.target.closest<HTMLElement>('dialog[data-presentation=sheet] > :is(.heading,.ui-overlay-head)')
    const dialog=grip?.parentElement
    if(!grip || !(dialog instanceof HTMLDialogElement) || !dialog.matches('.shell dialog:modal') ||
      dialog.scrollTop>0 || e.target.closest('button,a,input,textarea,select,[role=button]'))return
    release?.()
    const id=e.pointerId, startX=e.clientX, startY=e.clientY
    let offset=0
    const controller=new AbortController(), options={signal:controller.signal}
    function stop(){
      controller.abort()
      delete dialog!.dataset.dragging
      dialog!.style.removeProperty('--sheet-pull')
      if(grip!.hasPointerCapture(id))grip!.releasePointerCapture(id)
      release=undefined
    }
    function move(event:PointerEvent){
      if(event.pointerId!==id)return
      const dy=event.clientY-startY
      if(!dialog!.isConnected || Math.abs(event.clientX-startX)>Math.max(12,dy)){stop();return}
      offset=Math.max(0,dy)
      if(offset>3 || dialog!.dataset.dragging){
        dialog!.dataset.dragging='true'
        dialog!.style.setProperty('--sheet-pull',Math.min(120,offset)+'px')
      }
    }
    function end(event:PointerEvent){
      if(event.pointerId!==id)return
      const dismiss=offset>=64 && event.clientY-startY>=64
      if(dismiss && dialog instanceof HTMLDialogElement && dialog.open)dialog.close()
      stop()
    }
    grip.setPointerCapture(id);release=stop
    grip.addEventListener('pointermove',move,options)
    grip.addEventListener('pointerup',end,options)
    for(const event of ['pointercancel','lostpointercapture'])grip.addEventListener(event,stop,options)
    dialog.addEventListener('close',stop,options);window.addEventListener('blur',stop,options)
  }
  document.addEventListener('pointerdown',start,{passive:true})
  return {cancel:()=>release?.(),dispose(){release?.();document.removeEventListener('pointerdown',start)}}
}
