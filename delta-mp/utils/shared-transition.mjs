const SHARED_NAME = 'delta-shared-media'
let generation = 0

function nextPaint(win) {
  // Rendering is paused during the View Transition update callback; rAF would
  // deadlock the DOM-update phase. Let Vue commit with a zero-delay task.
  return new Promise(resolve => win.setTimeout(resolve, 0))
}

function resolveMediaSrc(el) {
  if (!el) return ''
  const img = el.tagName === 'IMG' ? el : el.querySelector?.('img')
  if (img?.currentSrc || img?.src) return img.currentSrc || img.src
  const bg = el.querySelector?.('div[style*="background-image"]')?.style?.backgroundImage || el.style?.backgroundImage || ''
  const m = bg.match(/url\(["']?([^"')]+)["']?\)/)
  return m ? m[1] : ''
}

async function runFlipFallback({ source, targetSelector, navigate, doc, win, current }) {
  const sourceRect = source?.getBoundingClientRect?.()
  const sourceURL = resolveMediaSrc(source)
  const sourceRadius = source ? win.getComputedStyle?.(source)?.borderRadius || '12px' : '12px'
  await navigate()
  if (current !== generation || !sourceRect || !sourceRect.width || !sourceRect.height || !sourceURL) return
  let target = null
  for (let i = 0; i < 20; i += 1) {
    target = doc.querySelector(targetSelector)
    if (target) {
      const r = target.getBoundingClientRect()
      if (r.width > 0 && r.height > 0) break
    }
    await new Promise(resolve => win.setTimeout(resolve, 16))
  }
  if (current !== generation || !target) return
  const targetRect = target.getBoundingClientRect()
  if (!targetRect.width || !targetRect.height) return
  const targetRadius = win.getComputedStyle?.(target)?.borderRadius || '22px'
  const layer = doc.createElement('img')
  layer.src = sourceURL
  layer.alt = ''
  Object.assign(layer.style, {
    position: 'fixed',
    left: targetRect.left + 'px',
    top: targetRect.top + 'px',
    width: targetRect.width + 'px',
    height: targetRect.height + 'px',
    objectFit: 'cover',
    borderRadius: targetRadius,
    margin: '0',
    zIndex: '9999',
    pointerEvents: 'none',
    transformOrigin: 'top left',
    willChange: 'transform, border-radius'
  })
  const dx = sourceRect.left - targetRect.left
  const dy = sourceRect.top - targetRect.top
  const sx = sourceRect.width / targetRect.width
  const sy = sourceRect.height / targetRect.height
  const prevVis = target.style.visibility
  target.style.visibility = 'hidden'
  doc.body.appendChild(layer)
  try {
    const anim = layer.animate?.(
      [
        { transform: `translate3d(${dx}px, ${dy}px, 0) scale(${sx}, ${sy})`, borderRadius: sourceRadius },
        { transform: 'translate3d(0, 0, 0) scale(1, 1)', borderRadius: targetRadius }
      ],
      { duration: 340, easing: 'cubic-bezier(.21,.8,.2,1)', fill: 'both' }
    )
    if (anim?.finished) await anim.finished
  } catch (_) {
    // Fall back cleanly if WAAPI is unavailable
  } finally {
    layer.remove()
    target.style.visibility = prevVis
  }
}

/** Morph the clicked media element into the destination page element without double layers or size jumps. */
export function navigateWithSharedMedia({ source, targetSelector, navigate, doc = document, win = window }) {
  const current = ++generation
  if (!source?.style || win.matchMedia?.('(prefers-reduced-motion: reduce)').matches) {
    return navigate()
  }
  const start = doc.startViewTransition?.bind(doc)
  if (!start) {
    return runFlipFallback({ source, targetSelector, navigate, doc, win, current })
  }
  const root = doc.documentElement
  const sourceName = source.style.viewTransitionName
  let target
  let targetName = ''
  let started = false
  const run = () => {
    if (!started) { started = true; return navigate() }
    return Promise.resolve()
  }
  const cleanup = () => {
    if (current !== generation) return
    if (source.style.viewTransitionName === SHARED_NAME) source.style.viewTransitionName = sourceName || ''
    if (target && target.style.viewTransitionName === SHARED_NAME) target.style.viewTransitionName = targetName
    delete root.dataset.deltaView
    target = null
  }
  source.style.viewTransitionName = SHARED_NAME
  root.dataset.deltaView = 'shared'
  let transition
  try {
    transition = start(async () => {
      const result = await run()
      for (let i = 0; i < 30; i += 1) {
        target = doc.querySelector(targetSelector)
        if (target) break
        await new Promise(resolve => win.setTimeout(resolve, 16))
      }
      if (target) {
        targetName = target.style.viewTransitionName
        target.style.viewTransitionName = SHARED_NAME
      }
      await nextPaint(win)
      return result
    })
  } catch (_) {
    cleanup()
    return run()
  }
  transition.finished.then(cleanup, cleanup)
  return transition.updateCallbackDone
}
