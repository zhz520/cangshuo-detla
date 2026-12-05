<script setup lang="ts">
import GridListToggle from '../../../../contracts/GridListToggle.vue'
import { useLayoutView } from '../../shared/useLayoutView'
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import UiIcon from '../../shared/UiIcon.vue'
import { nextTick,onScopeDispose,ref,shallowRef,watch } from 'vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import ProductCards from './ProductCards.vue'
import {useStorefrontSite} from '../../app/site'
const site=useStorefrontSite()
import type { PublicPlayerVO } from './api-types'
import { onBeforeRouteLeave,useRouter } from 'vue-router'
import { getProducts,records,type CatalogItem } from './api'
import LoadFeedback from '../../shared/LoadFeedback.vue'
const props=defineProps<{id:string;player:PublicPlayerVO}>()
const router=useRouter()
// When the profile opened its own picker, return to that entry. A picker opened
// directly from the roster instead becomes the profile; neither path loops on Back.
function returnToProfile(event:MouseEvent){
  if(event.defaultPrevented || event.button!==0 || event.metaKey || event.ctrlKey || event.altKey || event.shiftKey)return
  const back=router.options.history.state.back
  if(typeof back!=='string')return
  const previous=router.resolve(back)
  if(previous.name==='player' && String(previous.params.id)===props.id && previous.query.book!=='1'){
    event.preventDefault();router.back()
  }
}
const {container:list,mode,select}=useLayoutView(()=>'booking-services',()=>'list')
let selected='',byKey=false,epoch=0
function remember(event:MouseEvent){
  const a=event.target instanceof Element?event.target.closest<HTMLAnchorElement>('a'):null
  if(a && !event.metaKey && !event.ctrlKey && !event.shiftKey && !event.altKey){selected=a.pathname;byKey=event.detail===0}
}
onBeforeRouteLeave(to=>{
  if(to.name==='checkout' && String(to.query.player)===props.id && selected===to.path){
    history.replaceState({...history.state,bookingAnchor:{owner:props.id,path:selected,pages:page.value,keyboard:byKey}},'')
  }
})
const items=shallowRef<CatalogItem[]>([]),page=ref(0),more=ref(true),busy=ref(false),issue=ref('')
let job:AbortController|undefined
async function load(){
  if(busy.value||!more.value)return
  const {signal}=job=new AbortController(),next=page.value+1
  busy.value=true;issue.value=''
  try{
    // Public directory, not a per-player eligibility list. The designated quote verifies the combination.
    const result=await getProducts({},next,signal)
    if(signal.aborted)return
    const additions=records(result)
    const seen=new Set(items.value.map(p=>String(p.id)))
    items.value=[...items.value,...additions.filter(p=>p.id && !seen.has(String(p.id)) && seen.add(String(p.id)))]
    page.value=next;more.value=!Array.isArray(result)&&next<Number(result.pages)&&additions.length>0
  }catch(e){if(!signal.aborted)issue.value=e instanceof Error?e.message:'服务读取失败'}
  finally{if(!signal.aborted)busy.value=false}
}
watch(()=>props.id,async id=>{
  const run=++epoch
  job?.abort();items.value=[];page.value=0;busy.value=false;more.value=true;selected=''
  const a=history.state?.bookingAnchor
  if(a){const state={...history.state};delete state.bookingAnchor;history.replaceState(state,'')}
  await load()
  if(run!==epoch || a?.owner!==id || !Number.isSafeInteger(a.pages) || !/^\/checkout\/\d+$/.test(a.path))return
  // Stop at the actual catalog end, an error, or disposal. Never replay a checkout action.
  while(run===epoch && !issue.value && more.value && !busy.value && page.value<a.pages)await load()
  if(run===epoch && !issue.value){
    await nextTick()
    const row=Array.from(list.value?.querySelectorAll('a')??[]).find(el=>el.pathname===a.path)
    if(row){row.scrollIntoView({block:'nearest',behavior:'instant'});if(a.keyboard===true)row.focus({preventScroll:true})}
  }
},{immediate:true})
onScopeDispose(()=>{++epoch;job?.abort()})
</script>
<template>
  <section class="booking" aria-label="选择预约服务">
    <header class="profile-summary">
      <AvatarImage class="avatar" :src="player.avatar" eager/>
      <div><small>指定打手</small><h2>{{player.nickname || ('打手 '+id)}}<VerifiedPlayerBadge/></h2>
        <p>{{[player.levelName,'可预约'].filter(Boolean).join(' · ')}}</p></div>
      <RouterLink replace @click.capture="returnToProfile" :to="{name:'player',params:{id}}" aria-label="查看打手主页">主页<UiIcon name="ui-next" :size="14"/></RouterLink>
    </header>
    <div class="service-heading"><div class="heading"><h2>选择服务</h2><GridListToggle v-if="items.length" :model-value="mode" @update:model-value="select" /></div><p>指定打手价格以确认订单页的报价为准。</p></div>
    <div v-if="items.length" ref="list" @click.capture="remember"><ProductCards :items="items" :card-media-default="site.data.value?.product_card_media" :layout="mode" :booking-player="id"/></div>
    <LoadFeedback :pending="busy&&!items.length" :error="issue" :empty="!busy&&!issue&&!items.length" @retry="load"/>
    <button v-if="more&&items.length&&!issue" class="button" :disabled="busy" @click="load">加载更多服务</button>
  </section>
</template>
<style scoped>
.booking{display:grid;gap:var(--ui-space-3);min-width:0}
.profile-summary{display:flex;align-items:center;gap:var(--ui-space-3);background:var(--surface);border-radius:var(--ui-radius-lg);padding:var(--ui-space-4)}
.profile-summary .avatar{flex:none;width:52px;aspect-ratio:1;border-radius:50%;overflow:hidden}
.profile-summary>div{min-width:0;overflow-wrap:anywhere}
.profile-summary h2,.service-heading h2{font-size:var(--ui-font-section)}
.profile-summary small,.profile-summary p,.service-heading p{font-size:var(--ui-font-caption);color:var(--muted)}
.profile-summary a{display:inline-flex;align-items:center;flex:none;margin-inline-start:auto;min-height:var(--ui-touch)}
.service-heading{margin-block-start:var(--ui-space-2)}
</style>
