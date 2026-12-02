<script setup lang="ts">
import { computed, nextTick, onMounted, onScopeDispose, ref, watch } from 'vue'
import type { BannerCard } from '../../../../contracts/api-types'
import { legacyDestination, safeReturn } from '../../app/legacy'
import UiIcon from '../../shared/UiIcon.vue'
import HomeBannerContent from './HomeBannerContent.vue'
import type { BannerSettings } from './bannerSettings'

const props=defineProps<{items:BannerCard[];settings:BannerSettings;pending:boolean}>()
const emit=defineEmits<{preview:[item:BannerCard,event:MouseEvent]}>()
function link(item:BannerCard){
  const value=(item.linkValue??'').trim()
  if(!value || item.linkType==='none')return ''
  if(item.linkType==='product' && /^[1-9]\d{0,18}$/.test(value))return '/products/'+value
  if(value.startsWith('/pages')){
    const path=legacyDestination('/','','#'+value)
    return path && path!=='/unavailable'?safeReturn(path):''
  }
  if(/^https?:\/\/[^\s\\]+$/i.test(value)){
    try{const url=new URL(value);if(url.hostname&&!url.username&&!url.password)return url.href}catch{ /* unavailable destination */ }
  }
  return ''
}
const slides=computed(()=>props.items.map(item=>{
  const url=link(item),zoom=!url && (item.linkType==='none'||!(item.linkValue??'').trim())
  return {item,url,zoom,external:/^https?:\/\//i.test(url),label:zoom?'放大'+(item.title||'活动图片'):item.title||item.buttonText||'活动详情'}
}))
const rail=ref<HTMLElement>(),active=ref(0),paused=ref(false),visible=ref(false),reduced=ref(false),hover=ref(false),inside=ref(false)
const count=computed(()=>slides.value.length), native=computed(()=>props.settings.banner_transition==='slide')
const loop=computed(()=>props.settings.banner_loop==='true'), autoplay=computed(()=>props.settings.banner_autoplay==='true')
const dots=computed(()=>{
  if(props.settings.banner_indicators_visible==='false')return []
  const start=Math.max(0,Math.min(active.value-2,count.value-5))
  return Array.from({length:Math.min(5,count.value)},(_,i)=>start+i)
})
function target(index:number) {
  return count.value && loop.value?(index+count.value)%count.value:Math.max(0,Math.min(count.value-1,index))
}
function setActive(index:number) {
  if(index===active.value)return
  // Do not leave keyboard focus inside the newly inactive slide.
  const focus=document.activeElement
  if(focus && rail.value?.children[active.value]?.contains(focus))rail.value.focus({preventScroll:true})
  active.value=index
}
function go(index:number,manual=false){
  if(manual)paused.value=true
  const el=rail.value, to=target(index)
  if(!el || to===active.value)return
  if(native.value){
    const first=el.children[0] as HTMLElement, slide=el.children[to] as HTMLElement
    el.scrollTo({left:slide.offsetLeft-first.offsetLeft,behavior:reduced.value?'instant':'smooth'})
  }else setActive(to)
}
function syncScroll(){
  const el=rail.value
  if(!el || !native.value || count.value<2)return
  const step=(el.children[1] as HTMLElement).offsetLeft-(el.children[0] as HTMLElement).offsetLeft
  if(step)setActive(Math.max(0,Math.min(count.value-1,Math.round(el.scrollLeft/step))))
}
// Native slide uses scroll-snap. Stacked modes only claim deliberate horizontal swipes;
// vertical gestures keep scrolling the document and a plain tap follows the real link.
let start:{x:number;y:number;index:number}|undefined, suppressClick=false
function begin(x:number,y:number){start={x,y,index:active.value};suppressClick=false;paused.value=true}
function finish(x:number,y:number){
  const from=start;start=undefined
  if(!from)return
  const dx=x-from.x,dy=y-from.y
  if(Math.abs(dx)<32 || Math.abs(dx)<Math.abs(dy)*1.25)return
  suppressClick=true
  const next=from.index+(dx<0?1:-1)
  if(!native.value || (loop.value && (next<0 || next>=count.value)))go(next,true)
}
function consumeDragClick(event:MouseEvent){
  if(suppressClick && event.detail!==0){event.preventDefault();event.stopPropagation()}
  suppressClick=false
}
function touchStart(event:TouchEvent){const p=event.touches[0];if(p && event.touches.length===1)begin(p.clientX,p.clientY);else start=undefined}
function touchEnd(event:TouchEvent){const p=event.changedTouches[0];if(p)finish(p.clientX,p.clientY)}
function toggle(){
  paused.value=!paused.value
  if(!paused.value){inside.value=false;hover.value=false}
}
function environment(){visible.value=!document.hidden;reduced.value=matchMedia('(prefers-reduced-motion: reduce)').matches}
onMounted(()=>{
  const motion=matchMedia('(prefers-reduced-motion: reduce)')
  environment()
  motion.addEventListener('change',environment)
  document.addEventListener('visibilitychange',environment)
  onScopeDispose(()=>{motion.removeEventListener('change',environment);document.removeEventListener('visibilitychange',environment)})
})
watch([()=>props.items,()=>props.settings.banner_transition],async()=>{
  active.value=0
  await nextTick()
  rail.value?.scrollTo({left:0,behavior:'instant'})
})
const canRotate=computed(()=>visible.value&&!reduced.value&&autoplay.value&&!paused.value&&!hover.value&&!inside.value&&
  count.value>1&&(loop.value || active.value<count.value-1))
watch([canRotate,()=>props.settings.banner_interval_ms],([enabled,interval],_,cleanup)=>{
  if(enabled){
    const timer=setInterval(()=>{if(!document.querySelector('dialog[open]'))go(active.value+1)},Number(interval))
    cleanup(()=>clearInterval(timer))
  }
})
</script>

<template>
  <div class="carousel" :data-banner-fit="settings.banner_image_fit" :data-banner-transition="settings.banner_transition"
    :style="{'--store-banner-ratio':settings.banner_aspect_ratio,'--banner-fit':settings.banner_image_fit==='auto'?'contain':settings.banner_image_fit}"
    @pointerenter="hover=$event.pointerType==='mouse'" @pointerleave="hover=false"
    @focusin="inside=true" @focusout="inside=!!$event.relatedTarget && ($event.currentTarget as HTMLElement).contains($event.relatedTarget as Node)">
    <div v-if="count" ref="rail" class="banner-strip" role="region" aria-label="活动" aria-roledescription="轮播" tabindex="0"
      @keydown.left.prevent="go(active-1,true)" @keydown.right.prevent="go(active+1,true)" @keydown.home.prevent="go(0,true)" @keydown.end.prevent="go(count-1,true)"
      @scroll.passive="syncScroll" @touchstart.passive="touchStart" @touchend.passive="touchEnd" @touchcancel.passive="start=undefined"
      @pointerdown="suppressClick=false;paused=true" @click.capture="consumeDragClick">
      <div v-for="({item,url,zoom,external,label},i) in slides" :key="item.id ?? i" class="banner"
        :data-active="i===active" :data-neighbor="i!==active && i===target(active+1)?'next':i!==active && i===target(active-1)?'prev':undefined"
        :inert="i!==active">
        <a v-if="external" class="banner-face" :href="url" rel="noreferrer" :aria-label="label"><HomeBannerContent :item="item" :eager="i===0" :class="{original:settings.banner_image_fit==='auto'}"/></a>
        <RouterLink v-else-if="url" class="banner-face" :to="url" :aria-label="label"><HomeBannerContent :item="item" :eager="i===0" :class="{original:settings.banner_image_fit==='auto'}"/></RouterLink>
        <button v-else-if="zoom" type="button" class="banner-face" :aria-label="label" @click="emit('preview',item,$event)"><HomeBannerContent :item="item" :eager="i===0" :class="{original:settings.banner_image_fit==='auto'}"/></button>
        <div v-else class="banner-face"><HomeBannerContent :item="item" :eager="i===0" :class="{original:settings.banner_image_fit==='auto'}"/></div>
      </div>
    </div>
    <RouterLink v-else class="fallback-banner" :class="{'awaiting-banner':pending}" aria-label="浏览服务分类" to="/catalog"/>
    <slot name="overlay"/>
    <div v-if="count>1 && (dots.length || (autoplay && !reduced))" class="banner-controls" role="group" aria-label="活动轮播控制">
      <button v-for="i in dots" :key="i" type="button" :aria-label="'查看第 '+(i+1)+' 张活动'" :aria-current="i===active?'true':undefined" @click="go(i,true)"><span/></button>
      <button v-if="autoplay && !reduced && (loop || active<count-1)" class="rotation" type="button" :aria-label="paused?'继续轮播':'暂停轮播'" @click="toggle"><UiIcon :name="paused?'ui-play':'ui-pause'" :size="14"/></button>
    </div>
  </div>
</template>
<style scoped>
.carousel{min-width:0;position:relative}
.banner-strip{min-width:0;position:relative;overflow:hidden;border-radius:var(--ui-radius-lg)}
[data-banner-transition="slide"] .banner-strip{display:flex;gap:var(--ui-space-2);align-items:flex-start;overflow-x:auto;scroll-snap-type:x mandatory;overscroll-behavior-x:contain;scrollbar-width:none}
.banner-strip::-webkit-scrollbar{display:none}
.banner,.fallback-banner{width:100%;aspect-ratio:var(--store-banner-ratio);border-radius:var(--ui-radius-lg);background:var(--surface);overflow:hidden}
.banner{flex:0 0 100%;min-width:0;scroll-snap-align:start}
.banner-face{display:block;width:100%;height:100%;padding:0;border:0;background:transparent;color:inherit;text-align:start;font:inherit}
.banner-face:focus-visible,.banner-strip:focus-visible{outline-offset:-3px}
[data-banner-fit="auto"] .banner,[data-banner-fit="auto"] .banner-face{height:auto;aspect-ratio:auto}
[data-banner-fit="auto"][data-banner-transition="slide"] .banner[inert]{height:0}
.fallback-banner{display:block;background:var(--surface) url('/static/images/home-hero-operator.jpg') center 38% / cover no-repeat}
.fallback-banner.awaiting-banner{background-image:none;background-color:var(--ui-subtle)}
.carousel:not([data-banner-transition="slide"]) .banner-strip{touch-action:pan-y pinch-zoom;isolation:isolate}
.carousel:not([data-banner-transition="slide"]) .banner{position:relative;z-index:1}
.carousel:not([data-banner-transition="slide"]) .banner[inert]{position:absolute;inset:0;z-index:0;pointer-events:none;opacity:0}
[data-banner-transition="card"] .banner{transform:scale(.93);transform-origin:center;box-shadow:var(--theme-elevation,var(--store-shadow))}
[data-banner-transition="card"] .banner[inert][data-neighbor]{opacity:.65}
[data-banner-transition="card"] .banner[data-neighbor="prev"]{transform:translateX(-8%) scale(.85)}
[data-banner-transition="card"] .banner[data-neighbor="next"]{transform:translateX(8%) scale(.85)}
@media(prefers-reduced-motion:no-preference){
  [data-banner-transition="fade"] .banner{transition:opacity var(--ui-motion-page) ease}
  [data-banner-transition="card"] .banner{transition:transform var(--ui-motion-page) ease,opacity var(--ui-motion-page) ease}
}
.banner-controls{position:absolute;z-index:2;inset-block-end:0;inset-inline:0;display:flex;justify-content:center;align-items:center;pointer-events:none}
.banner-controls button{pointer-events:auto;display:grid;place-items:center;width:30px;min-height:36px;padding:0;border:0;background:transparent}
.banner-controls button:focus-visible{outline-offset:-3px}
.banner-controls button span,.rotation :deep(svg){border-radius:var(--ui-radius-pill);background:var(--surface);box-shadow:0 0 0 1px rgb(0 0 0 / .35)}
.banner-controls button span{width:6px;height:6px}
.banner-controls [aria-current=true] span{width:16px}
.rotation{color:var(--text)}
.rotation :deep(svg){box-sizing:content-box;padding:3px}
</style>
