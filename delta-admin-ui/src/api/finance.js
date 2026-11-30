import request from '@/utils/request'

// ==================== 两阶段退款 ====================
export function customerRefundHistory(orderId) {
  return request({ url: `/order/${orderId}/refunds`, method: 'get' })
}
/** @param {number|string} orderId @param {import('../../../contracts/api-types').RefundCreateRequest} data */
export function customerRefundCreate(orderId, data) {
  return request({ url: `/order/${orderId}/refunds`, method: 'post', data })
}
/** @param {number|string} orderId @param {import('../../../contracts/api-types').RefundCreateRequest} data */
export function csRefundCreate(orderId, data) {
  return request({ url: `/cs/refunds/${orderId}`, method: 'post', data })
}
export function csRefundList(params) {
  return request({ url: '/cs/refunds', method: 'get', params })
}
export function csRefundDetail(id) {
  return request({ url: `/cs/refunds/${id}`, method: 'get' })
}
export function csRefundAudit(id) {
  return request({ url: `/cs/refunds/${id}/audit`, method: 'get' })
}
export function csRefundStartReview(id) {
  return request({ url: `/cs/refunds/${id}/review/start`, method: 'post' })
}
/** @param {number|string} id @param {import('../../../contracts/api-types').RefundReviewRequest} data */
export function csRefundSubmitReview(id, data) {
  return request({ url: `/cs/refunds/${id}/review`, method: 'post', data })
}
export function adminRefundList(params) {
  return request({ url: '/admin/refunds', method: 'get', params })
}
export function adminRefundDetail(id) {
  return request({ url: `/admin/refunds/${id}`, method: 'get' })
}
/** @param {number|string} id @param {import('../../../contracts/api-types').RefundDecisionRequest} [data] */
export function adminRefundApprove(id, data = {}) {
  return request({ url: `/admin/refunds/${id}/approve`, method: 'post', data })
}
/** @param {number|string} id @param {import('../../../contracts/api-types').RefundDecisionRequest} data */
export function adminRefundReject(id, data) {
  return request({ url: `/admin/refunds/${id}/reject`, method: 'post', data })
}
export function adminRefundRetry(id) {
  return request({ url: `/admin/refunds/${id}/retry`, method: 'post' })
}

// ==================== 提现管理 ====================
export function adminWithdrawList(params) {
  return request({ url: '/admin/withdraw/list', method: 'get', params })
}
export function adminWithdrawProcess(id, data) {
  return request({ url: `/admin/withdraw/${id}/process`, method: 'put', data })
}
export function adminWithdrawReject(id, reason) {
  return request({ url: `/admin/withdraw/${id}/reject`, method: 'put', params: { reason } })
}
export function depositRefundList(params) {
  return request({ url: '/cs/deposit-refunds/list', method: 'get', params })
}
export function depositRefundReview(id, data) {
  return request({ url: `/cs/deposit-refunds/${id}/review`, method: 'put', data })
}
export function depositRefundRetry(id) {
  return request({ url: `/cs/deposit-refunds/${id}/retry`, method: 'post' })
}
export function csWithdrawList(params) {
  return request({ url: '/cs/withdraw/list', method: 'get', params })
}
export function csWithdrawApprove(id, data) {
  return request({ url: `/cs/withdraw/${id}/approve`, method: 'put', data })
}
export function csWithdrawReject(id, reason) {
  return request({ url: `/cs/withdraw/${id}/reject`, method: 'put', data: { reason } })
}

// ==================== 结算台账 ====================
export function getSettlementLedger(params) {
  return request({ url: '/admin/settlements', method: 'get', params })
}
