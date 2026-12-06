<script setup lang="ts">
import GridListToggle from '../../../../contracts/GridListToggle.vue'
import GooeySearchBar from '../../shared/GooeySearchBar.vue'
import { usePullRefresh } from '../../shared/usePullRefresh'
import { useLayoutView } from '../../shared/useLayoutView'
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import { choice as vChoice } from "../../shared/choice"
import UiIcon from "../../shared/UiIcon.vue"
import { computed, nextTick, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { advance, preserve, snapshot } from './player-pager'
import { canBookPlayer } from './player-booking'
import { playerLabels } from './player-labels'
import { useStorefrontSite } from '../../app/site'
import { useScopedResource } from '../../shared/useScopedResource'
import { request } from '../../integrations/http'
import { useSession } from '../../integrations/session'
import CustomerServiceButton from '../chat/CustomerServiceButton.vue'
import { contactURL } from '../order/checkout'
import { getPlayerCategories } from './api'
import { usePublicResource } from '../../shared/useResource'
import { rememberSharedMedia } from '../../shared/sharedMedia'
import AvatarImage from '../../shared/AvatarImage.vue'
import PlayerLevelIcon from '../../components/player/PlayerLevelIcon.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'

const route=useRoute(),router=useRouter()
const filter=computed(()=>({
  keyword:typeof route.query.q==='string'?route.query.q.trim().slice(0,50):'',
  level:typeof route.query.level==='string'&&/^[1-9]\d{0,8}$/.test(route.query.level)?route.query.level:'',
}))
const keyword=ref(filter.value.keyword),level=ref(filter.value.level)
const searchOpen=ref(!!filter.value.keyword),searchInput=ref<InstanceType<typeof GooeySearchBar>>()
async function toggleSearch(){searchOpen.value=!searchOpen.value;if(searchOpen.value){await nextTick();searchInput.value?.focus()}}
const {data:site}=useStorefrontSite()
// Do not put an entitlement in the public TTL cache. Drop it while the tab is
// backgrounded and obtain a fresh projection before restoring a paid preset.
const session=useSession()
const foreground=ref(!document.hidden && navigator.onLine)
const {data:display,pending:readingLayout}=useScopedResource(()=>foreground.value?'directory:'+session.tokens.user:'',
  signal=>request<{layout?:string;licensed?:boolean}>('/app/players/layout',{signal}))
const licensed=computed(()=>display.value?.licensed===true)
const preset=computed(()=>display.value?.layout)
const {container,mode,select}=useLayoutView(()=>'players',
  ()=>preset.value==='list'||preset.value==='compact'?'list':'grid',()=>licensed.value)
const layout=computed(()=>mode.value==='list' && preset.value==='compact'?'compact':mode.value)
function visibility(){foreground.value=!document.hidden && navigator.onLine}
function suspend(){foreground.value=false}
onMounted(()=>{
  document.addEventListener('visibilitychange',visibility)
  window.addEventListener('pagehide',suspend)
  window.addEventListener('pageshow',visibility)
  window.addEventListener('online',visibility)
  window.addEventListener('offline',visibility)
})
onUnmounted(()=>{
  document.removeEventListener('visibilitychange',visibility)
  window.removeEventListener('pagehide',suspend)
  window.removeEventListener('pageshow',visibility)
  window.removeEventListener('online',visibility)
  window.removeEventListener('offline',visibility)
})
// These only reorder/filter already loaded public rows. Keep them on this
// history entry so returning from a profile restores the same directory.
const sort=computed({
  get:()=>route.query.sort==='rating'||route.query.sort==='orders'?route.query.sort:'default',
  set:(value:string)=>{ void router.replace({name:'players',query:{...route.query,sort:value==='default'?undefined:value}}) },
})
const onlineOnly=computed({
  get:()=>route.query.online==='1',
  set:(value:boolean)=>{ void router.replace({name:'players',query:{...route.query,online:value?'1':undefined}}) },
})
const {data:levels,error:levelsError,refresh:retryLevels}=usePublicResource(()=> 'public:player-categories',getPlayerCategories)
const results=computed(()=>{
  const data=state.value.items.filter(item=>!onlineOnly.value||Number(item.isOnline)===1)
  if(sort.value==='rating')data.sort((a,b)=>Number(b.avgRating??0)-Number(a.avgRating??0))
  if(sort.value==='orders')data.sort((a,b)=>Number(b.orderCount??0)-Number(a.orderCount??0))
  return data
})
const state = shallowRef(snapshot(filter.value))
const pending = ref(false), error = ref('')
const marker = ref<HTMLElement>()
let observer: IntersectionObserver | undefined
let active: AbortController | undefined

function submit() {
  const q=keyword.value.trim().slice(0,50)
  void router.push({name:'players',query:{...(q?{q}:{}),...(level.value?{level:level.value}:{}),...(sort.value!=='default'?{sort:sort.value}:{}),...(onlineOnly.value?{online:'1'}:{})}})
}
async function more() {
  if (pending.value || state.value.done) return
  const controller = new AbortController(), search=filter.value
  active = controller
  pending.value = true
  error.value = ''
  try {
    const next = await advance(state.value, controller.signal,search)
    if (!controller.signal.aborted) { state.value = next; preserve(next,search) }
  } catch (e) {
    if (!controller.signal.aborted) error.value = e instanceof Error ? e.message : '加载失败'
  } finally { if (!controller.signal.aborted) pending.value = false }
}
watch([()=>filter.value.keyword,()=>filter.value.level], () => {
  if(route.name!=='players')return
  active?.abort();pending.value=false;error.value=''
  keyword.value=filter.value.keyword;level.value=filter.value.level
  state.value=snapshot(filter.value)
  if(!state.value.at)void more()
},{flush:'sync'})
onMounted(() => {
  if (!state.value.at) void more()
  if ('IntersectionObserver' in window) {
    observer = new IntersectionObserver(entries => {
      if (entries.some(entry => entry.isIntersecting) && !error.value && state.value.at && results.value.length) void more()
    }, { rootMargin: '0px 0px 140px' })
    watch(marker, (element, previous) => {
      if (previous) observer?.unobserve(previous)
      if (element) observer?.observe(element)
    }, { immediate: true })
  }
})
onUnmounted(() => { observer?.disconnect(); active?.abort() })
usePullRefresh(() => {
  active?.abort()
  pending.value = false
  state.value = { items: [], next: 1, at: 0, done: false }
  return more()
})
</script>
<template>
  <section class="stack" aria-label="打手目录">
    <Teleport defer v-if="route.name==='players'" to="#store-header-actions"><button type="button" class="header-action" @click="toggleSearch" aria-label="搜索打手" :aria-expanded="searchOpen"><UiIcon name="header-search"/></button></Teleport>
    <nav v-if="levels?.length" aria-label="打手分组" class="level-strip">
      <button :aria-pressed="!level" @click="level='';submit()">全部打手</button>
      <button v-for="lvl in levels" :key="lvl.id" :aria-pressed="String(lvl.id)===level" @click="level=String(lvl.id);submit()"><PlayerLevelIcon :preset="lvl.iconPreset" :url="lvl.iconUrl" :size="15" />{{lvl.name}}</button>
    </nav>
    <form class="card player-filter" aria-label="打手筛选" @submit.prevent="submit">
      <GooeySearchBar
        v-if="searchOpen"
        ref="searchInput"
        v-model="keyword"
        tag="div"
        class-name="player-search"
        placeholder="搜索打手昵称"
        aria-label="搜索打手"
        input-aria-label="搜索打手昵称"
        @submit="submit"
      />
      <select v-choice v-model="sort" aria-label="已加载打手排序">
        <option value="default">综合排序</option><option value="rating">评分优先</option><option value="orders">接单最多</option>
      </select>
      <select v-choice v-model="level" aria-label="打手等级" @change="submit">
        <option value="">全部等级</option>
        <option v-for="item in levels" :key="item.id" :value="String(item.id)">{{ item.name }}</option>
      </select>
      <label class="check"><input v-model="onlineOnly" type="checkbox">仅在线</label>
      <GridListToggle v-if="licensed && results.length" :model-value="mode" @update:model-value="select" />
      <button v-if="levelsError" class="button" type="button" @click="retryLevels">重试读取等级</button>
    </form>
    <div v-if="!readingLayout || display" ref="container" class="roster" :data-layout="layout">
      <template v-for="player in results" :key="player.id">
        <article v-if="player.id" :data-morph-key="'player:'+player.id" class="roster-row">
          <RouterLink class="player-link" :to="{name:'player',params:{id:player.id}}" @click.capture="rememberSharedMedia">
            <AvatarImage data-morph-cover class="directory-avatar" :src="player.avatar" :data-shared-media="'player:'+player.id" data-shared-end="card"/>
            <div class="player-copy"><strong>{{player.nickname}}<VerifiedPlayerBadge/></strong>
              <small v-if="player.avgRating!=null || player.orderCount!=null || player.gameLevel"><span v-if="player.avgRating!=null"><UiIcon name="svc-star" :size="14"/> {{player.avgRating}}</span><span v-if="player.orderCount!=null">{{player.orderCount}} 单</span><span v-if="player.gameLevel">{{player.gameLevel}}</span></small>
              <div v-if="player.levelName||player.skillTags||player.serviceTypes||player.voiceUrl" class="tags"><span v-if="player.levelName" class="level-tag-pill"><PlayerLevelIcon :preset="player.levelIconPreset" :url="player.levelIconUrl" :size="14" />{{player.levelName}}</span><span v-for="tag in [...new Set([...playerLabels(player.skillTags),...playerLabels(player.serviceTypes),...(player.voiceUrl?['语音介绍']:[])])].filter(tag=>tag!==player.levelName)" :key="tag">{{tag}}</span></div>
            </div>
          </RouterLink>
          <div class="roster-actions"><small v-if="player.isOnline!=null" :class="{online:Number(player.isOnline)===1}">{{Number(player.isOnline)!==1?'离线':player.canOrder===false?'忙碌':'在线'}}</small>
            <RouterLink v-if="canBookPlayer(player,site?.order_purchase_enabled)" class="reserve" @click.capture="rememberSharedMedia" :to="{name:'player',params:{id:player.id},query:{book:'1'}}">预约</RouterLink>
            <template v-else-if="site?.order_purchase_enabled!=='true' && site?.order_contact_purchase_enabled==='true'">
              <a v-if="contactURL(site)" class="reserve" :href="contactURL(site)" rel="noreferrer">咨询</a>
              <CustomerServiceButton v-else label="咨询"/>
            </template>
            <RouterLink v-else class="reserve secondary" :to="{name:'player',params:{id:player.id}}" @click.capture="rememberSharedMedia">主页</RouterLink>
          </div>
        </article>
      </template>
    </div>
    <LoadFeedback :pending="pending && !state.items.length" :error="error" :empty="state.done && !results.length" @retry="more" />
    <p v-if="onlineOnly && !pending && !error && state.at && !state.done && !results.length" class="empty" role="status">当前已加载的打手中暂无在线成员</p>
    <p v-if="pending && state.items.length" class="muted" role="status">正在加载下一页</p>
    <button v-if="state.at && !state.done && !pending && !error" ref="marker" class="button" @click="more">加载更多</button>
  </section>
</template>

<style scoped>
.level-strip {
  display: flex; gap: var(--ui-space-1); overflow-x: auto; padding: var(--ui-space-1);
  border-radius: var(--ui-radius-pill); background: var(--surface);
}
.level-strip button { flex: 1 0 auto; min-height: var(--ui-touch); border: 0; border-radius: var(--ui-radius-pill); background: transparent; color: var(--text); padding-inline: var(--ui-space-3); font-size: .875rem; }
.level-strip [aria-pressed=true] { background: var(--accent); color: var(--on-accent); font-weight: 650; }
.player-filter.card { display: grid; grid-template-columns: minmax(0,1.2fr) minmax(0,1fr) minmax(0,.9fr); align-items: start; gap: var(--ui-space-2); padding: 0; box-shadow: none; background: transparent; }
.player-filter:has(.layout-switch) { grid-template-columns:minmax(0,1fr) minmax(0,1fr) auto 44px; column-gap:4px; }
@media(max-width:360px){
  .player-filter:has(.layout-switch){ grid-template-columns:repeat(2,minmax(0,1fr)); }
  .player-filter .check { justify-self:start; }
  .player-filter .layout-switch { justify-self:end; }
}
.player-filter select, .player-filter .check, .player-search { min-width: 0; min-height: 44px; border: 0; border-radius: var(--ui-radius-pill); background: var(--surface); box-shadow: var(--theme-elevation,var(--ui-shadow)); font-size: .8125rem; }
.player-filter select { appearance:none;padding-inline:var(--ui-space-3) 1.35rem;border-radius:var(--ui-radius-pill);color:var(--text);background-image:linear-gradient(45deg,transparent 50%,currentColor 50%),linear-gradient(135deg,currentColor 50%,transparent 50%);background-position:calc(100% - 13px) center,calc(100% - 9px) center;background-repeat:no-repeat;background-size:4px 4px; }
.player-filter .check {border-radius:var(--ui-radius-pill)}
.player-filter .check input {appearance:none;inline-size:1.75rem;block-size:1.05rem;min-height:0;padding:0;border-radius:1rem;border:1px solid var(--muted);background:radial-gradient(circle at 28% 50%,var(--muted) 4px,transparent 5px);cursor:pointer;transition:background-color var(--ui-motion-fast) ease}
.player-filter .check input:checked{border-color:var(--accent);background:radial-gradient(circle at 72% 50%,var(--on-accent) 4px,transparent 5px),var(--accent)}
@media(forced-colors:active){.player-filter select,.player-filter .check input{appearance:auto}}
.player-filter .check { justify-content: center; gap: var(--ui-space-1); padding-inline: var(--ui-space-2); white-space: nowrap; }
.player-filter .check input { margin: 0; accent-color: var(--accent); }
.player-search { grid-column: 1/-1; }
.player-filter > .button { grid-column: 1/-1; }
.roster { display: grid; gap: var(--ui-space-2); min-width: 0; border-radius: var(--ui-radius-lg); background: var(--surface); box-shadow: var(--theme-elevation,var(--store-shadow)); padding: var(--ui-space-2) var(--ui-space-3); }
.roster:empty { display: none; }
.roster-row { display: grid; grid-template-columns: minmax(0,1fr) auto; gap: var(--ui-space-2); align-items: center; padding-block: var(--ui-space-2); }
.player-link { display: flex; align-items: center; min-width: 0; gap: var(--ui-space-3); }
.directory-avatar { flex: none; width: clamp(48px,14vw,64px); aspect-ratio: 1; border-radius: var(--ui-radius-pill); }
.player-copy { min-width: 0; overflow-wrap: anywhere; }
.player-copy > strong { display: block; font-size: .9375rem; font-weight: 650; line-height: 1.4; }
.player-copy small, .tags { display: flex; flex-wrap: wrap; align-items: center; gap: var(--ui-space-1) var(--ui-space-2); margin-block-start: var(--ui-space-1); }
.player-copy small { font-size: .75rem; color: var(--muted); }
.player-copy small span + span { border-inline-start: 1px solid var(--line); padding-inline-start: var(--ui-space-2); }
.tags { gap: var(--ui-space-1); }
.tags > span { max-width: 100%; background: var(--ui-subtle); border-radius: var(--ui-radius-pill); padding: 1px var(--ui-space-2); font-size: .75rem; line-height: 1.5; }
.level-tag-pill { display: inline-flex; align-items: center; gap: 4px; }
.roster-actions { display: grid; justify-items: end; align-items: center; gap: var(--ui-space-1); }
.roster-actions small { display: inline-flex; align-items: center; gap: var(--ui-space-1); font-size: .75rem; color: var(--muted); }
.roster-actions small::before { content: ''; width: 7px; height: 7px; border: 1.5px solid currentColor; border-radius: var(--ui-radius-pill); }
.roster-actions .online { color: var(--text); font-weight: 600; }
.roster-actions .online::before { background: var(--accent); border-color: var(--accent); }
.reserve, .roster-actions :deep(.button) { display: inline-grid; place-items: center; min-width: 56px; min-height: var(--ui-touch); padding-inline: var(--ui-space-3); border-radius: var(--ui-radius-pill); font-size: .8125rem; }
.reserve { background: var(--accent); color: var(--on-accent); }
.reserve.secondary { background: var(--bg); color: var(--text); }
.roster[data-layout=list] .directory-avatar { width: clamp(60px,18vw,80px); }
.roster[data-layout=list] .roster-actions { align-self: stretch; align-content: space-between; }
.roster[data-layout=compact] .roster-row { padding-block: var(--ui-space-2); }
.roster[data-layout=compact] .directory-avatar { width: 40px; }
.roster[data-layout=grid] { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: var(--ui-space-2); padding: 0; background: none; box-shadow: none; }
.roster[data-layout=grid] .roster-row { display: flex; flex-direction: column; align-items: stretch; justify-content: space-between; padding: var(--ui-space-3); border: 0; border-radius: var(--ui-radius-md); background: var(--surface); box-shadow: var(--theme-elevation,var(--store-shadow)); }
.roster[data-layout=grid] .player-link { flex-direction: column; align-items: start; }
.roster[data-layout=grid] .directory-avatar { width: 100%; aspect-ratio: 1.7; border-radius: var(--ui-radius-sm); }
.roster[data-layout=grid] .roster-actions { display: flex; flex-wrap: wrap; justify-content: space-between; }
</style>
