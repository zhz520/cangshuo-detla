// Older WebViews lack ResizeObserver. List DOM updates still tell us when a saved
// scroll position can fit; callers own the same timeout and cancellation on either path.
export function observeScrollArea(area: HTMLElement, check: () => void) {
  if (typeof ResizeObserver === 'function') {
    const observer = new ResizeObserver(check)
    observer.observe(area)
    return observer
  }
  const observer = new MutationObserver(check)
  observer.observe(area, {childList: true, subtree: true})
  return observer
}
