const iconSelector = 'svg.ui-icon[data-icon]'
const controlSelector = 'button,a[href],summary,label,[role="button"],[role="link"],[role="tab"],[role="menuitem"],[role="option"],[role="switch"],[data-icon-action]'

export function installIconMotion() {
  const reduced = matchMedia('(prefers-reduced-motion: reduce)')
  const playing = new Map<SVGSVGElement,symbol>()
  function stop(icon:SVGSVGElement) {
    playing.delete(icon)
    icon.removeAttribute('data-playing')
  }
  function play(icon:SVGSVGElement) {
    if (reduced.matches) return
    if (playing.has(icon)) {
      // Commit the inactive style before replaying a rapid click. Only read
      // computed animation style; do not measure layout or delay the action.
      icon.removeAttribute('data-playing')
      if (icon.firstElementChild) void getComputedStyle(icon.firstElementChild).animationName
    }
    icon.setAttribute('data-playing','')
    // Follow the actual CSS timeline (including stagger and delayed frames).
    // A canceled previous run must never clear a newer tap.
    const run = Symbol()
    playing.set(icon,run)
    const animations = icon.getAnimations({subtree:true})
      .filter(a => a instanceof CSSAnimation && a.animationName.startsWith('icon-'))
    void Promise.allSettled(animations.map(a => a.finished)).then(() => {
      if (playing.get(icon) === run) stop(icon)
    })
  }
  function click(event:MouseEvent) {
    if (reduced.matches || !(event.target instanceof Element) || event.button !== 0 ||
      event.metaKey || event.ctrlKey || event.altKey || event.shiftKey) return
    const owner = event.target.closest(controlSelector)
    if (!owner || owner.closest(':disabled,[aria-disabled="true"],[inert]')) return
    // Changed tabs play on route commit, including browser back/forward. A
    // tap on the selected tab replays without disturbing the existing history.
    if (owner.closest('.tabbar') && !owner.querySelector('[data-icon$="-active"]')) return
    if (owner.matches(iconSelector)) play(owner as SVGSVGElement)
    else for (const icon of owner.querySelectorAll<SVGSVGElement>(iconSelector))
      if (icon.parentElement?.closest(controlSelector) === owner) play(icon)
  }
  function clear() { for (const icon of playing.keys()) stop(icon) }
  document.addEventListener('click',click,{capture:true,passive:true})
  reduced.addEventListener('change',clear)
  return {play,dispose() {
    document.removeEventListener('click',click,true)
    reduced.removeEventListener('change',clear)
    clear()
  }}
}
