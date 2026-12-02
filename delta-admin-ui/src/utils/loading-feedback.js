import { reactive } from 'vue'

export const loadingFeedback = reactive({ requests: 0, destination: '', routeError: null, readError: null })

// Count foreground reads by the outlet that started them, never by the outlet
// that happens to be mounted when they finish. Polls have their own owner.
export const pendingReads = reactive(new Map())
export async function withPageRead(path, work) {
  pendingReads.set(path, (pendingReads.get(path) || 0) + 1)
  try { return await work() }
  finally {
    const remaining = pendingReads.get(path) - 1
    if (remaining) pendingReads.set(path, remaining)
    else pendingReads.delete(path)
  }
}

export function beginNavigation(to) {
  loadingFeedback.destination = to.fullPath
  loadingFeedback.routeError = null
  loadingFeedback.readError = null
}

export function finishNavigation(to) {
  // An older cancelled navigation must not finish a newer navigation's progress.
  if (loadingFeedback.destination === to.fullPath) loadingFeedback.destination = ''
}

export function failNavigation(error, to) {
  if (loadingFeedback.destination && loadingFeedback.destination !== to?.fullPath) return
  loadingFeedback.destination = ''
  loadingFeedback.routeError = { path: to?.fullPath || '/', message: error?.message || '页面加载失败' }
}
