// 公众号授权回传按 state 完成；后续账号、素材与菜单操作按当前选定公众号发起。
import request from '@/utils/request'

const openPlatformUrl = '/admin/wechat/accounts/open-platform'
export const getWechatOpenStatus = () => request({ url: openPlatformUrl + '/status', method:'get', silent:true, timeout:22000 })
export const startWechatOpenAuthorization = () => request({ url: openPlatformUrl + '/start', method:'post', data:{}, silent:true, timeout:22000 })
export const completeWechatOpenAuthorization = state => request({ url: openPlatformUrl + '/complete', method:'post', data:{state}, silent:true, timeout:22000 })

export function getWechatAccounts() {
  return request({ url: '/admin/wechat/accounts', method: 'get' })
}

export function saveWechatAccount(data) {
  return request({ url: '/admin/wechat/accounts', method: 'post', data })
}

export function deleteWechatAccount(id) {
  return request({ url: `/admin/wechat/accounts/${id}`, method: 'delete' })
}

export function getWechatTemplateCatalog(id) {
  return request({ url: `/admin/wechat/accounts/${id}/templates`, method: 'get' })
}

export function setWechatDisplayField(account, template, fieldKey) {
  return request({url:`/admin/wechat/accounts/${encodeURIComponent(account)}/templates/${encodeURIComponent(template)}/display-field`,method:'put',data:{fieldKey}})
}

export function syncWechatTemplates(id) {
  return request({ url: `/admin/wechat/accounts/${id}/templates/sync`, method: 'post', data: {} })
}

export const provisionWechatTemplates = (id,data) => request({url:`/admin/wechat/accounts/${id}/templates/provision`,method:'post',data})
export const getNoticeSender = () => request({ url:'/admin/wechat/notification-sender', method:'get' })
export const changeNoticeSender = choice => request({ url:'/admin/wechat/notification-sender', method:'put', data:choice })

export function saveWechatTemplate(id, data) {
  return request({ url: `/admin/wechat/accounts/${id}/templates`, method: 'put', data })
}

export function deleteWechatTemplate(id, role, scenario) {
  return request({ url: `/admin/wechat/accounts/${id}/templates/${role}/${scenario}`, method: 'delete', data: {} })
}

export function getWechatReadiness(id) {
  return request({ url: `/admin/wechat/accounts/${id}/readiness`, method: 'get' })
}

export function getWechatCustomCopy() {
  return request({ url: '/admin/wechat/custom-copy', method: 'get' })
}

export function saveWechatCustomCopy(data) {
  return request({ url: '/admin/wechat/custom-copy', method: 'put', data })
}

export function getWechatRecipients() {
  return request({ url: '/admin/wechat/recipients', method: 'get' })
}

export function getWechatMenu(id) {
  return request({ url: `/admin/wechat/accounts/${id}/menu`, method: 'get' })
}

export function saveWechatMenu(id, data) {
  return request({ url: `/admin/wechat/accounts/${id}/menu`, method: 'post', data })
}

export function publishWechatMenu(id, data) {
  return request({ url: `/admin/wechat/accounts/${id}/menu/publish`, method: 'post', data })
}

export function importWechatMenu(id) {
  return request({ url: `/admin/wechat/accounts/${id}/menu/import`, method: 'post', data: {} })
}

export function getWechatAutoReplies(id) {
  return request({ url: `/admin/wechat/accounts/${id}/autoreplies`, method: 'get' })
}

export function saveWechatAutoReply(id, ruleId, data) {
  return request({ url: ruleId ? `/admin/wechat/accounts/${id}/autoreplies/${ruleId}` : `/admin/wechat/accounts/${id}/autoreplies`, method: ruleId ? 'put' : 'post', data })
}

export function deleteWechatAutoReply(id, ruleId) {
  return request({ url: `/admin/wechat/accounts/${id}/autoreplies/${ruleId}`, method: 'delete', data: {} })
}

export function getWechatQrCodes(id) {
  return request({ url: `/admin/wechat/accounts/${id}/qrcodes`, method: 'get' })
}

export function createWechatQrCode(id, data) {
  return request({ url: `/admin/wechat/accounts/${id}/qrcodes`, method: 'post', data })
}

export function deleteWechatQrCode(id, qrId) {
  return request({ url: `/admin/wechat/accounts/${id}/qrcodes/${qrId}`, method: 'delete', data: {} })
}

export function getWechatFans(id) {
  return request({ url: `/admin/wechat/accounts/${id}/fans`, method: 'get' })
}

export function syncWechatFans(id) {
  return request({ url: `/admin/wechat/accounts/${id}/fans/sync`, method: 'post', data: {} })
}

export function getWechatArticles(id) {
  return request({ url: `/admin/wechat/accounts/${id}/articles`, method: 'get' })
}

export function saveWechatArticle(id, articleId, data) {
  return request({ url: articleId ? `/admin/wechat/accounts/${id}/articles/${articleId}` : `/admin/wechat/accounts/${id}/articles`, method: articleId ? 'put' : 'post', data })
}

export function deleteWechatArticle(id, articleId) {
  return request({ url: `/admin/wechat/accounts/${id}/articles/${articleId}`, method: 'delete', data: {} })
}
export function pushWechatArticle(id, articleId) { return request({ url: `/admin/wechat/accounts/${id}/articles/${articleId}/push`, method: 'post', data: {} }) }
export function publishWechatArticle(id, articleId) { return request({ url: `/admin/wechat/accounts/${id}/articles/${articleId}/publish`, method: 'post', data: {} }) }

export function getWechatMassSends(id) {
  return request({ url: `/admin/wechat/accounts/${id}/mass-sends`, method: 'get' })
}

export function saveWechatMassSend(id, taskId, data) {
  return request({ url: taskId ? `/admin/wechat/accounts/${id}/mass-sends/${taskId}` : `/admin/wechat/accounts/${id}/mass-sends`, method: taskId ? 'put' : 'post', data })
}

export function transitionWechatMassSend(id, taskId, action) {
  return request({ url: `/admin/wechat/accounts/${id}/mass-sends/${taskId}/${action}`, method: 'post', data: {} })
}

export function sendWechatMassSend(id, taskId) {
  return request({ url: `/admin/wechat/accounts/${id}/mass-sends/${taskId}/send`, method: 'post', data: { confirm: true } })
}

export function getWechatTags(id) { return request({ url: `/admin/wechat/accounts/${id}/tags`, method: 'get' }) }
export function syncWechatTags(id) { return request({ url: `/admin/wechat/accounts/${id}/tags/sync`, method: 'post', data: {} }) }
export function saveWechatTag(id, tagId, data) { return request({ url: tagId ? `/admin/wechat/accounts/${id}/tags/${tagId}` : `/admin/wechat/accounts/${id}/tags`, method: tagId ? 'put' : 'post', data }) }
export function deleteWechatTag(id, tagId) { return request({ url: `/admin/wechat/accounts/${id}/tags/${tagId}`, method: 'delete', data: {} }) }
export function getWechatMaterials(id, type) { return request({ url: `/admin/wechat/accounts/${id}/materials`, method: 'get', params: { type } }) }
export function syncWechatMaterials(id, type) { return request({ url: `/admin/wechat/accounts/${id}/materials/sync`, method: 'post', params: { type }, data: {} }) }
export function uploadWechatMaterial(id, type, file) { const form = new FormData(); form.append('file', file); form.append('type', type); return request({ url: `/admin/wechat/accounts/${id}/materials/upload`, method: 'post', data: form }) }
export function getWechatStats(id) { return request({ url: `/admin/wechat/accounts/${id}/stats`, method: 'get' }) }
