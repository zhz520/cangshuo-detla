const LIST_ITEM_SELECTOR = [
  '.el-table__body tbody tr',
  '.media-grid .media-card',
  '.banner-list .banner-item',
  '.card-list > .el-card',
].join(',')

export function installListScrollReveal(rootSelector = '#app-root') {
  if (typeof window === 'undefined' || typeof IntersectionObserver === 'undefined') return () => {}
  if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return () => {}
  const root = document.querySelector(rootSelector)
  if (!root) return () => {}

  let batchIndex = 0
  let batchTimer = 0

  const reveal = el => {
    if (el.dataset.srState === 'shown') return
    el.dataset.srState = 'shown'
    const delay = Math.min(batchIndex++, 5) * 24
    el.style.setProperty('--sr-delay', `${delay}ms`)
    el.classList.remove('sr-pending')
    el.classList.add('sr-visible')
    if (batchTimer) window.clearTimeout(batchTimer)
    batchTimer = window.setTimeout(() => { batchIndex = 0 }, 150)
  }

  const io = new IntersectionObserver(
    entries => {
      for (const entry of entries) {
        if (entry.isIntersecting || entry.boundingClientRect.top <= window.innerHeight) {
          const target = entry.target
          io.unobserve(target)
          reveal(target)
        }
      }
    },
    { rootMargin: '0px 0px -12px 0px', threshold: 0.02 },
  )

  const register = el => {
    if (el.dataset.srState) return
    const rect = el.getBoundingClientRect()
    if (rect.height === 0 || rect.top <= window.innerHeight + 16) {
      el.dataset.srState = 'shown'
      return
    }
    el.dataset.srState = 'pending'
    el.classList.add('sr-pending')
    io.observe(el)
  }

  const scan = node => {
    if (node instanceof HTMLElement && node.matches(LIST_ITEM_SELECTOR)) {
      register(node)
    }
    if (node.querySelectorAll) {
      node.querySelectorAll(LIST_ITEM_SELECTOR).forEach(register)
    }
  }

  let raf = 0
  const pendingRoots = new Set()
  const schedule = node => {
    pendingRoots.add(node)
    if (raf) return
    raf = window.requestAnimationFrame(() => {
      raf = 0
      pendingRoots.forEach(scan)
      pendingRoots.clear()
    })
  }

  const mo = new MutationObserver(mutations => {
    for (const m of mutations) {
      for (const added of m.addedNodes) {
        if (added instanceof HTMLElement) schedule(added)
      }
    }
  })

  scan(root)
  mo.observe(root, { childList: true, subtree: true })

  return () => {
    mo.disconnect()
    io.disconnect()
    if (raf) window.cancelAnimationFrame(raf)
    if (batchTimer) window.clearTimeout(batchTimer)
  }
}
