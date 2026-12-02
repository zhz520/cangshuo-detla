<script setup lang="ts">
import UiIcon from "../../shared/UiIcon.vue"
import { computed,nextTick,onMounted,onScopeDispose,ref,watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { request } from '../../integrations/http'
import { legacyDestination,safeReturn } from '../../app/legacy'
import { useHomeResource } from '../../app/homeResource'
import { safeImage } from '../../shared/media'
import HomeBannerContent from './HomeBannerContent.vue'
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
import { displayPrice } from '../../shared/displayPrice'
import { useHomeFlashSales } from './useFlashSale'
const home=useHomeResource()
const categories=computed(()=>home.data.value?.categories)
const brand=computed(()=>home.data.value?.site)
const router=useRouter(),route=useRoute(), search=ref('')
const {items:flashSales}=useHomeFlashSales(()=>route.name==='home')
const flashTime=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'})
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
const bannerRail=ref<HTMLElement>(),activeBanner=ref(0)
function bannerStep(){
  const slides=bannerRail.value?.children
  return slides&&slides.length>1?(slides[1] as HTMLElement).offsetLeft-(slides[0] as HTMLElement).offsetLeft:0
}
function syncBanner(){
  const step=bannerStep()
  activeBanner.value=step?Math.max(0,Math.min(icons.value.length-1,Math.round(bannerRail.value!.scrollLeft/step))):0
}
function goBanner(index:number){
  const rail=bannerRail.value,step=bannerStep()
  if(!rail||!step)return
  rail.scrollTo({left:step*((index+icons.value.length)%icons.value.length),behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth'})
}
// A long campaign list must not expand the controls beyond the mobile viewport.
const dots=computed(()=>{
  const count=icons.value.length,start=Math.max(0,Math.min(activeBanner.value-2,count-5))
  return Array.from({length:Math.min(5,count)},(_,i)=>start+i)
})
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
type Feed={nickname:string;product_name:string}
const bannersPending=home.pending
type PublicNotice={id:number|string;title:string;content?:string;popupDisplay?:number;updatedAt?:string;createdAt?:string}
const {data:notices}=usePublicResource(()=> 'public:home-notices',()=>request<PublicNotice[]>('/system/notice/active'))
const externalService=computed(()=>contactURL(brand.value))
const {data:feed}=usePublicResource(()=> 'public:purchase-feed',()=>request<{enabled:boolean;items:Feed[]}>('/app/display/purchase-feed'))
const icons=computed(()=>(home.data.value?.banners??[]).filter(x=>safeImage(x.imageUrl)))
const previewSource=ref(''),bannerPreview=ref<InstanceType<typeof GalleryPreview>>()
const {view:Gallery,load:loadGallery}=lazyPanel(()=>import('../../shared/GalleryPreview.vue'))
const previewIssue=ref('')
let previewAttempt=0
onScopeDispose(()=>{previewAttempt++})
const previewOnly=(item:Banner)=>item.linkType==='none'||!(item.linkValue??'').trim()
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
const count=ref(0),hidden=ref(false)
const purchases=computed(()=>feed.value?.enabled===true&&Array.isArray(feed.value.items)?feed.value.items.slice(0,20):[])
const purchase=computed(()=>purchases.value[count.value % (purchases.value.length||1)])
const visible=ref(false),reduced=ref(false),rotationPaused=ref(false),hover=ref(false),inside=ref(false)
const motion=import.meta.env.SSR?undefined:matchMedia('(prefers-reduced-motion: reduce)')
function toggleRotation(){
  rotationPaused.value=!rotationPaused.value
  if(!rotationPaused.value){inside.value=false;hover.value=false} // Explicit play takes precedence until the next interaction.
}
function syncEnvironment(){visible.value=document.visibilityState==='visible';reduced.value=!!motion?.matches}
onMounted(()=>{
  syncEnvironment();motion?.addEventListener('change',syncEnvironment)
  document.addEventListener('visibilitychange',syncEnvironment)
})
onScopeDispose(()=>{if(import.meta.env.SSR)return;motion?.removeEventListener('change',syncEnvironment);document.removeEventListener('visibilitychange',syncEnvironment)})
watch(()=>visible.value&&!reduced.value&&!hidden.value&&purchases.value.length>1,(enabled,_,cleanup)=>{
  if(enabled){const timer=setInterval(()=>count.value++,4200);cleanup(()=>clearInterval(timer))}
})
watch(()=>visible.value&&!reduced.value&&!rotationPaused.value&&!hover.value&&!inside.value&&icons.value.length>1,(enabled,_,cleanup)=>{
  if(enabled){
    const timer=setInterval(()=>{if(!document.querySelector('dialog[open]'))goBanner(activeBanner.value+1)},4500)
    cleanup(()=>clearInterval(timer))
  }
})
function bannerLink(item:Banner){
  const value=(item.linkValue??'').trim()
  if(!value || item.linkType==='none')return ''
  if(item.linkType==='product'&&/^[1-9]\d{0,18}$/.test(value))return '/products/'+value
  if(value.startsWith('/pages')){
    const path=legacyDestination('/','','#'+value)
    return path&&path!=='/unavailable'?safeReturn(path):''
  }
  if(/^https?:\/\/[^\s\\]+$/i.test(value)){
    try{const url=new URL(value);if(url.hostname&&!url.username&&!url.password)return url.href}catch{ /* invalid configured link */ }
  }
  return ''
}
const slides=computed(()=>icons.value.map((item,index)=>{
  const url=bannerLink(item),zoom=!url&&previewOnly(item)
  const label=zoom?'放大'+(item.title||'活动图片'):item.title||item.buttonText||'活动详情'
  return {item,url,zoom,label,external:/^https?:\/\//i.test(url),content:{item,eager:index===0}}
}))
const featured = computed(() => initialWindow.value?home.data.value?.products??[]:records(filtered.data.value))
</script>
<template>
  <Teleport defer v-if="route.name==='home'" to="#store-header-actions">
    <div class="shop-toolbar">
      <template v-if="brand && brand.customer_service_home_icon_visible!=='false'">
        <a v-if="externalService" class="header-action" aria-label="联系客服" :href="externalService" rel="noreferrer"><UiIcon name="header-headset"/></a>
        <CustomerServiceButton v-else label="联系客服" icon-only/>
      </template>
      <RouterLink class="header-action" to="/inbox" aria-label="通知"><UiIcon name="header-bell"/></RouterLink>
    </div>
  </Teleport>
  <section class="section storefront-hero" aria-label="店铺">
    <div v-if="icons.length" class="carousel" @pointerenter="hover=$event.pointerType==='mouse'" @pointerleave="hover=false"
      @focusin="inside=true" @focusout="inside=!!$event.relatedTarget && ($event.currentTarget as HTMLElement).contains($event.relatedTarget as Node)">
    <div ref="bannerRail" class="banner-strip" role="region" aria-label="活动" tabindex="0"
      @pointerdown="rotationPaused=true" @scroll.passive="syncBanner" @keydown.left.prevent="goBanner(activeBanner-1)" @keydown.right.prevent="goBanner(activeBanner+1)"
      @keydown.home.prevent="goBanner(0)" @keydown.end.prevent="goBanner(icons.length-1)">
    <div v-for="{item,url,external,zoom,label,content} in slides" :key="item.id" class="banner">
      <a v-if="external" class="banner-face" :href="url" rel="noreferrer" :aria-label="label"><HomeBannerContent v-bind="content"/></a>
      <RouterLink v-else-if="url" class="banner-face" :to="url" :aria-label="label"><HomeBannerContent v-bind="content"/></RouterLink>
      <button v-else-if="zoom" type="button" class="banner-face" :aria-label="label" @click="previewBanner(item,$event)"><HomeBannerContent v-bind="content"/></button>
      <div v-else class="banner-face"><HomeBannerContent v-bind="content"/></div>
    </div></div>
    <div v-if="icons.length>1" class="banner-controls" role="group" aria-label="活动轮播控制">
      <button v-for="i in dots" :key="i" type="button" :aria-label="'查看第 '+(i+1)+' 张活动'" :aria-current="i===activeBanner?'true':undefined" @click="rotationPaused=true;goBanner(i)"><span/></button>
      <button v-if="!reduced" class="rotation" type="button" :aria-label="rotationPaused?'继续轮播':'暂停轮播'" @click="toggleRotation"><UiIcon :name="rotationPaused?'ui-play':'ui-pause'" :size="14"/></button>
    </div>
    </div>
    <Gallery v-if="Gallery && previewSource" ref="bannerPreview" :urls="[previewSource]" label="活动图片"/>
    <p v-if="previewIssue" role="alert">{{ previewIssue }}</p>
    <RouterLink v-if="!icons.length" class="fallback-banner" :class="{'awaiting-banner':bannersPending}"
      aria-label="浏览服务分类" to="/catalog" />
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
          <CategoryIcon :src="category.icon" :size="category.iconSize" :fallback="['category-escort','category-companion','category-training','category-challenge'][i%4]!"/>
          <span>{{ category.name }}</span>
        </RouterLink>
      </template>
    </div>
    <LoadFeedback :pending="home.pending.value && !categories" :error="!initialWindow?home.error.value:''" @retry="home.reload" />
  </section>
  <HomeNotices :items="notices" :every-visit="brand ? brand.notice_popup_every_visit==='true' : undefined"/>
  <aside v-if="purchase && !hidden" class="heading purchase-ticker" aria-label="最近购买动态">
    <RouterLink :to="{name:'display',query:{tab:'feed'}}">{{ purchase.nickname }} 已购买 {{ purchase.product_name }} <UiIcon name="ui-next" :size="16"/></RouterLink>
    <button class="button" aria-label="关闭购买动态" @click="hidden=true"><UiIcon name="ui-close" :size="16"/></button>
  </aside>
  <section v-if="flashSales.length" class="section" aria-labelledby="flash-heading">
    <div class="heading"><h2 id="flash-heading">限时秒杀</h2></div>
    <ul class="flash-list">
      <li v-for="sale in flashSales" :key="sale.id" class="flash-card">
        <div class="flash-copy">
          <strong>{{ sale.productName }}</strong>
          <span v-if="sale.state==='UPCOMING'" class="muted">{{ flashTime.format(sale.startsAtMs) }} 开抢</span>
          <span v-else-if="sale.state==='SOLD_OUT'" class="muted">已售罄</span>
          <span v-else-if="!sale.published" class="muted">上架中</span>
          <span v-else class="muted">{{ flashTime.format(sale.endsAtMs) }} 结束 · 剩余 {{ sale.remainingStock }} 份</span>
        </div>
        <div class="flash-cta">
          <strong class="price">¥{{ displayPrice(sale.price) }}</strong>
          <RouterLink v-if="sale.state==='LIVE' && sale.published" class="button primary"
            :to="{name:'product',params:{id:sale.productId},query:{flash:String(sale.id)}}" :aria-label="'查看秒杀：'+sale.productName">查看</RouterLink>
        </div>
      </li>
    </ul>
  </section>
  <section class="section" aria-labelledby="featured-heading">
    <div class="heading featured-head">
      <h2 id="featured-heading" :class="{ 'sr-title':Array.isArray(groups)&&groups.length }">推荐服务</h2>
      <div v-if="Array.isArray(groups)&&groups.length" class="head-topics" aria-label="推荐分类">
      <button class="button" :aria-pressed="!chosen" @click="chosen=''">全部</button>
      <button v-for="group in groups" :key="group.id" class="button" :aria-pressed="String(group.id)===chosen" @click="chosen=String(group.id)">{{ group.name }}</button>
      </div>
      <button type="button" class="button" aria-haspopup="dialog" @click="openSort">更多</button>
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

    <ProductCards v-if="featured.length" :items="featured" :card-media-default="brand?.product_card_media" />
    <LoadFeedback :pending="pending && !featured.length" :error="error" :empty="!featured.length" @retry="refresh" />
  </section>
</template>

<style scoped>
.flash-list { list-style:none; padding:0; margin:0; display:grid; gap:var(--ui-space-2); }
.flash-card { display:flex; justify-content:space-between; gap:var(--ui-space-3); padding:var(--ui-space-3); border-radius:var(--ui-radius-lg); background:var(--surface); }
.flash-copy,.flash-cta { display:grid; align-content:center; gap:var(--ui-space-1); min-width:0; }
.flash-copy { overflow-wrap:anywhere; }
.flash-cta { justify-items:end; white-space:nowrap; }
.flash-cta .button { min-height:44px; }
.storefront-hero { --store-banner-ratio:2.2; gap: var(--ui-space-2); margin: 0; min-width: 0; }
.banner-strip, .head-topics { display: flex; min-width: 0; gap: var(--ui-space-2); overflow-x: auto; }
.carousel{min-width:0;position:relative}
.banner-strip { scroll-snap-type:x mandatory;overscroll-behavior-x:contain;scrollbar-width:none }
.banner-strip::-webkit-scrollbar,.head-topics::-webkit-scrollbar{display:none}
.head-topics{scrollbar-width:none}

.banner { position: relative; flex: 0 0 100%; min-width: 0; overflow: hidden; border-radius: var(--ui-radius-lg); background: var(--surface); scroll-snap-align: start; }
.banner,.fallback-banner { aspect-ratio:var(--store-banner-ratio); }
.banner-face{display:block;width:100%;height:100%;padding:0;border:0;background:transparent;color:inherit;text-align:start;font:inherit}
.banner-face:focus-visible{outline-offset:-3px}
.fallback-banner {
  display:block; width:100%; border-radius:var(--ui-radius-lg);
  background:var(--surface) url('/static/images/home-hero-operator.jpg') center 38% / cover no-repeat;
}
/* Keep the live category link and its footprint while the tenant banner resolves.
   Don't fetch the bundled fallback photograph if the next paint will replace it. */
.fallback-banner.awaiting-banner { background-image: none; background-color: var(--ui-subtle); }
/* Minimal page dots live inside the media's lower edge and never create a control row.
   Only the dots accept pointers; the surrounding track stays swipeable. */
.banner-controls{position:absolute;z-index:2;inset-block-end:var(--ui-space-2);inset-inline:0;display:flex;justify-content:center;align-items:center;pointer-events:none;color:var(--text)}
.banner-controls button{pointer-events:auto;display:grid;place-items:center;width:24px;min-height:24px;padding:0;background:none;border:0;color:inherit}
.banner-controls button:focus-visible{outline-offset:0}
.banner-controls span{width:5px;height:5px;border-radius:var(--ui-radius-pill);background:var(--surface);box-shadow:0 0 0 1px rgb(0 0 0 / .25);opacity:.8}
.banner-controls [aria-current=true] span{width:14px;opacity:1;background:var(--surface)}
.banner-controls .rotation{margin-inline-start:var(--ui-space-2);opacity:0;width:24px;color:var(--surface)}
.banner-controls:focus-within .rotation{opacity:1}.browse-tools{display:grid;gap:var(--ui-space-2)}
.home-search{display:flex;align-items:center;width:100%;border-radius:var(--ui-radius-pill);background:var(--ui-subtle);padding-inline:var(--ui-space-1) var(--ui-space-2);border:1px solid transparent;transition:background-color var(--ui-motion-normal) ease,box-shadow var(--ui-motion-normal) ease,border-color var(--ui-motion-normal) ease}
.home-search:focus-within{background:var(--surface);border-color:color-mix(in srgb,var(--text) 14%,transparent);box-shadow:0 0 0 3px color-mix(in srgb,var(--text) 7%,transparent),0 4px 16px rgb(0 0 0 / .05)}
.home-search input{flex:1;min-width:0;border:0;background:transparent;padding-inline:0;border-radius:0;box-shadow:none}
.home-search input:focus,.home-search input:focus-visible{outline:none;border-color:transparent;background:transparent;box-shadow:none}
.home-search input::-webkit-search-cancel-button{-webkit-appearance:none}
.home-search button{flex:none;background:none;border:0;color:var(--text);min-height:var(--ui-touch);min-width:var(--ui-touch)}
.home-search .cancel-search{font-size:.8125rem;color:var(--muted);padding-inline:6px;min-width:auto}
.purchase-ticker>a{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.banner-controls .rotation{font-size:.85rem;color:var(--text)}
.purchase-ticker { min-width: 0; color: var(--muted); font-size: .8125rem; }
.purchase-ticker { gap: var(--ui-space-2); }
.purchase-ticker > .button { flex: none; background: transparent; }
.home-categories { min-width: 0; gap: var(--ui-space-2); padding: var(--ui-space-3); margin: 0; border-radius: var(--ui-radius-lg); background: var(--surface); box-shadow: var(--theme-elevation,var(--store-shadow)); }
.home-categories h2, .featured-head h2 { font-size: .9375rem; font-weight: 650; line-height: 1.4; }

.home-categories .cards {
  /* Keep four columns where they fit, reflow instead of shrinking an 80px icon. */
  grid-template-columns: repeat(auto-fill,minmax(max(80px,calc((100% - 3 * var(--ui-space-1)) / 4)),1fr));
  gap: var(--ui-space-1);
}
.home-categories .feedback-error { box-shadow: none; border-radius: 0; }
.home-categories .button { background: transparent; flex-direction: column; justify-content: start; gap: var(--ui-space-1); padding: var(--ui-space-1) 0; border: 0; color: var(--text); font-size: .8125rem; font-weight: 500; line-height: 1.35; overflow-wrap: anywhere; text-align: center; }
.featured-head { gap: var(--ui-space-2); }
.head-topics { flex: 1; padding: var(--ui-space-1) 0; }
.head-topics button, .featured-head > button { flex: none; min-height: 38px; border-radius: var(--ui-radius-pill); background: var(--surface); color: var(--text); font-size: .8125rem; padding-inline: var(--ui-space-3); }
.head-topics [aria-pressed=true] { background: var(--accent); border-color: var(--accent); color: var(--on-accent); font-weight: 650; }
.sr-title { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
.sort-sheet .ui-overlay-foot .button { inline-size:100%; }
</style>
