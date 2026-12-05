<script setup lang="ts">
import GridListToggle from '../../../../contracts/GridListToggle.vue'
import { useLayoutView } from '../../shared/useLayoutView'
import UiIcon from "../../shared/UiIcon.vue"
import { computed,nextTick,onScopeDispose,ref,watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { request } from '../../integrations/http'
import { useHomeResource } from '../../app/homeResource'
import { safeImage } from '../../shared/media'
import HomeBannerCarousel from './HomeBannerCarousel.vue'
import PurchaseDanmaku from './PurchaseDanmaku.vue'
import HomeFlashSales from './HomeFlashSales.vue'
import { bannerSettings } from './bannerSettings'
import { usePurchaseFeed } from './usePurchaseFeed'
import HomeNotices from './HomeNotices.vue'
import { saveTerm } from './searchHistory'
import { contactURL } from '../order/checkout'
import CategoryIcon from './CategoryIcon.vue'
import type GalleryPreview from '../../shared/GalleryPreview.vue'
import { lazyPanel } from '../../shared/lazyPanel'
import CustomerServiceButton from '../chat/CustomerServiceButton.vue'
import { getFeatured, records } from './api'
import { usePublicResource } from '../../shared/useResource'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ProductCards from './ProductCards.vue'
import { useHomeFlashSales } from './useFlashSale'
import { useShellUnread } from '../chat/shellUnread'
const {system}=useShellUnread('user')
const home=useHomeResource()
const {container,mode,select}=useLayoutView(()=>'home',()=>'grid')
const categories=computed(()=>home.data.value?.categories)
const brand=computed(()=>home.data.value?.site)
const router=useRouter(),route=useRoute(), search=ref('')
const {items:flashSales,now:flashNow}=useHomeFlashSales(()=>route.name==='home')
// Only public facet IDs and sort modes belong to this browser history entry.
// Do not retain the search field, a response or a component instance.
const previous=router.options.history.state
const chosen=ref(typeof previous.homeGroup==='string' && /^[1-9]\d{0,18}$/.test(previous.homeGroup)?previous.homeGroup:'')
const searching=ref(false),field=ref<HTMLInputElement>(),lens=ref<HTMLButtonElement>(),submitting=ref(false)
const {view:SearchSuggestions,load:loadSuggestions}=lazyPanel(()=>import('./HomeSearchSuggestions.vue'))
const suggestionsFailed=ref(false)
async function openSearch(){
  searching.value=true; suggestionsFailed.value=false
  try { await loadSuggestions() } catch { suggestionsFailed.value=true }
}
function pickTerm(term:string){search.value=term;field.value?.focus({preventScroll:true})}
function cancelSearch(){search.value='';searching.value=false;lens.value?.focus({preventScroll:true})}
async function searchCatalog(){
  const q=search.value.trim().slice(0,50)
  if(!q){field.value?.focus();return}
  if(submitting.value)return
  saveTerm(q); searching.value=false
  submitting.value=true
  try{await router.push({name:'catalog',query:{q}})}finally{submitting.value=false}
}
function leaveSearch(event:FocusEvent){
  if(!event.currentTarget || (event.currentTarget as HTMLElement).contains(event.relatedTarget as Node|null))return
  searching.value=false
}
const {data:groups}=usePublicResource(()=> 'public:recommend-groups',()=>request<Array<{id:number;name:string}>>('/product/recommend/categories'))
const sort=ref('sort'),sortDialog=ref<HTMLDialogElement>()
const sortOptions=[
  ['sort','综合排序'],['sales','销量排序'],['newest','最新发布'],
  ['price_asc','价格由低到高'],['price_desc','价格由高到低'],
]
if(typeof previous.homeSort==='string' && sortOptions.some(([value])=>value===previous.homeSort))sort.value=previous.homeSort
// The aggregate carries the initial default window only. After interacting with
// a filter, including returning to “全部”, read live prices, never a result-cache entry.
const initialWindow=ref(!chosen.value && sort.value==='sort')
watch([chosen,sort],([homeGroup,homeSort])=>{
  initialWindow.value=false
  if(route.name==='home')history.replaceState({...history.state,homeGroup,homeSort},'')
},{flush:'sync'})
watch(groups,rows=>{
  if(chosen.value && Array.isArray(rows) && !rows.some(row=>String(row.id)===chosen.value))chosen.value=''
},{immediate:true})
function openSort(event:MouseEvent){
  const el=sortDialog.value
  if(!el||el.open)return
  if(event.currentTarget instanceof HTMLElement)event.currentTarget.focus({preventScroll:true})
  el.showModal()
}
function applySort(value:string){sort.value=value;sortDialog.value?.close()}
const filtered=useScopedResource(()=>initialWindow.value?'':JSON.stringify([chosen.value,sort.value]),
  signal=>getFeatured(chosen.value||undefined,sort.value,signal))
const pending=computed(()=>initialWindow.value?home.pending.value:filtered.pending.value)
const error=computed(()=>initialWindow.value?home.error.value:filtered.error.value)
function refresh(){return initialWindow.value?home.reload():filtered.reload()}
type Banner=NonNullable<typeof home.data.value>['banners'][number]
const bannersPending=home.pending
type PublicNotice={id:number|string;title:string;content?:string;popupDisplay?:number;updatedAt?:string;createdAt?:string}
const {data:notices}=usePublicResource(()=> 'public:home-notices',()=>request<PublicNotice[]>('/system/notice/active'))
const externalService=computed(()=>contactURL(brand.value))
const {data:feed}=usePurchaseFeed(()=>route.name==='home')
const bannerConfig=computed(()=>bannerSettings(brand.value))
const icons=computed(()=>(home.data.value?.banners??[]).filter(x=>safeImage(x.imageUrl)))
const previewSource=ref(''),bannerPreview=ref<InstanceType<typeof GalleryPreview>>()
const {view:Gallery,load:loadGallery}=lazyPanel(()=>import('../../shared/GalleryPreview.vue'))
const previewIssue=ref('')
let previewAttempt=0
onScopeDispose(()=>{previewAttempt++})
async function previewBanner(item:Banner,event:MouseEvent){
  const ticket=++previewAttempt,trigger=event.currentTarget
  previewIssue.value=''
  try {
    await loadGallery()
    if(ticket!==previewAttempt || !(trigger instanceof HTMLElement) || !trigger.isConnected || document.querySelector('dialog[open]'))return
    previewSource.value=safeImage(item.imageUrl)
    await nextTick()
    if(ticket===previewAttempt)bannerPreview.value?.open(0,trigger)
  } catch {
    if(ticket===previewAttempt) previewIssue.value='活动图片暂时无法打开，请再点一次图片重试'
  }
}
const featured = computed(() => initialWindow.value?home.data.value?.products??[]:records(filtered.data.value))
</script>
<template>
  <Teleport defer v-if="route.name==='home'" to="#store-header-actions">
    <div class="shop-toolbar">
      <template v-if="brand && brand.customer_service_home_icon_visible!=='false'">
        <a v-if="externalService" class="header-action" aria-label="联系客服" :href="externalService" rel="noreferrer"><UiIcon name="header-headset"/></a>
        <CustomerServiceButton v-else label="联系客服" icon-only/>
      </template>
      <RouterLink class="header-action badge-anchor" to="/inbox" aria-label="通知" :aria-description="system?system+'条未读系统通知':undefined"><UiIcon name="header-bell"/><i v-if="system" class="badge-indicator" aria-hidden="true"/></RouterLink>
    </div>
  </Teleport>
  <section class="section storefront-hero" aria-label="店铺">
    <HomeBannerCarousel :items="icons" :settings="bannerConfig" :pending="bannersPending" @preview="previewBanner">
      <template #overlay><PurchaseDanmaku :feed="feed" :inline="!icons.length"/></template>
    </HomeBannerCarousel>
    <Gallery v-if="Gallery && previewSource" ref="bannerPreview" :urls="[previewSource]" label="活动图片"/>
    <p v-if="previewIssue" role="alert">{{ previewIssue }}</p>
  </section>
  <section class="section home-categories" aria-labelledby="browse-heading">
    <h2 id="browse-heading" class="sr-title">按分类找服务</h2>
    <div class="browse-tools" @focusout="leaveSearch">
      <form class="home-search" role="search" aria-label="搜索服务" @submit.prevent="searchCatalog"
        @keydown.esc="!$event.isComposing && cancelSearch()">
        <button ref="lens" class="icon-button" type="submit" aria-label="搜索"><UiIcon name="header-search" :size="18"/></button>
        <input ref="field" v-model="search" type="search" enterkeyhint="search" maxlength="50" aria-label="搜索你需要的服务" placeholder="搜索你需要的服务" @focus="openSearch">
        <button v-if="search" type="button" aria-label="清空搜索" @click="search='';field?.focus()"><UiIcon name="ui-close" :size="16"/></button>
        <button v-if="searching" class="cancel-search" type="button" @click="cancelSearch">取消</button>
      </form>
      <template v-if="searching">
        <SearchSuggestions v-if="SearchSuggestions" :search="search" :categories="categories" @pick="pickTerm" @submit="searchCatalog"/>
        <div v-else-if="suggestionsFailed" role="status">快速推荐暂不可用。<button class="button" type="button" @click="openSearch">重试</button></div>
        <span v-else class="visually-hidden" role="status">正在加载搜索推荐</span>
      </template>
    </div>
    <div v-if="categories?.length" class="cards">
      <template v-for="(category,i) in categories.slice(0, 8)" :key="category.id">
        <RouterLink v-if="category.id" class="button" :to="{ name: 'catalog', query: category.hasChildren ? {parent:category.id} : {category:category.id} }">
          <CategoryIcon :category="category" :fallback="['category-escort','category-companion','category-training','category-challenge'][i%4]!"/>
          <span>{{ category.name }}</span>
        </RouterLink>
      </template>
    </div>
    <LoadFeedback :pending="home.pending.value && !categories" :error="!initialWindow?home.error.value:''" @retry="home.reload" />
  </section>
  <HomeNotices :items="notices" :every-visit="brand ? brand.notice_popup_every_visit==='true' : undefined"/>
  <HomeFlashSales :items="flashSales" :now="flashNow"/>
  <section class="section" aria-labelledby="featured-heading">
    <div class="heading featured-head">
      <h2 id="featured-heading">推荐服务</h2>
      <div class="featured-tools">
        <button type="button" class="button" aria-haspopup="dialog" @click="openSort">更多</button>
        <GridListToggle v-if="featured.length" :model-value="mode" @update:model-value="select" />
      </div>
      <div v-if="Array.isArray(groups)&&groups.length" class="head-topics" aria-label="推荐分类">
        <button class="button" :aria-pressed="!chosen" @click="chosen=''">全部</button>
        <button v-for="group in groups" :key="group.id" class="button" :aria-pressed="String(group.id)===chosen" @click="chosen=String(group.id)">{{ group.name }}</button>
      </div>
    </div>
    <dialog ref="sortDialog" class="sort-sheet ui-overlay-frame" data-presentation="sheet" aria-labelledby="sort-title">
      <header class="heading ui-overlay-head">
        <h2 id="sort-title" class="ui-overlay-title">商品排序</h2>
        <button type="button" class="button ui-overlay-close" aria-label="关闭" autofocus @click="sortDialog?.close()"><UiIcon name="ui-close"/></button>
      </header>
      <div class="ui-overlay-body stack">
        <button v-for="[value,label] in sortOptions" :key="value" type="button" class="button"
          :class="{primary:sort===value}" :aria-pressed="sort===value" @click="applySort(value)">{{ label }}</button>
      </div>
      <footer class="ui-overlay-foot"><RouterLink class="button" to="/catalog" @click="sortDialog?.close()">查看全部商品</RouterLink></footer>
    </dialog>

    <div v-if="featured.length" ref="container"><ProductCards :layout="mode" :items="featured" :card-media-default="brand?.product_card_media" /></div>
    <LoadFeedback :pending="pending && !featured.length" :error="error" :empty="!featured.length" @retry="refresh" />
  </section>
</template>

<style scoped>
.storefront-hero{gap:var(--ui-space-2);margin:0;min-width:0}
.head-topics{display:flex;min-width:0;gap:var(--ui-space-2);overflow-x:auto;scrollbar-width:none}
.head-topics::-webkit-scrollbar{display:none}
.browse-tools{display:grid;gap:var(--ui-space-2)}
.home-search{display:flex;align-items:center;width:100%;border-radius:var(--ui-radius-pill);background:var(--ui-subtle);padding-inline:var(--ui-space-1) var(--ui-space-2);border:1px solid transparent;transition:background-color var(--ui-motion-normal) ease,box-shadow var(--ui-motion-normal) ease,border-color var(--ui-motion-normal) ease}
.home-search:focus-within{background:var(--surface);border-color:color-mix(in srgb,var(--text) 14%,transparent);box-shadow:0 0 0 3px color-mix(in srgb,var(--text) 7%,transparent),0 4px 16px rgb(0 0 0 / .05)}
.home-search input{flex:1;min-width:0;border:0;background:transparent;padding-inline:0;border-radius:0;box-shadow:none}
.home-search input:focus,.home-search input:focus-visible{outline:none;border-color:transparent;background:transparent;box-shadow:none}
.home-search input::-webkit-search-cancel-button{-webkit-appearance:none}
.home-search button{flex:none;background:none;border:0;color:var(--text);min-height:var(--ui-touch);min-width:var(--ui-touch)}
.home-search .cancel-search{font-size:.8125rem;color:var(--muted);padding-inline:6px;min-width:auto}
.home-categories { min-width: 0; gap: var(--ui-space-2); padding: var(--ui-space-3); margin: 0; border-radius: var(--ui-radius-lg); background: var(--surface); box-shadow: var(--theme-elevation,var(--store-shadow)); }
.home-categories h2, .featured-head h2 { font-size: .9375rem; font-weight: 650; line-height: 1.4; }

.home-categories .cards {
  /* Keep four columns where they fit, reflow instead of shrinking an 80px icon. */
  grid-template-columns: repeat(auto-fill,minmax(max(80px,calc((100% - 3 * var(--ui-space-1)) / 4)),1fr));
  gap: var(--ui-space-1);
}
.home-categories .feedback-error { box-shadow: none; border-radius: 0; }
.home-categories .button { background: transparent; flex-direction: column; justify-content: start; gap: var(--ui-space-1); padding: var(--ui-space-1) 0; border: 0; color: var(--text); font-size: .8125rem; font-weight: 500; line-height: 1.35; overflow-wrap: anywhere; text-align: center; }
.featured-head { display:grid;grid-template-columns:minmax(0,1fr) auto;gap:var(--ui-space-1) var(--ui-space-2); }
.featured-tools { display:flex;align-items:center;gap:var(--ui-space-1); }
.head-topics { grid-column:1/-1; padding: var(--ui-space-1) 0; }
.head-topics button, .featured-tools > .button { flex: none; white-space:nowrap; min-height:44px; border-radius: var(--ui-radius-pill); background: var(--surface); color: var(--text); font-size: .8125rem; padding-inline: var(--ui-space-3); }
.head-topics [aria-pressed=true] { background: var(--accent); border-color: var(--accent); color: var(--on-accent); font-weight: 650; }
.sr-title { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
.sort-sheet .ui-overlay-foot .button { inline-size:100%; }
</style>
