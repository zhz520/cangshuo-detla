export const orderStatusMap = {
  PENDING_PAYMENT: '待支付', PAID: '待接单', ASSIGNED: '已指派', ACCEPTED: '已接单',
  WAITING_TEAMMATE: '组队中', IN_PROGRESS: '进行中', COMPLETED: '待确认',
  CONFIRMED: '已完成', REVIEWED: '已评价', CANCELLED: '已取消',
  REFUNDING: '退款中', REFUNDED: '已退款', DISPUTED: '争议中', ARBITRATED: '已仲裁'
}
const orderTagTypeMap = {
  PENDING_PAYMENT: 'info', PAID: '', IN_PROGRESS: 'warning', COMPLETED: 'success',
  CONFIRMED: 'success', CANCELLED: 'info', REFUNDING: 'danger', DISPUTED: 'danger'
}
export function orderTagType(s) { return orderTagTypeMap[s] || '' }


export function formatTime(t) {
  if (!t) return ''
  return t.replace('T', ' ').substring(0, 19)
}

export function progressNodeType(p) {
  const s = (p.toStatus || '').toUpperCase()
  if (s === 'CONFIRMED' || s === 'COMPLETED') return 'success'
  if (s === 'CANCELLED' || s === 'REFUNDED' || s === 'DISPUTED') return 'danger'
  if (s === 'IN_PROGRESS') return 'warning'
  return 'primary'
}
