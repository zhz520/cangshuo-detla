import { installElementService } from './element-app'

let service
// Chat notifications do not belong to the dashboard or login critical path.
export function notifyChat(options) {
  service ??= import('./chat-notification-service').then(({ ElNotification }) => {
    installElementService(ElNotification)
    return ElNotification
  }).catch(() => {
    service = undefined
    return undefined
  })
  void service.then(notify => notify?.(options))
}
