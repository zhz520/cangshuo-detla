// 管理员与客服走独立前缀；撤回、移除以队伍成员记录 ID 定位，不能传打手账号 ID。
import request from '@/utils/request'

function root(admin, id) {
  return (admin ? '/admin' : '/cs') + '/order/' + id + '/teammates'
}
export const orderTeamRoster = (admin, id) => request({ url: root(admin, id), silent: true })
export const orderTeamCandidates = (admin, id, params) => request({ url: root(admin, id) + '/candidates', params, silent: true })
export const orderTeamInvite = (admin, id, data) => request({ url: root(admin, id) + '/invite', method: 'post', data, silent: true })
export const orderTeamRevoke = (admin, id, memberId) => request({ url: root(admin, id) + '/' + memberId + '/revoke', method: 'post', silent: true })
export const orderTeamRemove = (admin, id, memberId, reason) => request({ url: root(admin, id) + '/' + memberId + '/remove', method: 'post', data: { reason }, silent: true })
export const orderTeamDirect = (admin, id, data) => request({ url: root(admin, id) + '/direct', method: 'post', data, silent: true })
export const orderTeamPrimary = (admin, id, data) => request({ url: root(admin, id) + '/primary', method: 'post', data, silent: true })
export const orderPrimaryCandidates = (admin, id, params) => request({ url: root(admin, id) + '/primary/candidates', params, silent: true })
