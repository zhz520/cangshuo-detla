// 客服会话交接通过专用接口提交，由后端重新检查接手人和会话权限。
import request from '@/utils/request'

const room = id => '/common/chat/session/' + id
export const transferOptions = id => request.get(room(id) + '/transfer-options', { silent: true })
export const handoffContext = id => request.get(room(id) + '/handoff-context', { silent: true })
export const transferChat = (id, data) => request.post(room(id) + '/transfer', data, { silent: true })
export const shiftWindows = () => request.get('/admin/cs-routing/shift-windows')
export const saveShiftWindow = (id, data) => request.put('/admin/cs-routing/shift-windows/' + id, data)
