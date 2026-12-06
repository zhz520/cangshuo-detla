<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,onScopeDispose,ref,shallowRef,watch } from 'vue'
import { useRoute } from 'vue-router'
import { positiveId,request } from '../../integrations/http'
import PriceBreakdown from './PriceBreakdown.vue'
import PlayerPicker from './PlayerPicker.vue'
import {takeReviewNotice} from './reviewNotice'
import RewardForm from './RewardForm.vue'
import LuckyWheelEntry from './LuckyWheelEntry.vue'
import { canShowWheel } from './luckyWheel'
import type { SelectablePlayer } from './checkout'
import { useOrderActor,useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import { getOrder } from './api'
import { canRepeatOrder,orderStatusLabel } from './order-tabs'
import { displayPrice } from '../../shared/displayPrice'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import OrderAfterSales from './OrderAfterSales.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import { publicUserHome } from '../../shared/publicUser'
import PublicUserLink from '../../shared/PublicUserLink.vue'
const route = useRoute(),{role,token}=useOrderActor(),id=String(route.params.id)
onScopeDispose(useSession().observeAccount('user'))
const reviewed=ref(false)
watch(()=>[route.name,route.params.id,token.value],()=>{
  reviewed.value=route.name==='order'&&String(route.params.id)===id&&role.value==='user'&&takeReviewNotice(id,token.value)
},{immediate:true,flush:'sync'})
const {data:order,pending,error,reload}=useScopedResource(()=>route.name==='order'&&String(route.params.id)===id&&token.value?JSON.stringify([role.value,token.value]):'',
  signal=>getOrder(id,token.value,signal,role.value))
const orderQuantity=computed(()=>Number((order.value as {quantity?:unknown}|undefined)?.quantity)||1)
const orderAddons=computed(()=>{
  try {
    const raw=(order.value as {addonInfo?:string}|undefined)?.addonInfo
    const list=raw?JSON.parse(raw):[]
    return Array.isArray(list)?list.filter((x):x is {name:string;price?:number|string}=>Boolean(x&&typeof x.name==='string')):[]
  } catch {return []}
})
const preferredTime=computed(()=>(order.value as {preferredTime?:string}|undefined)?.preferredTime || '')
const batchNo=computed(()=>(order.value as {batchNo?:string}|undefined)?.batchNo || '')
const details=computed(()=>{
  try {
    const fields=JSON.parse(order.value?.extraFields || '{}')
    return fields && typeof fields==='object' && !Array.isArray(fields)
      ? Object.entries(fields).filter((entry):entry is [string,string]=>typeof entry[1]==='string' && !!entry[1].trim()) : []
  } catch {return []}
})
const picker=ref(false), picked=shallowRef<SelectablePlayer>(),changing=ref(false),issue=ref('')
watch(token,()=>{picker.value=false;picked.value=undefined;issue.value=''},{flush:'sync'})
async function designate(){
  const selected=picked.value,auth=token.value
  if(!selected||!auth||role.value!=='user'||changing.value||order.value?.status!=='PAID'||order.value.playerId)return
  changing.value=true;issue.value=''
  try{
    await request('/order/'+positiveId(id)+'/designate-player',{role:'user',token:auth,method:'POST',body:{playerId:positiveId(selected.id)}})
    if(token.value===auth){picked.value=undefined;picker.value=false;issue.value='已指派打手';void reload()}
  }catch(err){if(token.value===auth){issue.value=err instanceof Error?err.message:'指派未确认，请刷新核对';void reload()}}
  finally{changing.value=false}
}
</script>
<template>
  <AccessEntry v-if="!token" :to="{ name: 'login', query: { redirect: route.path } }">登录查看订单</AccessEntry>
  <RouterLink v-if="!token" class="button" :to="{name:'guest-lookup'}">游客查单</RouterLink>
  <LoadFeedback :pending="pending&&!order" :error="error" @retry="reload" />
  <template v-if="order">
    <p v-if="reviewed" role="status">评价成功，感谢你的反馈。</p>
    <article class="ord-hero" aria-label="订单摘要">
      <p class="ord-hero-line"><span>订单状态：{{ orderStatusLabel(order.status) }}</span></p>
      <h2 class="title">{{ order.productName }}</h2>
      <div v-if="order.amount != null" class="ord-hero-line"><span>订单金额</span><strong class="price">¥{{ displayPrice(order.amount) || order.amount }}</strong></div>
    </article>
    <section class="card stack order-controls" aria-label="订单操作">
      <RouterLink v-if="order.status === 'PENDING_PAYMENT'" class="button primary" :to="{ name: 'order-payment', params: { id } }">去支付</RouterLink>
      <button class="button" :disabled="pending" @click="reload">刷新订单状态</button>
      <RouterLink v-if="role==='user' && canRepeatOrder(order.status)" class="button" :to="{name:'checkout-repeat',params:{id}}">再次下单</RouterLink>
      <button v-if="order.status==='PAID' && !order.playerId && role==='user'" class="button" :aria-expanded="picker" :disabled="changing" @click="picker=!picker">{{ picker ? '收起打手列表' : '指定打手' }}</button>
      <template v-if="picker && order.status==='PAID' && !order.playerId && role==='user'">
        <PlayerPicker :token="token" :disabled="changing" @select="picked=$event" />
        <button v-if="picked" class="button primary" :disabled="changing" @click="designate">确认指派 {{ picked.nickname }}</button>
      </template>
      <p v-if="issue" role="status">{{ issue }}</p>
      <RouterLink v-if="order.playerId && role==='user'" class="button" :to="{name:'conversation-by-order',params:{id}}">联系打手</RouterLink>
      <RouterLink v-if="order.status==='CONFIRMED' && role==='user'" class="button" :to="{name:'review-create',query:{orderId:id}}">评价服务</RouterLink>
    </section>
    <LuckyWheelEntry v-if="role==='user' && canShowWheel(order.status)" :id="id" :token="token" />
    <RewardForm v-if="role==='user' && ['CONFIRMED','REVIEWED','COMPLETED','REFUNDED','ARBITRATED'].includes(order.status??'')" :id="id" :token="token"/>
    <details open class="card ord-sheet order-receipt">
      <summary>订单资料</summary>
      <div class="stack ord-section">
      <p class="muted">订单号：{{ order.orderNo }}</p>
      <p v-if="order.specInfo">规格：{{ order.specInfo }}</p>
      <p v-if="orderQuantity > 1">购买数量：{{ orderQuantity }} 件</p>
      <p v-if="orderAddons.length">附加服务：{{ orderAddons.map(a => a.name + (a.price != null ? '（+¥' + displayPrice(a.price) + '）' : '')).join('、') }}</p>
      <p v-if="preferredTime">期望开黑时间：{{ preferredTime }}</p>
      <p v-if="batchNo" class="muted">合并结算批次：{{ batchNo }}</p>
      <PriceBreakdown :price="order"/>
      <p v-if="order.playerName"><PublicUserLink class="order-player" :identity="role==='user' ? {userId:order.playerUserId} : undefined">
        <AvatarImage :src="order.playerAvatar" class="player-avatar" />接单员：{{ order.playerName }}<VerifiedPlayerBadge v-if="role==='user' && publicUserHome({userId:order.playerUserId})"/>
      </PublicUserLink></p>
      <p v-if="order.createdAt" class="muted">创建时间：{{ order.createdAt }}</p>
      <p v-if="order.completeTime" class="muted">完成时间：{{ order.completeTime }}</p>
      <dl v-if="details.length" class="order-fields">
        <template v-for="[key,value] in details" :key="key"><dt>{{ key }}</dt><dd>{{ value }}</dd></template>
      </dl>
      </div>
    </details>
    <OrderAfterSales :order="order" :order-id="id" :disabled="pending" @refresh="reload" />
  </template>
</template>
<style scoped>
.order-receipt summary{font-weight:700;cursor:pointer;line-height:var(--ui-touch)}
.order-receipt{display:block;padding-block:var(--ui-space-1)}
.order-receipt[open]{padding-block-end:var(--ui-space-4)}
.order-player{display:inline-flex;align-items:center;gap:var(--ui-space-2)}
.player-avatar{width:2rem;aspect-ratio:1;flex:none;border-radius:50%}
.order-controls{grid-template-columns:repeat(auto-fit,minmax(min(100%,8rem),1fr))}
.order-controls > :not(.button){grid-column:1/-1}
.order-fields{margin:0;display:grid;grid-template-columns: minmax(4rem,1fr) minmax(0,2fr);gap:var(--ui-space-2)}
.order-fields dt{color:var(--muted)}.order-fields dd{margin:0;white-space:pre-wrap}
</style>
<style src="./order-layout.css"></style>
