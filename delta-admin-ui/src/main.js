import { createApp, nextTick } from 'vue'
import { createPinia } from 'pinia'
import { ElMessage, provideGlobalConfig } from 'element-plus'
import 'element-plus/es/components/message/style/css'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { bindElementApp } from './utils/element-app'
import router from './router'
import App from './App.vue'
import '../../contracts/center-modal.css'
import { installCenterDrag } from '../../contracts/center-modal-gesture'
import './style.css'
import './styles/viewport-base.css'
import './styles/motion-tokens.css'
import { installViewport } from './utils/responsive'
import { installClientPlatform } from './utils/client-platform'
import { loadingFeedback, failNavigation } from './utils/loading-feedback'
import { isChunkFailure, recoverChunk, revealApp, showBootFailure } from './utils/entry-recovery'
import { installListScrollReveal } from './utils/scroll-reveal'

function renderFailure(error) {
  const pending = loadingFeedback.destination
  const path = pending || location.pathname + location.search + location.hash
  if (isChunkFailure(error) && recoverChunk(path)) return
  failNavigation(error, { fullPath: path })
  revealApp()
}

// Vite 可能先于 router.onError 通知；缺少目的路由时才由全局兜底。
// 不阻止动态 import 拒绝，避免 Vue Router 把 undefined 当成组件。
window.addEventListener('vite:preloadError', event => {
  if (!loadingFeedback.destination) renderFailure(event.payload)
})
window.addEventListener('unhandledrejection', event => {
  renderFailure(event.reason)
  if (isChunkFailure(event.reason)) event.preventDefault()
})

// Desktop does not need mobile table, picker or keyboard styles. Also handle
// resizing an already mounted desktop window without changing its route.
const compactViewport = window.matchMedia('(max-width: 1024px)')
function loadCompactStyles() {
  if (compactViewport.matches) import('./styles/responsive.css').catch(renderFailure)
}
loadCompactStyles()
compactViewport.addEventListener('change', loadCompactStyles)
if (import.meta.hot) import.meta.hot.dispose(() => compactViewport.removeEventListener('change', loadCompactStyles))

installClientPlatform()
const stopViewport = installViewport()
if (import.meta.hot) import.meta.hot.dispose(stopViewport)

const app = createApp(App)
app.config.errorHandler = error => {
  renderFailure(error)
  // Keep the recovery UI, but report Vue-caught defects as uncaught browser
  // errors so production-bundle Chromium tests cannot silently pass.
  if (!isChunkFailure(error)) {
    if (typeof window.reportError === 'function') window.reportError(error)
    else queueMicrotask(() => { throw error })
  }
}
bindElementApp(app)
provideGlobalConfig({ locale: zhCn }, app, true)
app.use(ElMessage)
app.use(createPinia())
app.use(router)
try {
  app.mount('#app-root')
  const offDrag = installCenterDrag('.el-dialog__header,.el-message-box__header',
    '.el-overlay .el-dialog:not(.is-fullscreen,.is-draggable,[data-presentation=media]),.el-overlay .el-message-box:not(.is-draggable)',
    '.el-dialog__headerbtn,.el-message-box__headerbtn')
  const offReveal = installListScrollReveal('#app-root')
  if (import.meta.hot) import.meta.hot.dispose(() => { offDrag(); offReveal() })
  router.isReady().then(async () => {
    await nextTick()
    revealApp()
  }).catch(async () => {
    await nextTick()
    if (loadingFeedback.routeError) revealApp()
    else showBootFailure()
  })
} catch {
  showBootFailure()
}
