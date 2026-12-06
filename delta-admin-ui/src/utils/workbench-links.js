export const taskPaths = Object.freeze({
  ASSIGN: '/order/list', REFUND: '/refund', COMPLAINT: '/complaint',
  WITHDRAW: '/withdraw', RELAY: '/fulfillment-review', REPLACE: '/fulfillment-review', MATERIAL: '/material-review',
  ENROLLMENT: '/player', IDENTITY: '/user/identity-review', PRIVACY: '/privacy-requests',
  CHAT: '/chat/service', DEPOSIT_REFUND: '/deposit-refunds', GRAB_RISK: '/grab-risk',
  UPDATE: '/platform/updates', MAINTENANCE: '/platform/updates'
})

const pendingQueues = new Set(['IDENTITY', 'PRIVACY', 'REFUND', 'COMPLAINT', 'ENROLLMENT', 'WITHDRAW',
  'DEPOSIT_REFUND', 'RELAY', 'REPLACE', 'GRAB_RISK'])
const countOf = value => Number.isSafeInteger(value) && value > 0 ? value : 0

export function workbenchBadges(summary, visible = () => true) {
  const menu = {}
  let top = 0
  for (const category of summary?.categories || []) {
    const path = taskPaths[category.kind]
    if (!path || !visible(path)) continue
    const count = countOf(pendingQueues.has(category.kind) ? category.pending : category.unread)
    top += count
    // CHAT tasks are overdue replies, not unread conversations. The latter have their own entry.
    const navCount = category.kind === 'CHAT' ? countOf(summary.chatUnreadSessions) : count
    if (navCount) menu[path] = (menu[path] || 0) + navCount
  }
  return { top, menu }
}

// 按待办类型传递会话、订单或审核记录定位参数，落地页仍按当前账号读取数据。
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
