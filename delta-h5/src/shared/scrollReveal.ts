const LIST_ITEM_SELECTOR = [
  'main article.card',
  'main .product-card',
  'main .player-card',
  'main .rank-row',
  'main .feed-row',
  'main .podium-card',
  'main .review-card',
  'main .record-card',
  'main .record-row',
  'main .inbox-item',
  'main .coupon-card',
  'main .wallet-row',
  'main .list-card',
].join(',')

export function installListScrollReveal(rootSelector = '#app'): () => void {
  if (typeof window === 'undefined' || typeof IntersectionObserver === 'undefined') return () => {}
  if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return () => {}
  const root = document.querySelector(rootSelector)
  if (!root) return () => {}

  let batchIndex = 0
  let batchTimer: number | undefined

  const reveal = (el: HTMLElement) => {
    if (el.dataset.srState === 'shown') return
    el.dataset.srState = 'shown'
    const delay = Math.min(batchIndex++, 5) * 28
    el.style.setProperty('--sr-delay', `${delay}ms`)
    el.classList.remove('sr-pending')
    el.classList.add('sr-visible')
    if (batchTimer) window.clearTimeout(batchTimer)
    batchTimer = window.setTimeout(() => { batchIndex = 0 }, 160)
  }

  const io = new IntersectionObserver(
    entries => {
      for (const entry of entries) {
        if (entry.isIntersecting || entry.boundingClientRect.top <= window.innerHeight) {
          const target = entry.target as HTMLElement
          io.unobserve(target)
          reveal(target)
        }
      }
    },
    { rootMargin: '0px 0px -16px 0px', threshold: 0.02 },
  )

  const register = (el: HTMLElement) => {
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

  const scan = (node: ParentNode) => {
    if (node instanceof HTMLElement && node.matches(LIST_ITEM_SELECTOR)) {
      register(node)
    }
    node.querySelectorAll<HTMLElement>(LIST_ITEM_SELECTOR).forEach(register)
  }

  let raf = 0
  const pendingRoots = new Set<ParentNode>()
  const schedule = (node: ParentNode) => {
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
