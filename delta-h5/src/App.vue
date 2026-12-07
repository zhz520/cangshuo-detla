<script setup lang="ts">
import {initialHomeKey} from './ssr/initialHome'
import { inject,computed,defineAsyncComponent,onMounted,onUnmounted,provide,ref,watch } from 'vue'
import { provideShellUnread } from './features/chat/shellUnread'
import CatalogScreen from './app/CatalogScreen.vue'
import { useCatalogRetention } from './app/catalogRetention'
import { navigationStyle,useTabPresentation } from './app/tabPresentation'
import { refreshTheme,themeStorageChanged } from './app/theme'
import { storefrontAvatar,useStorefrontSite } from './app/site'
import { applySiteFont } from './app/siteFont'
import { DEFAULT_SITE_TITLE,cacheSiteTitle,siteTitle,storefrontBrowserTitle } from './app/siteTitle'
import { createHomeResource,homeKey } from './app/homeResource'
import { RouterLink, RouterView, useRouter } from 'vue-router'
import { links,playerLinks } from './app/routes'
import AgeConfirmation from './shared/AgeConfirmation.vue'
import LoadFeedback from './shared/LoadFeedback.vue'
import { installIconMotion } from './shared/iconMotion'
import UiIcon from './shared/UiIcon.vue'
import { useSession } from './integrations/session'
import { installSharedMedia } from './shared/sharedMedia'
import { usePullRefresh } from './shared/usePullRefresh'
import { maintenanceEvent } from './integrations/http'
import {
  allowPostLoginGuideRoute,
  clearPostLoginGuide,
  dismissPostLoginGuide,
  ownsPostLoginGuide,
  postLoginGuidePending,
  shouldOfferPostLoginGuide,
} from './features/account/onboarding'

const router = useRouter(), session=useSession()
const routeRefreshNonce = ref(0)
// Remount only read surfaces without their own refresher. In-progress forms,
// payments and chat drafts must not be reset by a global gesture.
const refreshableReadRoutes = new Set(['account', 'wallet', 'display', 'product', 'player', 'account-home',
  'public-user-home', 'inbox', 'player-inbox', 'terms', 'privacy', 'about', 'lucky-wheel-records',
  'work-tasks', 'player-hall', 'player-orders', 'player-withdraw-list', 'player-withdraw-detail',
  'player-earnings', 'player-earnings-detail', 'player-reviews'])
