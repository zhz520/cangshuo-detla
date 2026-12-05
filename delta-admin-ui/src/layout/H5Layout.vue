<template>
  <div class="h5-shell">
    <header v-if="showHeader" class="h5-header">
      <button v-if="!isRootPage" type="button" class="h5-back" aria-label="返回上一页" @click="goBack"><H5Icon name="back" /></button>
      <h1>{{ pageTitle }}</h1>
      <RouterLink v-if="isRootPage && !demoMode && currentPath !== '/profile'" class="h5-directory" to="/h5/modules" aria-label="全部功能"><H5Icon name="grid" /></RouterLink>
    </header>
    <main ref="main" class="layout-main h5-main" tabindex="-1" :aria-busy="Boolean(loadingFeedback.destination) || loadingFeedback.requests > 0" aria-label="页面内容">
      <H5IslandRefresh :scroll-el="main" :on-refresh="reloadPage" />
      <LoadFeedback :error="platformFeatureError" label="功能菜单" @retry="loadPlatformFeatureVisibility(true)" />
      <LoadFeedback v-if="loadingFeedback.readError?.path === route.fullPath" :error="loadingFeedback.readError.message" label="页面数据" retry-label="重新加载页面" @retry="reloadPage" />
      <div class="h5-route-stack">
        <router-view v-slot="{ Component, route: pageRoute }">
          <PageViewport v-if="Component" :page="pageRoute" class="h5-page-frame" :tab-paths="tabPaths">
            <component v-if="demoMode && canonicalAdminPath(pageRoute.path) === '/system/config'" :key="pageVersion" :is="Component" read-only />
            <component v-else-if="demoMode && pageRoute.meta.demoReadOnly" :key="pageVersion" :is="Component" read-only />
            <DemoReadOnlyPage v-else-if="demoMode && !pageRoute.meta.h5LocalPreferences" :key="pageVersion" />
            <component v-else :key="pageVersion" :is="Component" />
          </PageViewport>
        </router-view>
      </div>
    </main>
    <H5TabBar :items="tabs" :active="active" @select="selectTab" />
  </div>
</template>

