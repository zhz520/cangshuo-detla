import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { ElMessage, ElNotification, provideGlobalConfig } from 'element-plus'
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/notification/style/css'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { bindElementApp } from './utils/element-app'
import router from './router'
import App from './App.vue'
import './style.css'
import './styles/default-2026.css'
import './styles/responsive.css'
import './styles/motion-tokens.css'
import { installViewport } from './utils/responsive'
import { installClientPlatform } from './utils/client-platform'

installClientPlatform()
const stopViewport = installViewport()
if (import.meta.hot) import.meta.hot.dispose(stopViewport)

const app = createApp(App)
bindElementApp(app)
provideGlobalConfig({ locale: zhCn }, app, true)
app.use(ElMessage).use(ElNotification)
app.use(createPinia())
app.use(router)
app.mount('#app')