usePullRefresh(async () => {
  const started = router.currentRoute.value
  await Promise.allSettled([refreshTheme(true), store.refresh()])
  if (started === router.currentRoute.value && refreshableReadRoutes.has(String(started.name)))
    routeRefreshNonce.value += 1
}, true)
const IslandDripRefresh = defineAsyncComponent(() => import('./shared/IslandDripRefresh.vue'))
const PostLoginGuideDialog = defineAsyncComponent(() => import('./features/account/PostLoginGuideDialog.vue'))
const clientReady = ref(false)
const currentRoute=router.currentRoute
const initial=inject(initialHomeKey,undefined)
const stopSharedMedia=import.meta.env.SSR?()=>{}:installSharedMedia(router)
const playerDirectory=computed(()=>currentRoute.value.name==='players'||currentRoute.value.name==='player')
// The public site name is the source for the browser title on every route,
// including login and detail pages that do not render a tab shell.
const gate=ref<'loading'|'confirm'|'blocked'|'error'|'open'>(initial?'open':'loading')
const visibleHome=()=>currentRoute.value.name==='home' && gate.value==='open'
const home=createHomeResource(visibleHome,initial?.take)
provide(homeKey,home)
// On home the age projection is the only site read before admission. The
// aggregate owns the title and flags afterward, including its retry path.
const store=useStorefrontSite(()=>!!currentRoute.value.name && currentRoute.value.name!=='home')
const site=computed(()=>visibleHome() ? home.data.value?.site??store.data.value : store.data.value)
provide(storefrontAvatar,computed(()=>site.value?.site_logo))
const directoryDisabled=computed(()=>(visibleHome() && !home.data.value?.site) || site.value?.player_directory_enabled==='false')
const playerShell=computed(()=>!!session.tokens.player&&typeof currentRoute.value.meta.playerTab==='number')
const visibleLinks=computed(()=>playerShell.value?playerLinks:links.filter(link=>!directoryDisabled.value||link.to!=='/players'))
function back() {
  const previous=router.options.history.state.back
  if(typeof previous==='string'&&previous.startsWith('/')&&!previous.startsWith('//')&&!/[\\\x00-\x1f]/.test(previous)){
    const target=router.resolve(previous)
    const closedDirectory=directoryDisabled.value && (target.name==='players'||target.name==='player')
    if(!closedDirectory&&target.name!=='unavailable'&&target.matched.length&&!['ticket','wechat_ticket','state','code','token'].some(k=>k in target.query)){
      router.back()
      return
    }
  }
  const path=currentRoute.value.path
  const parent=currentRoute.value.name==='order-payment'?'/orders/'+currentRoute.value.params.id:
    currentRoute.value.name==='wallet-recharge'?'/wallet':
    currentRoute.value.name==='complaint-detail'?'/complaints':undefined
  const fallback=parent??(path==='/work/player'?'/account':path.startsWith('/work/player/')?
    (session.tokens.player?'/work/player':'/account'):
    path.startsWith('/products/')?'/catalog':path.startsWith('/orders/')?'/orders':
    path.startsWith('/players/')&&!directoryDisabled.value?'/players':path.startsWith('/account/')?'/account':'/')
  void returnTo(fallback)
}
const tab=computed(()=>{
  if(playerShell.value) return Number(currentRoute.value.meta.playerTab)
  const position=currentRoute.value.meta.tab
  if(typeof position!=='number')return null
  const index=visibleLinks.value.findIndex(link=>link.to===links[position]?.to)
  return index<0?null:index
})
let iconMotion:ReturnType<typeof installIconMotion> | undefined
const tabMoving=ref(false)
let tabMotionTimer:number|undefined
watch(tab,value=>{
  window.clearTimeout(tabMotionTimer)
  tabMoving.value=false
  if(value===null || window.matchMedia('(prefers-reduced-motion: reduce)').matches)return
  const activeIcon=shellElement.value?.querySelector<SVGSVGElement>('.tabbar [data-icon$="-active"]')
  if (activeIcon) iconMotion?.play(activeIcon)
  // Restart the inner stretch on the next paint, after the marker has adopted the new slot.
  tabMotionTimer=window.setTimeout(()=>{tabMoving.value=true;tabMotionTimer=window.setTimeout(()=>tabMoving.value=false,420)},16)
},{flush:'post'})
const hasTabbar=computed(()=>tab.value!==null || currentRoute.value.name==='players')
const conversationBackLink=computed(()=>{
  const n=String(currentRoute.value.name??'')
  if(n==='player-conversation'||n==='player-conversation-by-order') return '/work/player/messages'
  if(n==='conversation'||n==='conversation-by-order') return '/messages'
  return ''
})
const shellElement=ref<HTMLElement>()
const inboxRole=()=>currentRoute.value.path.startsWith('/work/player') ||
  (currentRoute.value.name==='work-tasks' && currentRoute.value.query.role==='player')?'player':'user'
const badgePage=()=>tab.value!==null || ['services','inbox','player-inbox','conversation','conversation-by-order',
  'player-conversation','player-conversation-by-order','work-tasks','player-invites','orders'].includes(String(currentRoute.value.name))
const unread=provideShellUnread(inboxRole,()=>shellElement.value&&badgePage()?session.tokens[inboxRole()]:'')
const mineDot=computed(()=>unread.system.value>0 || unread.badges.value.total>0)
const mineDescription=computed(()=>[unread.system.value?'有未读系统通知':'',unread.badges.value.total?'有待办事项':''].filter(Boolean).join('，'))
const guideOpen=ref(false)
const guideNeedsPassword=computed(()=>unread.badges.value.pending('SET_PASSWORD')>0)
const guideNeedsWechatNotice=computed(()=>unread.badges.value.pending('BIND_WECHAT_NOTICE')>0)
const guideAllowed=computed(()=>inboxRole()==='user' && ownsPostLoginGuide(session.tokens.user) &&
  allowPostLoginGuideRoute(String(currentRoute.value.name??'')))
