// Display only; action visibility and authorization continue to use the server code.
const labels: Record<string, string> = {
  INVITED: '待接受', ACCEPTED: '在队', REJECTED: '已拒绝', CANCELLED: '已撤回或作废',
  REMOVED: '已移除', REVOKED: '已撤回', EXPIRED: '已过期', REPLACED: '已退出', RELEASED: '已退出', SETTLED: '已结算',
}
export function memberStatusLabel(code?: string) {
  return code ? labels[code] ?? code : '—'
}
