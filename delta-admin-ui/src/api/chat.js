import request from '@/utils/request'

// ==================== 聊天记录管理 ====================
export function adminChatSessionList(params) {
  return request({ url: '/admin/chat/session/list', method: 'get', params })
}
export function adminChatMessageList(params) {
  return request({ url: '/admin/chat/message/list', method: 'get', params })
}

export function csChatSessionAllList(params) {
  return request({ url: '/cs/chat/session/list', method: 'get', params })
}
export function csChatMessageList(params) {
  return request({ url: '/cs/chat/message/list', method: 'get', params })
}

// ==================== 快捷回复 ====================
export function getActiveQuickReplies(category) {
  return request({ url: '/system/quick-reply/active', method: 'get', params: { category } })
}

// ==================== 客服实时聊天 ====================
export function csChatSessionList(params, config = {}) {
  return request({ ...config, url: '/cs/chat/sessions', method: 'get', params })
}
export function chatMessageList(params) {
  return request({ url: '/common/chat/message/list', method: 'get', params })
}
export function chatSendMessage(data) {
  return request({ url: '/common/chat/message/send', method: 'post', data })
}
export function chatMarkRead(sessionId) {
  return request({ url: '/common/chat/message/read', method: 'post', params: { sessionId } })
}
