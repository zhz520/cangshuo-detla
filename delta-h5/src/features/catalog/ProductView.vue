<script setup lang="ts">
import { choice as vChoice } from "../../shared/choice"
import { displayPrice } from '../../shared/displayPrice'
import UiIcon from "../../shared/UiIcon.vue"
import { computed,defineAsyncComponent,onScopeDispose,ref,shallowRef,watch } from 'vue'
import {readEntryProduct,readEntrySkus} from '../../app/detailEntry'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import { productGallery } from '../../shared/publicImage'
import { productTeaser } from '../../shared/sharedMedia'
import { safeImage } from '../../shared/media'
import ProductCart from './ProductCart.vue'
import GalleryPreview from '../../shared/GalleryPreview.vue'
import PublicReviews from './PublicReviews.vue'
import CustomerServiceButton from '../chat/CustomerServiceButton.vue'
import { useRoute,useRouter } from 'vue-router'
import { useProductFlashSale } from './useFlashSale'
import { usePublicResource } from '../../shared/useResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MediaImage from '../../shared/MediaImage.vue'
import { detailMediaPresentation } from './detailMedia'
import CollectionButton from './CollectionButton.vue'
import { localTables as vLocalTables } from '../../shared/localTables'
import { contactURL, getPurchasePolicy } from '../order/checkout'
import OrderQuantity from './OrderQuantity.vue'
import AnimatedPrice from '../../shared/AnimatedPrice.vue'
import type { ProductAddon } from './addons'
import { inQuantityRange,purchaseNotice,quantityBounds,salesToShow,stageNotice } from './purchaseRules'
const OrderNotice=defineAsyncComponent(()=>import('./OrderNotice.vue'))
const route=useRoute(),router=useRouter(),session=useSession()
const id=computed(()=>route.name==='product'?String(route.params.id):'')
const player=computed(()=>typeof route.query.player==='string' && /^[1-9]\d{0,18}$/.test(route.query.player)?route.query.player:'')
// Price is scoped to this visit; never put a complete product in the public 45 s cache.
const { data, pending, error, reload:refresh } = useScopedResource(()=>id.value,s=>readEntryProduct(id.value,s))
const item = computed(() => data.value?.product ?? data.value)
const sku=useScopedResource(()=>id.value,s=>readEntrySkus(id.value,s))
const chosenSku=ref('')
const chosenAddons=ref<string[]>([])
watch(id,()=>{chosenSku.value='';chosenAddons.value=[]})
const availableAddons=computed<ProductAddon[]>(()=>{
  const raw=(item.value as {addons?:unknown}|undefined)?.addons
  return Array.isArray(raw)?raw.filter((a):a is ProductAddon=>Boolean(a&&typeof a==='object'&&'id' in a&&'name' in a)):[]
})
const selectedAddonItems=computed(()=>availableAddons.value.filter(a=>chosenAddons.value.includes(String(a.id))))
const addonSum=computed(()=>selectedAddonItems.value.reduce((sum,a)=>sum+(Number(a.price)||0),0))
function toggleAddon(addonId:string|number){
  const key=String(addonId)
  chosenAddons.value=chosenAddons.value.includes(key)?chosenAddons.value.filter(x=>x!==key):[...chosenAddons.value,key]
}
const availableSkus=computed(()=>sku.data.value?.items.filter(s=>Number(s.stock)>=quantityBounds(item.value).min)??[])
// Only list/recommend responses contain skuStartingPrice. On detail use the published catalog,
// not the product's base price; checkout still requests its own authoritative quote.
const startingPrice=computed(()=>{
  const prices=availableSkus.value.map(s=>Number(unitSkuPrice(s))).filter(price=>Number.isFinite(price)&&price>0)
  return prices.length?Math.min(...prices):undefined
})
const skuReady=computed(()=>!!sku.data.value && (!sku.data.value.required || availableSkus.value.some(s=>String(s.id)===chosenSku.value)))
const selectedSku=computed(()=>sku.data.value?.items.find(s=>String(s.id)===chosenSku.value))
function unitSkuPrice(row:{currentPrice?:number|string|null;price:number|string}) {
  return row.currentPrice ?? (Number(item.value?.priceHikeEnabled)===1 ? undefined : row.price)
}
const sold=computed(()=>salesToShow(item.value))
const bounds=computed(()=>quantityBounds(item.value,selectedSku.value?.stock))
const quantity=ref(1)
watch([id,bounds],([next,limits],previous)=>{
  const current=next===previous?.[0]?quantity.value:limits.min
  quantity.value=limits.max<limits.min?limits.min:Math.max(limits.min,Math.min(limits.max,current))
},{immediate:true,flush:'sync'})
// Load the same allow-list sanitizer only when this detail actually contains markup.
const source = computed(() => item.value?.detail ?? item.value?.description)
const sanitize = shallowRef<typeof import('../../shared/richText').richText>()
const richFailed = ref(false)
let loadingRich = false, disposed = false
onScopeDispose(() => { disposed = true })
async function loadRich(){
  if(!source.value || sanitize.value || loadingRich || disposed)return
  loadingRich=true;richFailed.value=false
  try{
    const {richText}=await import('../../shared/richText')
    if(!disposed)sanitize.value=richText
  }catch{if(!disposed)richFailed.value=true}
  finally{loadingRich=false}
}
watch(source,()=>{void loadRich()},{immediate:true})
// Only functions are retained; read the active route's text at render time, never stale markup.
const details = computed(() => source.value && sanitize.value ? sanitize.value(source.value) : '')
const policy = usePublicResource(() => 'public:purchase-policy', () => getPurchasePolicy())
const external=computed(()=>contactURL(policy.data.value))
const categoryName=computed(()=>data.value?.categoryName)
const limitLabel=computed(()=>{
  const product=item.value
  return ({1:'每账号限购一次',2:'每 7 天限购一次',3:'每月限购一次',4:'每 24 小时限购一次'} as Record<number,string>)[Number(product?.perUserLimitType)] ||
    (product?.perUserLimitEnabled===1&&product.perUserLimitCount?'每账号限购 '+product.perUserLimitCount+' 单':(product?.perUserLimitType!=null||product?.perUserLimitEnabled!=null?'不限购':''))
})
const flash=useProductFlashSale(()=>id.value,()=>session.tokens.user,()=>route.query.flash)
const checkoutQuery=computed(()=>{
  const activityId=flash.active.value ? flash.data.value?.id : undefined
  return activityId != null ? {flash:String(activityId)} : {
    ...(player.value?{player:player.value}:{}),
    ...(chosenSku.value?{sku:chosenSku.value}:{}),
    ...(quantity.value!==1?{qty:String(quantity.value)}:{}),
    ...(chosenAddons.value.length?{addons:chosenAddons.value.join(',')}:{}),
  }
})
const liveTotal=computed(()=>{
  const unitRaw=sku.data.value?.required?(selectedSku.value?unitSkuPrice(selectedSku.value):undefined):(item.value?.currentPrice ?? item.value?.price)
  const unit=Number(unitRaw)
  if(!Number.isFinite(unit)||unit<=0)return undefined
  return (unit*quantity.value+addonSum.value).toFixed(2)
})
const checkoutTarget=computed(()=>({name:'checkout',params:{id:id.value},query:checkoutQuery.value}))
const notice=computed(()=>purchaseNotice(item.value))
const noticeOpen=ref(false), noticeRequested=ref(false)
const noticeScope=computed(()=>item.value?router.resolve(checkoutTarget.value).fullPath:'')
watch([noticeScope,()=>session.tokens.user,notice],()=>{noticeOpen.value=false},{flush:'sync'})
function askNotice(event:MouseEvent) {
  if (event.button!==0 || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return
  event.preventDefault(); noticeRequested.value=true;noticeOpen.value=true
}
async function continuePurchase() {
  if (!noticeOpen.value || !notice.value?.revision) return
  const destination=checkoutTarget.value, clear=stageNotice(noticeScope.value,session.tokens.user,notice.value)
  noticeOpen.value=false
  try { if (await router.push(destination)) clear() } catch (error) { clear(); throw error }
}
const galleryItems=computed(()=>productGallery(item.value?.images))
// Detail fields always win. A clicked card may only fill the editorial shell while the real GET is pending.
const teaser=computed(()=>!item.value && pending.value ? productTeaser(id.value) : undefined)
const heading=computed(()=>item.value ?? teaser.value)
const hero=computed(()=>safeImage(heading.value?.coverImage)||galleryItems.value[0]||'')
// The detail GET carries the live default; the shared site response can fill the pending shell.
const detailMedia=computed(()=>detailMediaPresentation(item.value?.detailMedia,
  data.value?.detailMediaDefault ?? policy.data.value?.product_detail_media))
const photoIndex=ref(0)
function syncSlide(event:Event){
  const rail=event.currentTarget as HTMLElement,slide=rail.firstElementChild
  if(slide){const step=slide.getBoundingClientRect().width+(parseFloat(getComputedStyle(rail).columnGap)||0)
    if(step>0)photoIndex.value=Math.min(Math.max(0,photos.value.length-1),Math.round(Math.abs(rail.scrollLeft)/step))}
}
watch(id,()=>{photoIndex.value=0})
const thumbnails=computed(()=>galleryItems.value.filter(url=>safeImage(url)!==hero.value))
const reviewSection=ref<HTMLElement>(),gallery=ref<InstanceType<typeof GalleryPreview>>()
const photos=computed(()=>hero.value?[hero.value,...thumbnails.value]:[])
const remaining=computed(()=>flash.data.value?.remainingStock)
const shareStatus=ref('')
async function share(){
  const link=location.origin+'/products/'+encodeURIComponent(id.value)
  try{
    if(navigator.share)await navigator.share({title:item.value?.name??'服务详情',url:link})
    else if(navigator.clipboard){await navigator.clipboard.writeText(link);shareStatus.value='已复制链接'}
    else shareStatus.value=link
  }catch(e){if(!(e instanceof DOMException&&e.name==='AbortError'))shareStatus.value=link}
}
</script>
<template>
  <LoadFeedback :error="error" @retry="refresh" />
  <article v-if="item || pending" data-product-presentation class="stack product-detail">
    <Teleport defer v-if="item && route.name==='product'" to="#store-header-actions"><div class="shop-toolbar">
      <button class="header-action" aria-label="分享" @click="share"><UiIcon name="svc-share"/></button>
      <CollectionButton :id="id" collection="favorites" compact/>
    </div></Teleport>
    <section class="card product-showcase" aria-label="商品概览">
      <div class="gallery-window">
        <div class="photo-rail" :data-media-mode="detailMedia.mode" :style="detailMedia.style" aria-label="商品图片" @scroll.passive="syncSlide">
          <component :is="hero?'button':'div'" :disabled="hero && !item ? true : undefined" class="hero-slide" :class="{ 'is-current': photoIndex===0 }" :aria-haspopup="item && hero?'dialog':undefined" :aria-label="item && hero?'预览商品主图':undefined" @click="item && hero && gallery?.open(0,$event.currentTarget)">
            <MediaImage class="product-cover" :alt="item && !hero ? '暂无商品图片' : ''" :src="hero" :eager="true" :data-shared-media="photoIndex===0?'product:'+id:undefined" data-shared-end="hero"/>
          </component>
          <button v-for="(url,i) in thumbnails" :key="url" class="hero-slide" :class="{ 'is-current': photoIndex===i+1 }" aria-haspopup="dialog" :aria-label="'放大图库图片 '+(i+1)" @click="gallery?.open(photos.indexOf(url),$event.currentTarget)"><MediaImage class="product-cover" :src="url" alt="商品图片" :data-shared-media="photoIndex===i+1?'product:'+id:undefined" data-shared-end="hero"/></button>
        </div>
        <span v-if="photos.length>1" class="photo-count" aria-hidden="true">{{ photoIndex+1 }} / {{ photos.length }}</span>
      </div>
      <div class="product-intro">
        <div class="summary-text">
          <h2 v-if="heading?.name" data-product-text="title">{{ heading.name }}</h2>
          <p v-if="heading?.subtitle" class="muted" data-product-text="subtitle">{{ heading.subtitle }}</p>
        </div>
        <div v-if="item" class="product-metrics">
          <p v-if="flash.active.value" class="price">秒杀 ¥{{displayPrice(flash.data.value?.price)||'—'}}<small> · 剩余 {{remaining??'—'}} 份</small></p>
          <p v-else-if="liveTotal && addonSum > 0" class="price"><AnimatedPrice :value="liveTotal" /></p>
          <p v-else-if="sku.data.value?.required && selectedSku" class="price">¥{{displayPrice(unitSkuPrice(selectedSku))||'结算时获取报价'}}</p>
          <p v-else-if="sku.data.value?.required && startingPrice!=null" class="price">¥{{displayPrice(startingPrice)}} 起</p>
          <p v-else-if="sku.data.value && !sku.data.value.required && (item.currentPrice ?? item.price) != null" class="price">¥{{displayPrice(item.currentPrice ?? item.price)||'—'}}</p>
          <button class="review-jump" @click="reviewSection?.scrollIntoView({block:'start'})">
            <span v-if="item.avgRating!=null"><UiIcon name="svc-star" :size="14"/> {{item.avgRating}}</span><span>{{ item.reviewCount==null ? '查看评价' : item.reviewCount ? item.reviewCount+' 条评价' : '暂无评价' }} <UiIcon name="ui-next" :size="16"/></span>
          </button>
        </div>
        <p v-if="pending && !item" class="muted" role="status">正在读取商品详情</p>
        <p v-if="shareStatus" class="share-status" role="status">{{shareStatus}}</p>
      </div>
      <nav v-if="thumbnails.length" class="product-thumbnails" aria-label="更多商品图片">
        <button v-for="(url,i) in thumbnails" :key="url" class="thumb" aria-haspopup="dialog" :aria-label="'预览商品图片 '+(i+1)" @click="gallery?.open(photos.indexOf(url),$event.currentTarget)"><MediaImage class="thumb-image" :src="url" alt="商品图片"/></button>
      </nav>
    </section>
    <GalleryPreview ref="gallery" class="product-lightbox" :urls="photos" label="商品图片"/>
    <template v-if="item">
      <section v-if="sku.pending.value || sku.error.value" aria-label="读取商品规格">
        <LoadFeedback :pending="sku.pending.value" :error="sku.error.value" @retry="sku.reload" />
      </section>
      <section v-if="sku.data.value?.required" class="card stack" aria-label="商品规格">
        <h2>商品规格</h2>
        <p v-if="!availableSkus.length" class="muted">当前没有可售规格</p>
        <div v-if="sku.data.value.items.length" class="sku-tier-grid" role="group" aria-label="快速选择商品档位">
          <button
            v-for="row in sku.data.value.items"
            :key="'pill-' + row.id"
            type="button"
            class="sku-tier-card"
            :class="{ active: chosenSku === String(row.id) }"
            :disabled="Number(row.stock) < bounds.min"
            :aria-pressed="chosenSku === String(row.id)"
            @click="chosenSku = String(row.id)"
          >
            <strong>{{ row.name }}</strong>
            <span>¥{{ displayPrice(unitSkuPrice(row)) || '以报价为准' }}</span>
            <small>{{ Number(row.stock) > 0 ? '余 ' + row.stock : '售罄' }}</small>
          </button>
        </div>
        <label v-if="sku.data.value.items.length" class="control sku-select-row">选择规格
          <select v-choice v-model="chosenSku"><option value="">请选择</option>
            <option v-for="row in sku.data.value.items" :key="row.id" :value="String(row.id)" :disabled="Number(row.stock)<bounds.min">
              {{ row.name }} · ¥{{displayPrice(unitSkuPrice(row))||'以报价为准'}} · {{ Number(row.stock)>0?'剩余 '+row.stock:'售罄' }}
            </option>
          </select>
        </label>
      </section>
      <section v-if="!flash.active.value && availableAddons.length && policy.data.value?.order_purchase_enabled==='true'" class="card stack" aria-label="附加服务">
        <h2>可选附加服务</h2>
        <div class="addon-grid" role="group" aria-label="选择附加服务">
          <button
            v-for="addon in availableAddons"
            :key="addon.id"
            type="button"
            class="addon-chip"
            :class="{ active: chosenAddons.includes(String(addon.id)) }"
            :aria-pressed="chosenAddons.includes(String(addon.id))"
            @click="toggleAddon(addon.id)"
          >
            <span class="sel-check" aria-hidden="true"><svg viewBox="0 0 16 16" width="12" height="12"><path d="M3.5 8.5l3 3 6-6.5" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" /></svg></span>
            <div class="addon-chip-head">
              <strong>{{ addon.name }}</strong>
              <span>+¥{{ displayPrice(addon.price) }}</span>
            </div>
            <small v-if="addon.description">{{ addon.description }}</small>
          </button>
        </div>
      </section>
      <section v-if="!flash.active.value && skuReady && policy.data.value?.order_purchase_enabled==='true'" class="card">
        <OrderQuantity v-model="quantity" :bounds="bounds" />
      </section>
      <section v-if="item.serviceContent || item.serviceDuration || item.serviceMethod || item.serviceNotice || categoryName || sold!==undefined || limitLabel" class="card stack" aria-label="服务信息">
        <h2>服务信息</h2>
        <dl v-if="item.serviceContent || item.serviceDuration || item.serviceMethod || item.serviceNotice">
          <div v-if="item.serviceContent"><dt><UiIcon name="svc-gamepad" :size="17"/><h3>服务内容</h3></dt><dd>{{ item.serviceContent }}</dd></div>
          <div v-if="item.serviceDuration"><dt><UiIcon name="order-pending" :size="17"/>预计时长</dt><dd>{{item.serviceDuration}}</dd></div>
          <div v-if="item.serviceMethod"><dt><UiIcon name="svc-player" :size="17"/>服务方式</dt><dd>{{item.serviceMethod}}</dd></div>
          <div v-if="item.serviceNotice"><dt><UiIcon name="svc-info" :size="17"/>注意事项</dt><dd>{{item.serviceNotice}}</dd></div>

        </dl>
        <div v-if="categoryName || sold!==undefined || limitLabel" class="product-facts"><span v-if="categoryName">服务分类 · <b>{{categoryName}}</b></span><span v-if="sold!==undefined">已售 <b>{{sold}} 单</b></span><span v-if="limitLabel">限购规则 · <b>{{limitLabel}}</b></span></div>
      </section>
      <section v-if="details || (source && !sanitize)" class="card stack"><h2>详情与须知</h2>
        <div v-if="details" class="rich-text" v-local-tables v-html="details"></div>
        <LoadFeedback v-else :pending="!richFailed" :error="richFailed ? '商品详情文字未加载' : undefined" @retry="loadRich" />
      </section>
      <div ref="reviewSection"><PublicReviews :id="id" subject="product" :count="item.reviewCount"/></div>
      <footer class="purchase-bar" role="region" aria-label="购买操作">
        <div class="purchase-tools">
          <template v-if="policy.data.value?.order_purchase_enabled==='true'||policy.data.value?.order_contact_purchase_enabled!=='true'">
            <a v-if="external" class="button" :href="external" rel="noreferrer"><UiIcon name="header-headset"/>客服</a>
            <CustomerServiceButton v-else :product-id="id" label="客服" with-icon/>
          </template>
          <ProductCart :line="{product:id,sku:chosenSku,player:flash.active.value?'':player,title:item.name||'服务',spec:selectedSku?.name||'',qty:quantity,cover:hero||'',addons:chosenAddons,addonNames:selectedAddonItems.map(a=>a.name)}"
            :checkout-enabled="policy.data.value?.order_purchase_enabled==='true'"
            :addable="(!player||!!session.tokens.user) && policy.data.value?.order_purchase_enabled==='true' && skuReady && !flash.active.value && !flash.blocked.value"/>
        </div>
        <div class="purchase-main">
      <p v-if="policy.data.value?.order_purchase_enabled==='true' && flash.active.value && (remaining===0 || flash.data.value?.claimed===true)" class="muted">{{ flash.data.value?.claimed?'本账号已参加本场秒杀':'本场秒杀已售罄' }}</p>
      <button v-else-if="policy.data.value?.order_purchase_enabled==='true' && flash.error.value" type="button" class="button" @click="flash.reload">重试确认购买状态</button>
      <p v-else-if="policy.data.value?.order_purchase_enabled==='true' && flash.blocked.value" class="muted">
        {{ !flash.data.value?'正在确认购买状态':flash.data.value.state==='UPCOMING'?'秒杀尚未开始':'当前不是该秒杀活动的购买时段' }}
      </p>
      <button v-else-if="policy.data.value?.order_purchase_enabled==='true' && flash.active.value && bounds.min>1" type="button" disabled class="button">当前购买数量规则不支持秒杀</button>
      <RouterLink v-else-if="policy.data.value?.order_purchase_enabled==='true' && skuReady && (flash.active.value || inQuantityRange(quantity,bounds))" class="button primary"
        :to="checkoutTarget" :aria-haspopup="notice?'dialog':undefined" @click.capture="notice && askNotice($event)">{{ flash.active.value?'立即抢购':player?'指定打手购买':'立即购买' }}</RouterLink>
      <button v-else-if="policy.data.value?.order_purchase_enabled==='true'" disabled class="button">{{ skuReady?'暂不可购买':sku.data.value?.required?(availableSkus.length?'请选择可售规格':'暂无可售规格'):'正在确认规格' }}</button>
      <template v-else-if="policy.data.value?.order_contact_purchase_enabled === 'true'">
        <a v-if="external" class="button primary" :href="external" rel="noreferrer">联系客服购买</a>
        <CustomerServiceButton v-else :product-id="id" label="联系客服购买" />
      </template>
      <button v-else-if="policy.data.value" disabled class="button">购买已暂停</button>
      <button v-else-if="policy.error.value" type="button" class="button" @click="policy.refresh">重试购买配置</button>
        </div>
      </footer>
      <OrderNotice v-if="noticeRequested && notice" :open="noticeOpen" :html="notice.html" :blocked="!notice.revision" @confirm="continuePurchase" @dismiss="noticeOpen=false" />
    </template>
  </article>
</template>

<style scoped>
.product-detail { min-width:0; display: flex; flex-direction: column; gap: var(--ui-space-3); min-block-size: calc(100dvh - var(--ui-topbar-height) - env(safe-area-inset-top) - var(--ui-space-2)); }
.product-detail > * { flex: none; }
.product-showcase { min-width:0; overflow:hidden; padding:0; }
.gallery-window { position: relative; min-inline-size: 0; }
.photo-count { position:absolute; inset:auto var(--ui-space-2) var(--ui-space-2) auto; color:white; background:rgb(0 0 0 / .65); border-radius:var(--ui-radius-pill); padding:2px var(--ui-space-2); font-size:.75rem; pointer-events:none; }
.photo-rail { aspect-ratio: var(--detail-media-ratio, var(--ui-product-cover-ratio)); block-size: var(--detail-media-height, auto); max-block-size: var(--detail-media-max-height, none); scrollbar-width: none; display: flex; gap: var(--ui-space-2); overflow: auto hidden; scroll-snap-type: x mandatory; }
.hero-slide { position:relative; touch-action:pan-x pan-y pinch-zoom; flex: 0 0 100%; min-width: 0; display: block; scroll-snap-align: center; border: 0; padding: 0; background: transparent; }
.product-thumbnails { display:flex; gap:var(--ui-space-2); min-width:0; overflow-x:auto; scrollbar-width:none; margin-inline:var(--ui-space-4); padding-block:var(--ui-space-2) var(--ui-space-3); }
.thumb { flex: 0 0 64px; background: none; padding: 0; border: 0; border-radius: var(--ui-radius-sm); }
.thumb-image { width: 100%; aspect-ratio: 1; }
.hero-slide:focus-visible { outline-offset: -3px; }
.product-cover { width:100%; height:100%; aspect-ratio:auto; border-radius:var(--detail-media-radius, var(--ui-radius-lg) var(--ui-radius-lg) 0 0); }
.product-cover :deep(img) { object-fit: var(--detail-media-fit, cover); object-position: var(--detail-media-align, center); }
/* Original is the only mode allowed to grow on decode; the visible slide sets the height. */
.photo-rail[data-media-mode="original"] { aspect-ratio:auto; }
.photo-rail[data-media-mode="original"] .product-cover { height:auto; }
.photo-rail[data-media-mode="original"] .product-cover:not([data-media-state="ready"]) { aspect-ratio:var(--ui-product-cover-ratio); }
.photo-rail[data-media-mode="original"] .is-current .product-cover[data-media-state="ready"] :deep(img) { height:auto; }
.photo-rail[data-media-mode="original"] .hero-slide:not(.is-current) .product-cover { position:absolute; inset:0; height:100%; }
.product-intro { padding:var(--ui-space-4); display:grid; gap: var(--ui-space-2) var(--ui-space-3); }
.summary-text { flex: 1 1 10rem; min-width: 0; overflow-wrap: anywhere; }
.product-intro h2 { font-size: 1.125rem; font-weight: 700; }
.summary-text > p { margin-block-start: var(--ui-space-1); font-size: .875rem; }
.product-metrics { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:var(--ui-space-2); }
.product-metrics .price { font-size: 1.25rem; line-height: 1.3; }
.price small { display: block; font-size: .8125rem; }
.share-status { flex-basis: 100%; }
.review-jump { display: flex; flex-wrap: wrap; align-items: center; gap: var(--ui-space-2); min-height: var(--ui-touch); border: 0; padding: 0; color: var(--text); background: none; font-size: .8125rem; }
.review-jump span + span { padding-inline-start: var(--ui-space-2); color: var(--muted); }
.product-detail section > h2 { font-size: var(--ui-font-section); }
.sku-tier-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(120px, 1fr)); gap: 8px; }
.sku-tier-card {
  display: grid; gap: 2px; padding: 10px 12px; border-radius: 13px;
  border: 1px solid color-mix(in srgb, var(--line) 78%, transparent);
  background: var(--surface); color: var(--text); text-align: start; cursor: pointer;
  transition: transform 120ms ease, border-color 180ms ease, background-color 180ms ease, box-shadow 180ms ease;
}
.sku-tier-card:active:not(:disabled) { transform: scale(.97); }
.sku-tier-card strong { font-size: .85rem; font-weight: 650; line-height: 1.3; overflow-wrap: anywhere; }
.sku-tier-card span { font-size: .875rem; font-weight: 750; color: var(--accent); font-variant-numeric: tabular-nums; }
.sku-tier-card small { font-size: .72rem; color: var(--muted); }
.sku-tier-card.active {
  background: color-mix(in srgb, var(--accent) 8%, var(--surface));
  border-color: var(--accent);
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--accent) 35%, transparent);
}
.sku-tier-card:disabled { opacity: .48; cursor: not-allowed; }
.sku-select-row { font-size: .8125rem; color: var(--muted); }
.addon-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(145px, 1fr)); gap: 8px; }
.addon-chip {
  position: relative;
  display: grid; gap: 3px; padding: 11px 12px; border-radius: 13px;
  border: 1px solid color-mix(in srgb, var(--line) 78%, transparent);
  background: var(--surface); color: var(--text); text-align: start; cursor: pointer;
  transition: transform 120ms ease, border-color 180ms ease, background-color 180ms ease, box-shadow 180ms ease;
}
.addon-chip:active { transform: scale(.97); }
.sel-check {
  position: absolute; top: 7px; right: 7px; width: 16px; height: 16px; border-radius: 50%;
  display: grid; place-items: center; background: var(--accent); color: var(--on-accent, #fff);
  opacity: 0; transform: scale(0); pointer-events: none;
  transition: transform 260ms cubic-bezier(.34, 1.56, .64, 1), opacity 180ms ease;
}
.addon-chip.active .sel-check { opacity: 1; transform: scale(1); }
.addon-chip-head { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; padding-inline-end: 18px; }
.addon-chip strong { font-size: .85rem; font-weight: 650; }
.addon-chip-head span { font-size: .82rem; font-weight: 750; color: var(--accent); font-variant-numeric: tabular-nums; white-space: nowrap; }
.addon-chip small { font-size: .74rem; color: var(--muted); line-height: 1.35; }
.addon-chip.active {
  background: color-mix(in srgb, var(--accent) 8%, var(--surface));
  border-color: var(--accent);
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--accent) 35%, transparent);
}
@media (prefers-reduced-motion: reduce) {
  .sku-tier-card, .addon-chip, .sel-check { transition: none; }
  .sku-tier-card:active, .addon-chip:active { transform: none; }
}
dl, dd { margin: 0; }
dl { display: grid; gap: var(--ui-space-1); }
dl div { display: grid; grid-template-columns: minmax(5.75rem,auto) minmax(0,1fr); align-items: baseline; gap: var(--ui-space-2); padding-block: var(--ui-space-2); font-size: .875rem; }
dt { display: flex; align-items: center; gap: var(--ui-space-2); color: var(--muted); }
dt :deep(.ui-icon) { color: var(--text); }
dt h3 { font: inherit; }
dd { overflow-wrap: anywhere; }
.product-facts { display: flex; flex-wrap: wrap; gap: var(--ui-space-1) var(--ui-space-3); padding-block-start: var(--ui-space-1); font-size: .8125rem; color: var(--muted); }
.product-facts b { font-weight: 600; color: var(--text); }
.purchase-bar {
  margin-block-start: auto; position: sticky; bottom: 0; z-index: 1; display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: var(--ui-space-2);
  margin-inline: calc(-1 * var(--ui-gutter)); padding: var(--ui-space-2) var(--ui-gutter) calc(var(--ui-space-2) + env(safe-area-inset-bottom));
  background: color-mix(in srgb, var(--surface) 94%, transparent); backdrop-filter: blur(16px); -webkit-backdrop-filter: blur(16px);
}
.purchase-tools { display: flex; align-items: center; gap: var(--ui-space-2); }
.purchase-tools > :deep(.button) { flex-direction: column; gap: 0; min-width: var(--ui-touch); border: 0; padding-inline: var(--ui-space-1); background: none; font-size: .75rem; }
.purchase-main { flex: 1 1 7.5rem; min-width: 0; }
.purchase-main :deep(.button) { width: 100%; border-radius: var(--ui-radius-pill); font-weight: 650; }
.purchase-main .muted { font-size: .875rem; }
</style>
