<template>
  <div v-if="progressVisible" class="app-loading" role="status" aria-live="polite">
    <span class="app-loading__bar" aria-hidden="true" />
    <span class="sr-only">{{ loadingFeedback.destination ? '正在切换页面' : '正在提交' }}</span>
  </div>
  <div v-if="loadingFeedback.routeError" class="app-route-error" role="alert">
    <span>页面加载失败，请检查网络后重试。</span>
    <el-button size="small" type="primary" @click="retryNavigation">重试加载</el-button>
    <el-button size="small" @click="reloadDestination">刷新应用</el-button>
    <el-button size="small" text @click="loadingFeedback.routeError = null">关闭</el-button>
  </div>
  <router-view v-slot="{ Component, route: pageRoute }">
    <PageViewport v-if="Component" shell :page="pageRoute">
      <component :is="Component" />
    </PageViewport>
    <ReadSkeleton v-else-if="progressVisible && loadingFeedback.destination" class="entry-placeholder" label="正在打开页面" />
  </router-view>
  <div v-if="siteStore.error" class="site-config-error" role="status">
    <span>{{ siteStore.error }}</span>
    <el-button text size="small" :loading="siteStore.loading" @click="siteStore.fetchSiteConfig(true)">重试</el-button>
  </div>
</template>

<script setup>
import { useDelayedBusy } from '@/composables/useDelayedBusy'
import ReadSkeleton from '@/components/ReadSkeleton.vue'
import PageViewport from '@/components/PageViewport.vue'
import { computed, onMounted, onUnmounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { loadingFeedback } from '@/utils/loading-feedback'
import { useSiteStore } from '@/stores/site'
import { adminBrowserTitle } from '@/utils/site-title'
import { isH5Path } from '@/utils/h5-route'
import { enterH5Theme, leaveH5Theme } from '@/utils/h5-theme'
import { getPublicTheme } from '@/api/platform'
const siteStore = useSiteStore()
const route = useRoute()
const router = useRouter()
const busy = computed(() => Boolean(loadingFeedback.destination) || loadingFeedback.requests > 0)
const progressVisible = useDelayedBusy(busy)
// The PC default stylesheet has no matching selectors in neumorphism or staff H5.
// Loading it for those entries wastes the cold-start budget. Dark still builds on it.
const defaultSkin = () => import('./styles/default-2026.css')
const themeStyles = {
  dark: () => import('./styles/dark.css'),
  neumorphism: () => import('./styles/neumorphism.css')
}
let themeRequest = 0
async function applyTheme() {
  const request = ++themeRequest
  if (isH5Path(route.path) || (!route.matched.length && isH5Path(location.pathname))) return
  let active
  try {
    const response = await getPublicTheme()
    const id = response.data?.id
    if (id !== 'neumorphism') await defaultSkin()
    if (Object.prototype.hasOwnProperty.call(themeStyles, id)) {
      await themeStyles[id]()
      active = id
    }
  } catch { if (request === themeRequest) await defaultSkin().catch(() => {}) } finally {
    if (request === themeRequest) {
      if (active) document.documentElement.setAttribute('data-theme', active)
      else document.documentElement.removeAttribute('data-theme')
    }
  }
}
const entryTitle = document.title
watch(() => [route.meta.title, siteStore.browserTitle], ([title, brand]) => {
  document.title = adminBrowserTitle(title, brand ?? entryTitle)
}, { immediate: true })
onUnmounted(() => {
  window.removeEventListener('delta:theme-changed', applyTheme)
})
// Staff preference must also cover login and body-teleported overlays. Never apply it to PC.
watch(() => isH5Path(route.matched.length ? route.path : location.pathname), mobile => {
  if (mobile) {
    themeRequest++
    document.documentElement.removeAttribute('data-theme')
    enterH5Theme()
  } else { leaveH5Theme(); applyTheme() }
}, { immediate: true, flush: 'sync' })
onMounted(() => { window.addEventListener('delta:theme-changed', applyTheme) })

function retryNavigation() {
  const target = loadingFeedback.routeError?.path
  if (target) router.replace(target).catch(() => {})
}
function reloadDestination() {
  window.location.assign(router.resolve(loadingFeedback.routeError?.path || route.fullPath).href)
}
siteStore.fetchSiteConfig()
</script>
