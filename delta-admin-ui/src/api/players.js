import request from '@/utils/request'

// ==================== 打手管理 ====================
export function adminPlayerList(params, config = {}) {
  return request({ ...config, url: '/admin/player/list', method: 'get', params })
}
export function adminPlayerDetail(id) {
  return request({ url: `/admin/player/${id}`, method: 'get' })
}
export function adminPlayerTransactions(id, params) {
  return request({ url: `/admin/player/${id}/transactions`, method: 'get', params })
}
export function adminPlayerDeposits(id) {
  return request({ url: `/admin/player/${id}/deposits`, method: 'get' })
}
export function adminSetPlayerDepositAmount(id, amount) {
  return request({ url: `/admin/player/${id}/deposit-amount`, method: 'put', data: { amount } })
}
export function adminPlayerDepositList(params) {
  return request({ url: '/admin/player/deposits', method: 'get', params })
}
export function adminPlayerApprove(id, levelId) {
  return request({ url: `/admin/player/${id}/approve`, method: 'put', params: levelId == null ? undefined : { levelId } })
}
export function adminPlayerReject(id, reason) {
  return request({ url: `/admin/player/${id}/reject`, method: 'put', params: { reason } })
}
export function adminPlayerUpdateStatus(id, status) {
  return request({ url: `/admin/player/${id}/status`, method: 'put', params: { status } })
}
export function adminPlayerFreeze(id, data) {
  return request({ url: `/admin/player/${id}/freeze`, method: 'put', data })
}
export function adminPlayerUnfreeze(id) {
  return request({ url: `/admin/player/${id}/unfreeze`, method: 'put' })
}
export function adminPlayerDelete(id) {
  return request({ url: `/admin/player/${id}`, method: 'delete' })
}
export const adminPlayerBatchApprove = ids => request.post('/admin/player/batch/approve', { ids })
export const adminPlayerBatchReject = (ids, reason) => request.post('/admin/player/batch/reject', { ids, reason })
export const adminPlayerBatchLevel = (ids, levelId) => request.post('/admin/player/batch/level', { ids, levelId })
export const adminPlayerBatchUnfreeze = ids => request.post('/admin/player/batch/unfreeze', { ids })
/** @param {number|string} id @param {import('../../../contracts/api-types').PlayerAdminUpdateRequest} data */
export function adminPlayerUpdate(id, data) {
  return request({ url: `/admin/player/${id}`, method: 'put', data })
}
export function adminReviewList(params) {
  return request({ url: '/admin/review/list', method: 'get', params })
}
export function adminReviewDelete(id) {
  return request({ url: `/admin/review/${id}`, method: 'delete' })
}
export function csPlayerList(params, config = {}) {
  return request({ ...config, url: '/cs/player/list', method: 'get', params })
}
export function csPlayerDetail(id) {
  return request({ url: `/cs/player/${id}`, method: 'get' })
}
export function csPlayerTransactions(id, params) {
  return request({ url: `/cs/player/${id}/transactions`, method: 'get', params })
}
export function csPlayerAudit(id, status, rejectReason) {
  return request({ url: `/cs/player/${id}/audit`, method: 'put', data: { status, rejectReason } })
}
export function csPlayerFreeze(id, data) {
  return request({ url: `/cs/player/${id}/freeze`, method: 'put', data })
}
export function csPlayerUnfreeze(id) {
  return request({ url: `/cs/player/${id}/unfreeze`, method: 'put' })
}
export function csPlayerUpdateNickname(id, nickname) {
  return request({ url: `/cs/player/${id}/nickname`, method: 'put', data: { nickname } })
}

// ==================== 打手等级 ====================
export const playerLevelList = () => request({url:'/admin/player-level/list',method:'get'})
export const playerLevelCreate = data => request({url:'/admin/player-level',method:'post',data})
export const playerLevelUpdate = (id,data) => request({url:`/admin/player-level/${id}`,method:'put',data})
export const playerLevelDelete = id => request({url:`/admin/player-level/${id}`,method:'delete'})

// ==================== 打手展示布局 ====================
export const getPlayerLayoutSettings = () => request({url:'/admin/player-layout',method:'get'})
export const savePlayerLayoutSettings = layout => request({url:'/admin/player-layout',method:'put',data:{layout}})
