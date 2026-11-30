let currentApp
const pending = new Set()

export function bindElementApp(app) {
  currentApp = app
  for (const service of pending) app.use(service)
  pending.clear()
}

export function installElementService(service) {
  if (currentApp) currentApp.use(service)
  else pending.add(service)
}