const guideDecision=computed(()=>clientReady.value && gate.value==='open'
  ? shouldOfferPostLoginGuide({
      pendingScope: postLoginGuidePending.value,
      hasUserToken: ownsPostLoginGuide(session.tokens.user),
      isUserRole: inboxRole()==='user',
      summaryLoaded: unread.loaded.value,
      routeName: String(currentRoute.value.name??''),
      needsPassword: guideNeedsPassword.value,
      needsWechatNotice: guideNeedsWechatNotice.value,
    })
  : 'wait')
watch(guideDecision,decision=>{
  if(decision==='open') guideOpen.value=true
  else if(decision==='consume' && !guideOpen.value) clearPostLoginGuide()
},{immediate:true})
watch(guideAllowed,allowed=>{ if(!allowed) guideOpen.value=false })
watch(()=>session.tokens.user,token=>{
  if(!ownsPostLoginGuide(token)){ guideOpen.value=false; clearPostLoginGuide() }
})
function dismissGuide(completed = false){
  guideOpen.value=false
  if(completed) clearPostLoginGuide()
  else dismissPostLoginGuide()
}
function openGuideWechat(){
  guideOpen.value=false
  clearPostLoginGuide()
  void router.push('/account/wechat-notifications')
}
let stopAccounts:(()=>void)[]=[]
const pageTitle = computed(() => currentRoute.value.name === 'player' && currentRoute.value.query.book === '1'
  ? '预约服务' : String(currentRoute.value.meta.title ?? ''))
