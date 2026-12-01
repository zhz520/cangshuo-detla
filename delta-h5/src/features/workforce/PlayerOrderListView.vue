<script setup lang="ts">
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import PublicUserLink from '../../shared/PublicUserLink.vue'
import { publicUserHome } from '../../shared/publicUser'
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,ref,watch } from 'vue'
import { useRoute } from 'vue-router'
import type { Category } from '../../../../contracts/api-types'
import { useSession } from '../../integrations/session'
import { usePublicResource } from '../../shared/useResource'
import { usePagedList } from '../../shared/usePagedList'
import { getCategories } from '../catalog/api'
import { orderStatusLabel } from '../order/order-tabs'
import UiIcon from '../../shared/UiIcon.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import PlayerAcceptControl from './PlayerAcceptControl.vue'
import { workList } from './api'

const route=useRoute(), session=useSession()
const routeName=route.name
const active=()=>route.name===routeName?session.tokens.player:''
const hall=routeName==='player-hall'
const states=[
  ['','全部'],['ASSIGNED','待接单'],['ACCEPTED','已接单'],['IN_PROGRESS','进行中'],['COMPLETED','待确认'],
  ['CONFIRMED','已完成'],['REVIEWED','已评价'],['DISPUTED','争议中'],['CANCELLED','已取消'],
]
const status=computed(()=>states.find(([value])=>value===route.query.status)?.[0]??'')
const category=computed(()=>typeof route.query.category==='string'&&/^[1-9]\d{0,18}$/.test(route.query.category)?route.query.category:'')
const categories=usePublicResource(()=>hall&&active()?'public:category-tree':'public:no-category', key=>key==='public:category-tree'?getCategories():Promise.resolve([]))
function categoryIds(value:Category):number[]{
  return [...(value.id?[value.id]:[]),...(value.children??[]).flatMap(categoryIds)]
}
const ids=computed(()=>{
  const item=categories.data.value?.find(c=>String(c.id)===category.value)
  return item?categoryIds(item).join(','):category.value||undefined
})
const {rows,pending,error,more,load,reload,refresh}=usePagedList(
  ()=>active()?JSON.stringify([active(),hall,hall?ids.value:status.value]):'',
  (page,signal)=>workList(active(),hall,page,signal,{categoryIds:ids.value,status:status.value}),20
)
const acceptNotice=ref(''),acceptError=ref(false)
watch(()=>[active(),route.fullPath],()=>{acceptNotice.value='';acceptError.value=false})
async function refreshAfterAccept(success:boolean,message:string){
  acceptNotice.value=success?'已接单':message
  acceptError.value=!success
  await reload()
}
function money(value:unknown){
  return value!=null&&Number.isFinite(Number(value))?'¥'+Number(value).toFixed(2):''
}
function estimate(amount:unknown,rate:unknown){
  return money(amount)&&rate!=null&&Number(rate)>=0&&Number(rate)<=1?money(Number(amount)*(1-Number(rate))):''
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <template v-else>
    <Teleport defer v-if="hall && active()" to="#store-header-actions">
      <button type="button" class="header-action hall-refresh" aria-label="刷新大厅" :aria-busy="pending" :disabled="pending" @click="refresh">
        <UiIcon name="ui-refresh" :size="18"/><span>刷新</span>
      </button>
    </Teleport>
    <nav v-if="hall" class="filter-rail" aria-label="大厅分类">
      <RouterLink class="button" :class="{primary:!category}" :aria-current="!category?'true':undefined" :to="{name:'player-hall'}">全部</RouterLink>
      <RouterLink v-for="c in categories.data.value" :key="c.id" class="button" :class="{primary:String(c.id)===category}"
        :aria-current="String(c.id)===category?'true':undefined" :to="{name:'player-hall',query:{category:c.id}}">{{ c.name }}</RouterLink>
    </nav>
    <nav v-else class="filter-rail" aria-label="接单状态">
      <RouterLink v-for="[value,label] in states" :key="value" class="button" :class="{primary:status===value}"
        :aria-current="status===value?'true':undefined" :to="{name:'player-orders',query:value?{status:value}:{}}">{{ label }}</RouterLink>
    </nav>
    <button v-if="hall&&categories.error.value" type="button" class="button" @click="categories.refresh">重试分类</button>
    <p v-if="acceptNotice" :role="acceptError?'alert':'status'">{{ acceptNotice }}</p>
    <LoadFeedback :pending="pending&&!rows.length" :error="error" :empty="!rows.length" @retry="load" />
    <section v-if="rows.length" class="card orders" :aria-label="hall?'大厅订单':'接单记录'">
    <article v-for="item in rows" :key="item.id" class="stack">
      <RouterLink class="stack" :to="{ name:'player-order',params:{id:item.id} }">
        <span class="heading"><strong class="title">{{ item.productName || '服务订单' }}</strong><span class="state">{{ orderStatusLabel(item.status) }}</span></span>
        <span class="muted">{{ item.orderNo }}<template v-if="item.createdAt"> · {{ item.createdAt.replace('T',' ').slice(0,16) }}</template></span>
        <MembershipBadge :tier="item.customerMembership" show-name />
        <span v-if="money(item.amount)" class="price">{{ money(item.amount) }}</span>
      </RouterLink>
      <PublicUserLink v-if="!hall && publicUserHome(item)" :identity="item">查看下单用户主页</PublicUserLink>
      <div v-if="hall" class="hall-action">
        <span v-if="estimate(item.amount,item.commissionRate)" class="stack">
          <strong>预计到手 {{ estimate(item.amount,item.commissionRate) }}</strong>
          <small class="muted">抽佣 {{ Number(item.commissionRate)*100 }}%</small>
        </span>
        <PlayerAcceptControl v-if="item.status==='PAID'" :id="item.id" :token="session.tokens.player" label="立即接单" @resolved="refreshAfterAccept" />
      </div>
      <p v-else-if="money(item.settleAmount)">结算金额 {{ money(item.settleAmount) }}</p>
    </article>
    </section>
    <button v-if="more" class="button" :disabled="pending" @click="load">{{ pending?'正在加载…':'加载更多' }}</button>
  </template>
</template>
<style scoped>
.hall-refresh { display:inline-flex; align-items:center; justify-content:center; gap:var(--ui-space-1); padding-inline:var(--ui-space-2); white-space:nowrap; }
@media (prefers-reduced-motion:no-preference) {
  .hall-refresh[aria-busy=true] .ui-icon { animation: hall-refresh-turn 1s linear infinite; }
  @keyframes hall-refresh-turn { to { transform:rotate(1turn); } }
}
.orders{display:grid;gap:var(--ui-space-2);padding-block:var(--ui-space-2)}.orders article{padding-block:var(--ui-space-3);overflow-wrap:anywhere}
.filter-rail{display:flex;min-inline-size:0;gap:var(--ui-space-2);overflow-x:auto;padding:var(--ui-space-1)}
.filter-rail a{white-space:nowrap;flex-shrink:0;border-radius:var(--ui-radius-pill)}
.state{flex:none;border-radius:var(--ui-radius-pill);padding:var(--ui-space-1) var(--ui-space-2);background:var(--tab-active);font-size:.82rem}
.hall-action{display:flex;align-items:center;justify-content:space-between;gap:var(--ui-space-3);flex-wrap:wrap;padding-block-start:var(--ui-space-2)}
.hall-action .stack{gap:var(--ui-space-1)}
</style>