<script setup>
import { computed, provide, defineAsyncComponent, ref, watch, onMounted, onUnmounted, onErrorCaptured, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { navigationMotion } from '@/utils/navigation-motion'
import { useRouteSurface } from '@/composables/useRouteSurface'
import { can, isDemoSession } from '@/utils/staff-permissions'
import { loadPlatformFeatureVisibility, platformFeatureError } from '@/utils/platform-feature-visibility'
import { loadingFeedback } from '@/utils/loading-feedback'
import { installMobileTableCards } from '@/utils/mobile-table-cards'
import { canonicalAdminPath } from '@/utils/h5-route'
import { useUserStore } from '@/stores/user'
import { useChatStore } from '@/stores/chat'
import { useWorkbenchStore } from '@/stores/workbench'
import PageViewport from '@/components/PageViewport.vue'
import LoadFeedback from '@/components/LoadFeedback.vue'
import H5Icon from '@/components/h5/H5Icon.vue'
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
import H5PageSkeleton from '@/components/h5/H5PageSkeleton.vue'
import H5TabBar from '@/components/h5/H5TabBar.vue'
import '@/styles/h5-v4-tokens.css'
import '@/styles/h5-business.css'
import '@/styles/h5-local-motion.css'
const DemoReadOnlyPage = defineAsyncComponent(() => import('@/components/DemoReadOnlyPage.vue'))
const H5IslandRefresh = defineAsyncComponent(() => import('@/components/h5/H5IslandRefresh.vue'))

// Only mobile descendants inherit these presenters; PC loads no H5 component for shared pages.
provide('staffH5States', { empty: H5EmptyState, skeleton: H5PageSkeleton })
const route = useRoute(), router = useRouter(), user = useUserStore(), chatStore = useChatStore(), workbench = useWorkbenchStore()
const main = ref(null), pageVersion = ref(0)
const demoMode = computed(isDemoSession)
const currentPath = computed(() => canonicalAdminPath(route.path))
const tabs = computed(() => {
  const dashboard = { key:'dashboard', label:'工作台', icon:'home', path:'/h5/dashboard' }
  const profile = { key:'profile', label:'我的', icon:'user', path:'/h5/profile' }
  if (demoMode.value) return [dashboard, { key:'modules', label:'全部功能', icon:'grid', path:'/h5/modules' }, profile]
  return [dashboard, ...(can('order.read') ? [{ key:'orders', label:'订单', icon:'orders', path:'/h5/order/list' }] : []),
    { key:'tasks', label:'待办', icon:'tasks', path:'/h5/tasks', badgeState:workbench.badgeState, badge:workbench.badges.top },
    { key:'messages', label:'消息', icon:'messages', path:'/h5/messages',
      badge:can('chat.manage') ? workbench.badges.menu['/chat/service'] : workbench.summary?.systemUnread }, profile]
})
const tabPaths = computed(() => tabs.value.map(tab => tab.path))
const active = computed(() => {
  const p = currentPath.value
  if (p.startsWith('/order/')) return 'orders'
  if (p.startsWith('/chat/') || p === '/notices') return 'messages'
  return tabs.value.find(t => t.path === route.path)?.key || ''
})
const isRootPage = computed(() => tabs.value.some(t => t.path === route.path))
const showHeader = computed(() => demoMode.value || currentPath.value !== '/dashboard')
const pageTitle = computed(() => tabs.value.find(t => t.path === route.path)?.label || route.meta.title || '工作台')
function selectTab(key) {
  const path = tabs.value.find(tab => tab.key === key)?.path
  if (!path) return
  if (path !== route.path) router.push(path)
  else if (navigationMotion.state.pending) router.push(route.fullPath)
}
function goBack() {
  if (window.history.state?.back?.startsWith('/h5/')) router.back()
  else router.replace('/h5/dashboard')
}
function reloadPage() { loadingFeedback.readError = null; pageVersion.value++ }
onErrorCaptured(error => { if (error?.requestHandled) return false })
watch(() => route.fullPath, () => { if (!demoMode.value) workbench.changed() })
watch(() => [chatStore.newMessage, chatStore.connected, chatStore.badgeSignal], () => { if (!demoMode.value) workbench.changed() })
useRouteSurface(route, () => main.value)
let stopMobileTables = () => {}
onMounted(() => {
  if (demoMode.value) return
  workbench.start()
  if (user.role === 'admin' && ['system.manage', 'user.manage', 'finance.read'].some(can)) loadPlatformFeatureVisibility()
  if (can('chat.manage')) chatStore.start()
  nextTick(() => { if (main.value) stopMobileTables = installMobileTableCards(main.value) })
})
onUnmounted(() => { stopMobileTables(); workbench.stop(); chatStore.stop() })
</script>

<style scoped>
.h5-shell { display:flex; flex-direction:column; height:var(--app-viewport-height); min-height:0; overflow:hidden; background:var(--h5-bg); color:var(--h5-text); }
.h5-header,.h5-main { width:min(100%, 720px); margin-inline:auto; box-sizing:border-box; }
.h5-header { flex:none; display:flex; align-items:center; gap:6px; padding:calc(8px + var(--app-safe-top)) max(clamp(14px,4.5vw,20px), var(--app-safe-right)) 0 max(clamp(14px,4.5vw,20px), var(--app-safe-left)); }
.h5-header h1 { margin:0; flex:1; min-width:0; font-size:clamp(22px,5vw,24px); line-height:44px; letter-spacing:-.035em; overflow-wrap:anywhere; }
.h5-back,.h5-directory { width:44px; height:44px; display:grid; place-items:center; border:0; color:inherit; background:transparent; cursor:pointer; }
.h5-main { flex:1; min-height:0; overflow:auto; overscroll-behavior-y:contain; padding:12px max(clamp(14px,4.5vw,20px),var(--app-safe-right)) calc(84px + var(--app-safe-bottom)) max(clamp(14px,4.5vw,20px),var(--app-safe-left)); background:transparent; }
.h5-main:first-child { padding-top:calc(10px + var(--app-safe-top)); }
/* Clip the two animated surfaces only while they overlap; stable pages keep
   their real scrollports, including third-party controls and long tables. */
.h5-route-stack { position:relative; min-inline-size:0; }
.h5-route-stack:has(> .viewport-enter-active, > .viewport-leave-active) { overflow:clip; }
.h5-page-frame { min-width:0; width:100%; }
:global(html[data-admin-shell="h5"] .el-overlay) { z-index:2200; }
:global(html[data-admin-shell="h5"][data-keyboard-open] .h5-bottom-nav) { display:none; }
:global(html[data-admin-shell="h5"][data-keyboard-open] .h5-main) { padding-bottom:calc(12px + var(--app-safe-bottom)); }
</style>
