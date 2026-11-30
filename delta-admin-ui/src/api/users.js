import request from '@/utils/request'

// ==================== 用户管理 ====================
export function adminUserList(params) {
  return request({ url: '/admin/user/list', method: 'get', params })
}
export function adminUserDetail(id) {
  return request({ url: `/admin/user/${id}`, method: 'get' })
}
export const adminUserCreate = data => request.post('/admin/user',data)
export const adminUserUpdate = (id,data) => request.put(`/admin/user/${id}`,data)
export const adminUserDelete = id => request.delete(`/admin/user/${id}`)
export function adminUserUpdateStatus(id, status) {
  return request({ url: `/admin/user/${id}/status`, method: 'put', params: { status } })
}
export const adminUserBatchStatus = (ids, status) => request.post('/admin/user/batch/status', { ids, status })
export const adminUserBatchDelete = ids => request.post('/admin/user/batch/delete', { ids })
export function adminUserAdjustBalance(id, data) {
  return request({ url: `/admin/user/${id}/balance`, method: 'put', data })
}
export function csUserList(params) {
  return request({ url: '/cs/user/list', method: 'get', params })
}
export function csUserDetail(id) {
  return request({ url: `/cs/user/${id}`, method: 'get' })
}
export function csUserUpdateStatus(id, status) {
  return request({ url: `/cs/user/${id}/status`, method: 'put', data: { status } })
}
