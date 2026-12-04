import request from '@/utils/request'

const reports = Object.freeze({
  customers: '/admin/ops-analytics/customers',
  coupons: '/admin/ops-analytics/coupons',
  refunds: '/admin/ops-analytics/refunds'
})

export function getAnalyticsTopic(topic, params) {
  if (!Object.prototype.hasOwnProperty.call(reports, topic)) throw new Error('未知分析专题')
  return request.get(reports[topic], { params, silent: true })
}
// 风控复核与白名单维护走不同业务入口；除新增外均以服务端记录编号定位。
export function mutateRisk(mode, row, payload) {
  if (mode === 'add') return request.post('/admin/grab-risk/whitelist', payload, { silent: true })
  const id = String(row?.id ?? '')
  if (!/^[1-9]\d*$/.test(id)) throw new Error('缺少有效的风控记录 ID')
  if (mode === 'review') return request.post(`/admin/grab-risk/events/${id}/review`, payload, { silent: true })
  if (mode === 'edit') return request.put(`/admin/grab-risk/whitelist/${id}`, payload, { silent: true })
  if (mode === 'remove') return request.delete(`/admin/grab-risk/whitelist/${id}`, { silent: true })
  throw new Error('未知风控操作')
}
export function getRiskOverview(params) { return request.get('/admin/grab-risk/overview', { params, silent: true }) }
export function getRiskEvents(params) { return request.get('/admin/grab-risk/events', { params, silent: true }) }
export function getRiskWhitelist(params) { return request.get('/admin/grab-risk/whitelist', { params, silent: true }) }