const title = computed(() => pageTitle.value || DEFAULT_SITE_TITLE)
if (!import.meta.env.SSR) {
  // Keep the static, cached or server-rendered title until there is a successful site read.
  const brand = ref(document.title)
  watch(site, config => {
    if (!config) return
    brand.value = siteTitle(config.site_name)
    cacheSiteTitle(config.site_name)
    applySiteFont(config.site_font_family)
  }, { immediate: true })
  watch([() => currentRoute.value.name, pageTitle, brand], ([name, page, siteName]) => {
    document.title = storefrontBrowserTitle(name === 'home', page, siteName)
  }, { immediate: true, flush: 'post' })
}
const {motion,pendingTab,notice,returnTo,tabTarget,selectTab,clear}=useTabPresentation(router,()=>!!session.tokens.player)
function leaveConversation(event: MouseEvent) {
  if(event.defaultPrevented||event.button!==0||event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return
  event.preventDefault()
  void returnTo(conversationBackLink.value)
}
const catalog=useCatalogRetention(router,()=>!Object.values(session.tokens).some(Boolean))
watch(()=>session.tokens,()=>{clear();catalog.identityChanged()},{deep:true,flush:'sync'})
function visible(){if(document.visibilityState==='visible')void refreshTheme()}
watch(()=>Object.values(session.tokens).map(Boolean),()=>{void refreshTheme(true)})
let maintenanceNavigation=false
function maintenance(){
  if(maintenanceNavigation || router.currentRoute.value.name==='maintenance')return
  maintenanceNavigation=true
  void router.replace({name:'maintenance'}).finally(()=>{maintenanceNavigation=false})
}
onMounted(()=>{
  clientReady.value=true
  stopAccounts=[session.observeAccount('user'),session.observeAccount('player')]
  iconMotion=installIconMotion()
  window.addEventListener(maintenanceEvent,maintenance)
  window.addEventListener('storage',themeStorageChanged)
  document.addEventListener('visibilitychange',visible)
})
onUnmounted(()=>{
  stopAccounts.forEach(stop=>stop())
  iconMotion?.dispose()
  window.clearTimeout(tabMotionTimer)
  stopSharedMedia();document.removeEventListener('visibilitychange',visible)
  window.removeEventListener(maintenanceEvent,maintenance)
  window.removeEventListener('storage',themeStorageChanged)
})
</script>

<template>
  <AgeConfirmation @stage="gate=$event">
  <IslandDripRefresh v-if="clientReady && gate==='open'" />
  <div class="shell" ref="shellElement" :data-view="currentRoute.name" :class="{ 'has-tabs': hasTabbar }" :style="navigationStyle">
    <a class="skip-link" href="#content">跳到内容</a>
    <header class="topbar">
      <RouterLink v-if="!hasTabbar && conversationBackLink" :to="conversationBackLink" custom v-slot="{ href }">
        <a class="back" aria-label="返回消息" :href="href" @click="leaveConversation"><UiIcon name="header-back"/></a>
      </RouterLink>
      <button v-else-if="!hasTabbar" type="button" class="back" aria-label="返回" @click="back"><UiIcon name="header-back"/></button>
      <h1>{{ currentRoute.name==='home'?'首页':currentRoute.name==='players'?'打手':title }}</h1>
      <div id="store-header-actions" class="header-actions"></div>
      <RouterLink v-if="currentRoute.name==='catalog'" class="header-search" aria-label="搜索商品"
        :to="{name:'catalog',query:{...currentRoute.query,search:'1'}}">
        <UiIcon name="header-search"/>
      </RouterLink>
    </header>
    <span role="status" class="navigation-status" :class="{'visually-hidden':!notice||visibleLinks.some(link=>hasTabbar && link.to===pendingTab)}">{{ notice }}</span>
    <main id="content" class="view-stack" tabindex="-1">
      <RouterView v-slot="{ Component, route }">
        <KeepAlive v-if="route.name==='catalog'||catalog.retained.value" :key="catalog.generation.value" :max="1">
          <CatalogScreen v-if="route.name==='catalog'" :route="route" :motion="motion">
            <component :is="Component" />
          </CatalogScreen>
        </KeepAlive>
        <div v-if="playerDirectory&&store.pending.value" class="screen"><LoadFeedback :pending="true" /></div>
        <div v-else-if="playerDirectory&&store.error.value&&!store.data.value" class="screen"><LoadFeedback :error="store.error.value" @retry="store.refresh()" /></div>
        <p v-else-if="playerDirectory&&directoryDisabled" class="screen">本站暂未开放打手目录。</p>
        <div v-else-if="route.name!=='catalog'" :key="route.path + ':' + routeRefreshNonce" class="screen navigation-screen" :data-motion="motion">
          <component :is="Component" />
        </div>
      </RouterView>
    </main>
    <nav v-show="hasTabbar" class="tabbar" :class="{moving:tabMoving}" :data-motion="motion" :style="{ '--tab-count': visibleLinks.length }" :aria-label="playerShell?'打手导航':'主导航'" data-testid="tabbar">
      <span v-if="tab!==null" class="tab-marker" :style="{ '--tab-index': tab ?? 0 }" aria-hidden="true"><i></i></span>
      <RouterLink v-for="(link, index) in visibleLinks" :key="link.to" :to="tabTarget(link.to)" @click.capture="selectTab($event,link.to)" :aria-label="link.label"
        :aria-busy="pendingTab===link.to || undefined"
        :aria-describedby="link.label==='消息'&&unread.chat.value?'tab-messages-unread':link.label==='我的'&&mineDot?'tab-system-unread':link.label==='订单'&&unread.badges.value.assigned?'tab-orders-pending':undefined">
        <UiIcon :name="tab===index?link.activeIcon:link.icon"/>
        <span>{{ pendingTab===link.to?'打开中':link.label }}</span>
        <b v-if="link.label==='消息'&&unread.chat.value" class="tab-badge" aria-hidden="true">{{unread.chat.value>99?'99+':unread.chat.value}}</b>
        <i v-if="link.label==='我的'&&mineDot" class="tab-dot" aria-hidden="true"/>
        <span v-if="link.label==='消息'&&unread.chat.value" id="tab-messages-unread" class="tab-accessible">有未读会话消息</span>
        <span v-if="link.label==='我的'&&mineDot" id="tab-system-unread" class="tab-accessible">{{ mineDescription }}</span>
        <i v-if="link.label==='订单'&&unread.badges.value.assigned" class="tab-dot" aria-hidden="true"/>
        <span v-if="link.label==='订单'&&unread.badges.value.assigned" id="tab-orders-pending" class="tab-accessible">有待接订单</span>
      </RouterLink>
    </nav>
    <PostLoginGuideDialog
      v-if="guideOpen"
      :open="guideOpen"
      :needs-password="guideNeedsPassword"
      :needs-wechat-notice="guideNeedsWechatNotice"
      @dismiss="dismissGuide"
      @go-wechat="openGuideWechat"
    />
  </div>
  </AgeConfirmation>
</template>

<style src="./styles/navigation.css"></style>
