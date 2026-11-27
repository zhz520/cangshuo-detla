<script setup>
import { clientStorage } from '@/utils/client-storage'
import { onLaunch, onShow, onHide } from '@dcloudio/uni-app'
import { watch } from 'vue'
import { useAppStore } from '@/store/app'
import { useUserStore } from '@/store/user'
import { useChatStore } from '@/store/chat'
import { usePlayerStore } from '@/store/player'
import { useRemindStore } from '@/store/remind'
import { useSiteStore } from '@/store/site'
import { getTokenByRole } from '@/utils/auth'
// #ifdef H5
import { getCurrentInstance } from 'vue'
import { installPageMotion } from '@/utils/page-motion.mjs'
import { installViewportAdapter } from '@/utils/viewport'
const appInstance = getCurrentInstance()
// #endif

let foreground = true

function applyTheme(themeId) {
  // #ifdef H5
  const root = document.documentElement
  if (['neumorphism', 'dark'].includes(themeId)) root.setAttribute('data-theme', themeId)
  else root.removeAttribute('data-theme')
  root.style.colorScheme = themeId === 'dark' ? 'dark' : 'light'
  const meta = document.querySelector('meta[name="theme-color"]')
  if (meta) meta.setAttribute('content', themeId === 'dark' ? '#111113' : themeId === 'neumorphism' ? '#e9eef5' : '#F5F5F6')
  // #endif
}

function shouldConnectChat() {
  const role = clientStorage.get('app_role') || 'user'
  const token = getTokenByRole(role)
  return !!token
}

function syncRemindPolling() {
  const appStore = useAppStore()
  const remindStore = useRemindStore()
  if (!shouldConnectChat()) {
    remindStore.clear()
    return
  }
  remindStore.startPolling(appStore.role)
}

onLaunch(() => {
  // #ifdef H5
  installViewportAdapter()
  installPageMotion(appInstance.appContext.config.globalProperties.$router)
  const oauth=new URLSearchParams(window.location.search)
  const invite=String(oauth.get('invite')||oauth.get('inviteCode')||'').trim().toUpperCase()
  if(/^[A-Z2-9]{8}$/.test(invite))clientStorage.set('invite_code',invite)
  if(oauth.has('code')&&oauth.has('state')){
    const code=oauth.get('code'),state=oauth.get('state');window.history.replaceState(null,'',window.location.pathname+window.location.hash)
    setTimeout(()=>uni.navigateTo({url:'/pages/wechat/binding?code='+encodeURIComponent(code)+'&state='+encodeURIComponent(state)}),500)
  }
  // #endif
  const appStore = useAppStore()
  const userStore = useUserStore()
  const playerStore = usePlayerStore()
  const siteStore = useSiteStore()
  const chatStore = useChatStore()
  useRemindStore()

  siteStore.fetchSiteConfig()
  // #ifdef H5
  watch(() => siteStore.themeId, applyTheme, { immediate:true })
  siteStore.fetchThemeConfig()
  // #endif
  appStore.restoreRole()
  watch(() => [appStore.role, userStore.token], () => { if (foreground) syncRemindPolling() })

  if (userStore.token) {
    userStore.fetchProfile()
    if (appStore.role === 'player') {
      playerStore.fetchProfile()
    }
  }
  if (shouldConnectChat()) {
    setTimeout(() => { chatStore.connect() }, 300)
  }
  syncRemindPolling()
})

onShow(() => {
  foreground = true
  const userStore = useUserStore()
  userStore.syncSessionFromStorage()
  // #ifdef H5
  useSiteStore().fetchThemeConfig()
  // #endif
  const chatStore = useChatStore()
  if (shouldConnectChat()) {
    if (!chatStore.connected) chatStore.connect()
    chatStore.fetchMessageUnreadCount()
    chatStore.resumePolling()
  }
  syncRemindPolling()
})

onHide(() => { foreground = false; useRemindStore().stopPolling(); useChatStore().pausePolling() })
</script>

<style lang="scss">
@import '@/uni.scss';
@import '@/styles/monochrome.scss';
@import '@/styles/responsive.scss';
@import '@/styles/motion-tokens.scss';
@import '@/styles/experience.scss';
@import '@/styles/default-2026.scss';
/* #ifdef H5 */
@import '@/styles/neumorphism.scss';
@import '@/styles/dark.scss';
@import '@/styles/theme-storefront.scss';
/* #endif */

page, view, text, image, scroll-view, textarea, input { box-sizing: border-box; }

page {
  background-color: #f7f8f9;
  font-size: 28rpx;
  color: #17191c;
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'Helvetica Neue', Arial, sans-serif;
}

/* 安全区域底部留白（为自定义tabBar腾出空间） */
.safe-area-bottom {
  padding-bottom: calc(var(--app-safe-bottom, env(safe-area-inset-bottom)) + 120rpx);
}

.tab-page {
  height: var(--app-page-height, 100vh);
  min-height: var(--app-page-height, 100vh);
  overflow: hidden;
  padding-bottom: 0 !important;
}

.tab-page-scroll {
  height: calc(var(--app-page-height, 100vh) - 110rpx - var(--app-safe-bottom, env(safe-area-inset-bottom)));
  position: relative;
  z-index: 1;
  box-sizing: border-box;
}

.tab-page-bottom-spacer {
  height: 48rpx;
  flex-shrink: 0;
}

/* #ifdef H5 */
html.tabbar-page-locked,
body.tabbar-page-locked {
  height: 100%;
  overflow: hidden !important;
}

html.tabbar-page-locked uni-app,
html.tabbar-page-locked uni-page,
html.tabbar-page-locked uni-page-wrapper,
html.tabbar-page-locked uni-page-body,
html.tabbar-page-locked #app {
  height: 100%;
  overflow: hidden !important;
}

.tab-page-scroll .uni-scroll-view::-webkit-scrollbar,
.tab-page-scroll .uni-scroll-view-content::-webkit-scrollbar {
  width: 0;
  height: 0;
  display: none;
}
/* #endif */

/* 金沙粒子背景画布 */
.gold-dust-canvas {
  position: fixed;
  top: 0;
  left: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
  z-index: 0;
}

/* 通用flex布局 */
.flex-row { display: flex; flex-direction: row; align-items: center; }
.flex-col { display: flex; flex-direction: column; }
.flex-1 { flex: 1; }
.flex-center { display: flex; align-items: center; justify-content: center; }

/* 文字溢出省略 */
.text-ellipsis {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.text-ellipsis-2 {
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
</style>
