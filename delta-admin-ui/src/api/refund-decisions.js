import request from '@/utils/request'

// Both staff roles use the same explicit-grant, order-scoped decision endpoints.
/** @param {number|string} id @param {import('../../../contracts/api-types').RefundDecisionRequest} [data] */
export function approveRefund(id, data = {}) {
  return request({ url: `/cs/refunds/${id}/approve`, method: 'post', data })
}

/** @param {number|string} id @param {import('../../../contracts/api-types').RefundDecisionRequest} data */
export function rejectRefund(id, data) {
  return request({ url: `/cs/refunds/${id}/reject`, method: 'post', data })
}

export function retryRefund(id) {
  return request({ url: `/cs/refunds/${id}/retry`, method: 'post' })
}
