export const taskPaths = Object.freeze({
  ASSIGN: '/order/list', REFUND: '/refund', COMPLAINT: '/complaint',
  WITHDRAW: '/withdraw', RELAY: '/fulfillment-review', REPLACE: '/fulfillment-review', MATERIAL: '/material-review',
  ENROLLMENT: '/player', IDENTITY: '/user/identity-review', PRIVACY: '/privacy-requests',
  CHAT: '/chat/service', UPDATE: '/platform/updates', MAINTENANCE: '/platform/updates'
})

// Reading an identity task is not a decision. Replace only its unread share
// with outstanding applications; all other categories keep their unread semantics.
export function workbenchBadges(summary) {
  const menu = {}
  let top = summary?.unread || 0
  for (const category of summary?.categories || []) {
    const identity = category.kind === 'IDENTITY'
    const count = identity ? summary.pendingIdentityReviewCount : category.unread
    if (identity) top += count - category.unread
    const path = taskPaths[category.kind]
    if (path && count && category.kind !== 'CHAT') menu[path] = (menu[path] || 0) + count
  }
  return { top, menu }
}

export function taskLocation(task) {
  const path = taskPaths[task.kind]
  if (!path) return null
  if (task.kind === 'UPDATE' || task.kind === 'MAINTENANCE') return { path }
  if (task.kind === 'CHAT') return { path, query: { sessionId: task.id } }
  if (task.kind === 'REFUND') return { path, query: { orderNo: task.reference } }
  if (task.kind === 'ASSIGN') return { path, query: { orderNo: task.reference, status: task.state } }
  if (task.kind === 'RELAY' || task.kind === 'REPLACE') {
    return { path, query: { type: task.kind.toLowerCase(), taskId: task.id } }
  }
  return { path, query: { taskId: task.id } }
}
