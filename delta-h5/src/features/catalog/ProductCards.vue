<script setup lang="ts">
import { computed,defineAsyncComponent,onScopeDispose,ref,shallowRef,watch } from 'vue'
import { useRouter } from 'vue-router'
import { useSession } from '../../integrations/session'
import { getCheckoutProduct } from '../order/checkout'
import { cardMediaPresentation } from './cardMedia'
import UiIcon from '../../shared/UiIcon.vue'
import { displayPrice } from '../../shared/displayPrice'
import type { CatalogItem } from './api'
import { purchaseNotice,salesToShow,stageNotice } from './purchaseRules'
import { rememberSharedMedia } from '../../shared/sharedMedia'
import MediaImage from '../../shared/MediaImage.vue'
const props=defineProps<{ items: CatalogItem[];cardMediaDefault?:string;player?:string;bookingPlayer?:string;layout?:'grid'|'list' }>()
const OrderNotice=defineAsyncComponent(()=>import('./OrderNotice.vue'))
const router=useRouter(),session=useSession()
const pending=ref(false),noticeOpen=ref(false),bookingIssue=ref('')
const intent=shallowRef<{id:string;player:string;actor:string;notice:NonNullable<ReturnType<typeof purchaseNotice>>}>()
let loadJob:AbortController|undefined
function resetBooking() {
  loadJob?.abort();pending.value=false;intent.value=undefined
  noticeOpen.value=false;bookingIssue.value=''
}
watch([()=>props.bookingPlayer,()=>session.tokens.user],resetBooking,{flush:'sync'})
onScopeDispose(resetBooking)
const bookingTarget=(id:string,player:string)=>({name:'checkout',params:{id},query:{player}})
async function beforeBooking(event:MouseEvent,id:string) {
  const player=props.bookingPlayer,actor=session.tokens.user
  if (!player || event.button!==0 || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return
  event.preventDefault()
  if(pending.value || noticeOpen.value)return
  const {signal}=loadJob=new AbortController()
  bookingIssue.value='';pending.value=true
  try {
    const notice=purchaseNotice(await getCheckoutProduct(id,signal))
    if(signal.aborted)return
    if(notice){intent.value={id,player,actor,notice};noticeOpen.value=true}
    else await router.push(bookingTarget(id,player))
  } catch (e) { if(!signal.aborted)bookingIssue.value=e instanceof Error?e.message:'无法读取下单提示，请重试' }
  finally { if(!signal.aborted)pending.value=false }
}
// 将已确认的须知绑定到当前身份和指定打手的结算地址，跳转未完成时撤销暂存。
async function continueBooking() {
  const current=intent.value
  if(!current?.notice.revision || !noticeOpen.value)return
  const destination=bookingTarget(current.id,current.player)
  const clear=stageNotice(router.resolve(destination).fullPath,current.actor,current.notice)
  noticeOpen.value=false
  try { if(await router.push(destination))clear() }
  catch { clear();bookingIssue.value='未能打开结算，请重试' }
}
const cards=computed(()=>props.items.map(item=>({
  item, sales:salesToShow(item), media:cardMediaPresentation(item.cardMedia,props.cardMediaDefault)
})))
function amount(value?: number | string) {
  const display=displayPrice(value)
  return display?'¥'+display:'查看价格'
}
</script>
<template>
  <div :class="layout==='list'?'result-list':'cards'">
    <template v-for="{item,media,sales} in cards" :key="item.id">
      <RouterLink v-if="item.id" :to="bookingPlayer ? {name:'checkout',params:{id:item.id},query:{player:bookingPlayer}} : { name: 'product', params: { id: item.id },query:player?{player}:{} }" :class="layout==='list'?'result-row':'card'" :data-morph-key="'product:'+item.id" data-product-presentation @click.capture="bookingPlayer ? beforeBooking($event,String(item.id)) : rememberSharedMedia($event,item)">
        <MediaImage data-morph-cover class="card-media" :src="item.coverImage" :style="media.style" :data-card-media-mode="media.mode" :data-shared-media="'product:'+item.id" data-shared-end="card" />
        <div class="product-copy">
          <p data-product-text="title" class="title card-title">{{ item.name }}</p>
          <p v-if="item.subtitle" data-product-text="subtitle" class="muted">{{ item.subtitle }}</p>
          <p class="price"><template v-if="bookingPlayer">确认页查看指定报价</template><template v-else>{{ item.skuRequired ? (item.skuStartingPrice == null ? '暂无可售规格' : amount(item.skuStartingPrice) + ' 起') : amount(item.currentPrice ?? item.minPrice ?? item.price) }}</template></p>
          <p v-if="sales !== undefined" class="sales">已售 {{ sales }} 单</p>
          <span class="card-arrow" aria-hidden="true"><UiIcon name="ui-arrow" :size="16"/></span>
        </div>
      </RouterLink>
    </template>
    <p v-if="pending" role="status">正在读取下单提示…</p>
    <p v-if="bookingIssue" role="alert">{{ bookingIssue }}</p>
    <OrderNotice v-if="intent" :open="noticeOpen" :html="intent.notice.html" :blocked="!intent.notice.revision" @confirm="continueBooking" @dismiss="noticeOpen=false" />
  </div>
</template>

<style scoped>
.cards, .result-list { display: grid; gap: var(--ui-space-2); min-width: 0; }
.cards .card { display: grid; grid-template-rows: auto 1fr; padding: 0; overflow: hidden; }
.cards .product-copy { display: flex; flex-direction: column; align-items: stretch; }
.cards .price { margin-block-start: auto; padding-block-start: var(--ui-space-2); }
/* The image is out of flow: SSR, hydration and a decoded or failed load use the same frame. */
.card-media {
  aspect-ratio: var(--card-media-ratio, var(--card-frame-ratio));
  block-size: var(--card-media-height, auto);
  max-block-size: var(--card-media-max-height, none);
  border-radius: var(--card-media-radius, var(--card-frame-radius));
  align-self: start;
  min-width: 0;
}
.card-media :deep(img) {
  position: absolute; inset: 0;
  object-fit: var(--card-media-fit, cover);
  object-position: var(--card-media-position, center);
}
.cards .card-media { --card-frame-ratio: 16 / 9; --card-frame-radius: 0; }
@supports (grid-template-rows: subgrid) {
  .cards .card { grid-row: span 2; grid-template-rows: subgrid; row-gap: 0; }
}
.cards .product-copy { padding: var(--ui-space-3); }
.product-copy { position: relative; min-width: 0; overflow-wrap: anywhere; }
.card-title { margin: 0; font-size: .9375rem; font-weight: 650; line-height: 1.4; }
.product-copy .muted { margin-block-start: var(--ui-space-1); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: .8125rem; line-height: 1.4; }
.price { margin-block-start: var(--ui-space-2); padding-inline-end: var(--ui-space-6); line-height: 1.4; font-size: .9375rem; }
.sales { color:var(--muted);font-size:var(--ui-font-caption);padding-inline-end:var(--ui-space-6); }
.card-arrow { position: absolute; inset: auto var(--ui-space-3) var(--ui-space-3) auto; display: grid; place-items: center; width: 22px; height: 22px; color: var(--text); }


.result-row {
  display: grid; grid-template-columns: clamp(64px,21vw,100px) minmax(0,1fr); gap: var(--ui-space-3);
  align-items: center; padding: var(--ui-space-2); border-radius: var(--ui-radius-md);
  background: var(--surface); box-shadow: var(--theme-elevation,var(--ui-shadow));
}
.result-row .product-copy { min-height: 100%; display: flex; flex-direction: column; justify-content: center; }
.result-row .price { margin-block-start: auto; padding-block-start: var(--ui-space-1); }
.result-list .card-media { --card-frame-ratio: 1; --card-frame-radius: var(--ui-radius-sm); align-self: center; }
.result-list .card-arrow { inset: auto 0 0 auto; }
@media (prefers-reduced-motion: no-preference) {
  a:active .card-arrow { transform: translateX(2px); }
  .card-arrow { transition: transform var(--ui-motion-fast) ease; }
}
</style>
