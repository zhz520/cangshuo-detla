// 为未显式声明权限的管理路由提供默认权限，PC 与工作人员 H5 共用规范路径。
export function permissionFor(path) {
  if (/^\/product(?:\/|$)/.test(path)) return 'product.manage'
  if (['/platform/features', '/platform/themes', '/platform/updates'].includes(path)) return 'system.manage'
  if (/^\/system(?:\/|$)/.test(path)) return 'system.manage'
  // Reviews are a staff-role surface, not access to the underlying orders.
  if (path === '/order/reviews') return null
  if (/^\/order(?:\/|$)/.test(path)) return 'order.read'
  if (/^\/player(?:\/|$)/.test(path) || path === '/player-level') return 'player.manage'
  if (/^\/user(?:\/|$)/.test(path)) return 'user.read'
  if (/^\/statistics(?:\/|$)/.test(path) || ['/settlements', '/rewards', '/platform/income-analysis'].includes(path)) return 'finance.read'
  if (path === '/withdraw') return 'withdraw.review'
  if (path === '/deposit-refunds') return 'withdraw.review'
  if (path === '/refund') return 'order.refund'
  if (['/complaint', '/fulfillment-review'].includes(path)) return 'order.manage'
  if (/^\/chat(?:\/|$)/.test(path)) return 'chat.manage'
  return null
}
