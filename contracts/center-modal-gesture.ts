/** Drag the heading, never a form/scroll surface. Dismiss through the owner's
 * normal cancel control (never close a native dialog or resolve a promise here). */
export function installCenterDrag(heading: string, surface: string, cancel: string) {
  const media = matchMedia('(prefers-reduced-motion: reduce)')
  // One capability check per client. No animated filter or full-page layer on constrained devices.
  const nav = navigator as Navigator & {deviceMemory?:number;connection?:{saveData?:boolean}}
  document.documentElement.toggleAttribute('data-center-lite',
    (nav.deviceMemory ?? Infinity)<=4 || (nav.hardwareConcurrency || Infinity)<=4 || !!nav.connection?.saveData)
  let stop: (() => void) | undefined
  const down = (e: PointerEvent) => {
    if (stop || !e.isPrimary || e.button !== 0 || media.matches || !(e.target instanceof Element)) return
    if (e.target.closest('button,a,input,select,textarea,[contenteditable=true]')) return
    const grip = e.target.closest<HTMLElement>(heading)
    const panel = grip?.closest<HTMLElement>(surface)
    const canCancel = () => {
      if (!panel?.isConnected || !panel.matches(surface) || panel.closest('[inert],[aria-hidden=true],[aria-busy=true],.is-closing')) return
      const button = panel.querySelector<HTMLButtonElement>(cancel)
      if (button && !button.disabled && button.getClientRects().length) return button
    }
    if (!grip || !panel || !canCancel()) return
    let y = 0, last = e.clientY, time = e.timeStamp, speed = 0, started = false
    const end = () => {
      window.removeEventListener('pointermove',move)
      window.removeEventListener('pointerup',up)
      window.removeEventListener('pointercancel',abort)
      window.removeEventListener('blur',end)
      grip.removeEventListener('lostpointercapture',abort)
      if (grip.hasPointerCapture(e.pointerId)) grip.releasePointerCapture(e.pointerId)
      panel.style.removeProperty('--center-y')
      panel.style.removeProperty('--center-x')
      panel.style.removeProperty('--center-drag-scale')
      delete panel.dataset.centerDragging
      stop = undefined
    }
    const abort = (p: PointerEvent) => { if (p.pointerId === e.pointerId) end() }
    const move = (p: PointerEvent) => {
      if (p.pointerId !== e.pointerId) return
      if (!canCancel()) { end(); return }
      const dy = p.clientY - e.clientY, dx = p.clientX - e.clientX
      if (!started && Math.hypot(dx,dy) < 8) return
      if (!started) { started=true; grip.setPointerCapture(e.pointerId); panel.dataset.centerDragging='' }
      y=dy; speed=(p.clientY-last)/Math.max(1,p.timeStamp-time); last=p.clientY;time=p.timeStamp
      const resist=(n:number) => Math.sign(n)*46*(1-1/(1+Math.abs(n)*.55/46))
      panel.style.setProperty('--center-x',resist(dx)+'px')
      panel.style.setProperty('--center-y',(dy>0?dy*.86:resist(dy))+'px')
      panel.style.setProperty('--center-drag-scale',String(1-.06*Math.min(1,Math.max(0,dy)/240)))
    }
    const up = (p: PointerEvent) => {
      if (p.pointerId !== e.pointerId) return
      const button=started && y>0 && (y>110 || (p.timeStamp-time<90 && y+speed*250>260)) ? canCancel() : undefined
      end()
      button?.click()
    }
    stop=end
    window.addEventListener('pointermove',move)
    window.addEventListener('pointerup',up)
    window.addEventListener('pointercancel',abort)
    window.addEventListener('blur',end)
    grip.addEventListener('lostpointercapture',abort)
  }
  const reset = () => stop?.()
  document.addEventListener('pointerdown',down)
  document.addEventListener('close',reset,true)
  media.addEventListener('change',reset)
  return () => {
    reset();document.removeEventListener('pointerdown',down)
    document.removeEventListener('close',reset,true);media.removeEventListener('change',reset)
  }
}
