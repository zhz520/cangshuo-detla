import request from '@/utils/request'

// ==================== 订单管理 ====================
export const adminOrderCreateManual = data => request.post('/admin/order/manual', data)
export const adminOrderEditRemark = (id, data) => request.put('/admin/order/' + id + '/remark', data)
export const adminOrderDelete = id => request.delete('/admin/order/' + id)
// 批量运营动作按所选订单编号提交同一个操作，由服务端判断各订单是否允许变更。
export const adminOrderBatch = data => request.post('/admin/order/batch', data)
export const orderProductOptions = id => request.get('/app/product/' + id + '/skus')
export function adminOrderList(params, config = {}) {
  return request({ ...config, url: '/admin/order/list', method: 'get', params })
}
export function adminOrderDetail(id) {
  return request({ url: `/admin/order/${id}`, method: 'get' })
}
export function adminOrderAssign(orderId, playerId) {
  return request({ url: `/admin/order/${orderId}/assign/${playerId}`, method: 'post' })
}
export function adminOrderReassignCs(orderId, csId) {
  return request({ url: '/admin/order/' + orderId + '/cs', method: 'put', data: { csId } })
}
export function csOrderAssign(orderId, playerId) {
  return request({ url: `/cs/order/${orderId}/assign/${playerId}`, method: 'post' })
}
export const releaseOrderAssignment = (admin, id, input) =>
  request.post(`/${admin ? 'admin' : 'cs'}/order/${id}/assign/release`, input)
export function adminOrderRefund(orderId) {
  return request({ url: `/admin/order/${orderId}/refund`, method: 'post' })
}
export function adminOrderConfirm(orderId) {
  return request({ url: `/admin/order/${orderId}/confirm`, method: 'post' })
}
export function csOrderRefund(orderId) {
  return request({ url: `/cs/order/${orderId}/refund`, method: 'post' })
}

export function csOrderConfirm(orderId) {
  return request({ url: `/cs/order/${orderId}/confirm`, method: 'post' })
}
export function csOrderList(params, config = {}) {
  return request({ ...config, url: '/cs/order/list', method: 'get', params })
}

// ==================== 投诉管理 ====================
export function csComplaintList(params) {
  return request({ url: '/cs/complaint/list', method: 'get', params })
}
export function csComplaintProcess(id, remark) {
  return request({ url: `/cs/complaint/${id}/process`, method: 'put', data: { remark } })
}
export function csComplaintResolve(id, data) {
  return request({ url: `/cs/complaint/${id}/resolve`, method: 'put', data })
}
export function csComplaintCreate(data) {
  return request({ url: '/cs/complaint/create', method: 'post', data })
}

// 客服端投诉详情
export function csComplaintDetail(id) {
  return request({ url: `/cs/complaint/${id}`, method: 'get' })
}

// ==================== 订单详情 / 进度 ====================
export function csOrderDetail(id) {
  return request({ url: `/cs/order/${id}`, method: 'get' })
}
export function csOrderProgress(id) {
  return request({ url: `/cs/order/${id}/progress`, method: 'get' })
}
export function adminOrderProgress(id) {
  return request({ url: `/admin/order/${id}/progress`, method: 'get' })
}

// ==================== 换人申请 ====================
export function csReplaceList(params) {
  return request({ url: '/cs/replace/list', method: 'get', params })
}
export function csReplaceApprove(id, data = {}) {
  return request({ url: `/cs/replace/${id}/approve`, method: 'put', data })
}
export function csReplaceReject(id, remark) {
  return request({ url: `/cs/replace/${id}/reject`, method: 'put', data: { remark } })
}

// ==================== 接力申请 ====================
export function csRelayList(params) {
  return request({ url: '/cs/relay/list', method: 'get', params })
}
export function csRelayApprove(id, newPlayerId) {
  return request({ url: `/cs/relay/${id}/approve`, method: 'post', data: { newPlayerId } })
}
export function csRelayReject(id, reason) {
  return request({ url: `/cs/relay/${id}/reject`, method: 'post', data: reason ? { reason } : {} })
}
