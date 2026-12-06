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
import ListPager from '../../shared/ListPager.vue'
import PlayerAcceptControl from './PlayerAcceptControl.vue'
import { workList } from './api'
import { orderCard } from './orderCard'

import { useShellUnread } from '../chat/shellUnread'
import { badgeText } from '../chat/badgeSnapshot'
const {badges,reload:refreshBadges}=useShellUnread('player')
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
const {rows,pending,error,more,currentPage,totalPages,total,load,goToPage,reload,refresh}=usePagedList(
  ()=>active()?JSON.stringify([active(),hall,hall?ids.value:status.value]):'',
  (page,signal)=>workList(active(),hall,page,signal,{categoryIds:ids.value,status:status.value}),20
)
const acceptNotice=ref(''),acceptError=ref(false)
watch(()=>[active(),route.fullPath],()=>{acceptNotice.value='';acceptError.value=false})
// 接单无论是否收到成功回执都回读列表，避免按旧的大厅状态再次操作。
async function refreshAfterAccept(success:boolean,message:string){
  if(success)void refreshBadges()
  acceptNotice.value=success?'已接单':message
  acceptError.value=!success
  await reload()
}
const cards=computed(()=>rows.value.map(item=>({item,view:orderCard(item,hall)})))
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
        :aria-current="status===value?'true':undefined" :to="{name:'player-orders',query:value?{status:value}:{}}">{{ label }}<small v-if="value==='ASSIGNED' && badges.assigned" class="badge-count">{{ badgeText(badges.assigned) }}</small></RouterLink>
    </nav>
    <button v-if="hall&&categories.error.value" type="button" class="button" @click="categories.refresh">重试分类</button>
    <p v-if="acceptNotice" :role="acceptError?'alert':'status'">{{ acceptNotice }}</p>
    <LoadFeedback :pending="pending&&!rows.length" :error="error" :empty="!rows.length" @retry="load" />
    <section v-if="cards.length" class="order-list" :aria-label="hall?'大厅订单':'接单记录'">
      <article v-for="{item,view} in cards" :key="item.id" class="order-card" :data-tone="view.tone">
        <header class="order-head">
          <div class="order-caption">
            <div class="tags"><span v-for="tag in view.tags" :key="String(tag)" class="type-pill">{{ tag }}</span><small>{{ orderStatusLabel(item.status) }}</small></div>
            <h2>{{ item.productName || '服务订单' }}</h2>
          </div>
          <p v-if="view.income" class="order-value"><span>{{ view.label }}&nbsp;</span><strong>¥{{ view.income }}</strong></p>
        </header>
        <div class="facts">
          <div v-if="item.customerMembership || item.specInfo" class="specs">
            <MembershipBadge :tier="item.customerMembership" show-name /><span v-if="item.specInfo">{{ item.specInfo }}</span>
          </div>
          <div v-if="view.amount || view.percent" class="meta"><span v-if="view.amount">订单总额 ¥{{ view.amount }}</span><span v-if="view.percent">抽佣 {{ view.percent }}</span></div>
          <div v-if="item.orderNo || item.createdAt" class="meta"><span v-if="item.orderNo">单号 {{ item.orderNo }}</span><time v-if="item.createdAt">{{ item.createdAt.replace('T',' ').slice(0,16) }}</time></div>
        </div>
        <footer class="order-actions">
          <RouterLink class="details" :aria-label="'查看详情：'+(item.productName || '服务订单')" :to="{name:'player-order',params:{id:item.id}}">查看详情<span aria-hidden="true"> ›</span></RouterLink>
          <PublicUserLink v-if="!hall && publicUserHome(item)" :identity="item">查看下单用户主页</PublicUserLink>
          <PlayerAcceptControl v-if="hall && item.status==='PAID'" :id="item.id" :token="session.tokens.player" label="立即接单" @resolved="refreshAfterAccept" />
        </footer>
      </article>
    </section>
    <button v-if="more" class="button" :disabled="pending" @click="load">{{ pending?'正在加载…':'加载更多' }}</button>
    <ListPager v-if="totalPages > 1" :page="currentPage" :total-pages="totalPages" :total="total" :disabled="pending" @change="goToPage" />
  </template>
</template>
<style scoped>
.hall-refresh { display:inline-flex; align-items:center; justify-content:center; gap:var(--ui-space-1); padding-inline:var(--ui-space-2); white-space:nowrap; }
@media (prefers-reduced-motion:no-preference) {
  .hall-refresh[aria-busy=true] .ui-icon { animation: hall-refresh-turn 1s linear infinite; }
  @keyframes hall-refresh-turn { to { transform:rotate(1turn); } }
}
.filter-rail { display:flex;min-inline-size:0;max-width:100%;gap:6px;overflow-x:auto;padding:4px;border-radius:var(--ui-radius-md);background:var(--ui-subtle); }
.filter-rail a { min-height:var(--ui-touch);padding-inline:14px;white-space:nowrap;flex:none;border-radius:var(--ui-radius-pill); }
.filter-rail .button:not(.primary) { background:transparent; }
.order-list { display:grid;min-width:0;grid-template-columns:minmax(0,1fr);gap:14px; }
.order-card { --stripe:#7a8895;display:grid;min-width:0;gap:12px;overflow-wrap:anywhere;padding:14px 14px 8px;border:1px solid var(--line);border-inline-start:4px solid var(--stripe);border-radius:var(--ui-radius-md);background:var(--surface);box-shadow:var(--theme-elevation,var(--ui-shadow)); }
.order-card[data-tone=designated] { --stripe:#9274b7; }
.order-card[data-tone=team] { --stripe:#589386; }
.order-card[data-tone=large] { --stripe:#b08c4b; }
.order-head { display:grid;grid-template-columns:minmax(0,1fr) fit-content(46%);align-items:start;gap:10px; }
.order-caption { min-width:0;display:grid;gap:6px; }
.order-head h2 { font-size:1.04rem; }
.tags,.specs,.meta { display:flex;align-items:center;gap:4px 8px;flex-wrap:wrap;min-width:0; }
.tags small,.meta { color:var(--muted);font-size:var(--ui-font-caption); }
.type-pill { max-width:100%;border-radius:var(--ui-radius-pill);background:color-mix(in srgb,var(--stripe) 16%,var(--surface));padding:2px 7px;font-size:.75rem;font-weight:620; }
.order-value { min-width:0;text-align:end;display:grid;gap:2px; }
.order-value span { color:var(--muted);font-size:var(--ui-font-caption); }
.order-value strong { line-height:1.15;font-size:clamp(1.22rem,5.6vw,1.75rem);font-variant-numeric:tabular-nums;letter-spacing:-.03em; }
.facts { display:grid;gap:5px; }
.facts:empty { display:none; }
.specs > span:not(.membership-badge-inline) { max-width:100%;padding:2px 6px;border-radius:6px;background:var(--ui-subtle);font-size:var(--ui-font-caption); }
.meta { font-variant-numeric:tabular-nums; }
.order-actions { display:flex;align-items:center;justify-content:space-between;gap:4px 12px;flex-wrap:wrap;border-top:1px solid var(--line);padding-block-start:5px; }
.order-actions :is(a,button) { min-height:var(--ui-touch);display:inline-flex;align-items:center; }
.details { gap:3px;font-weight:600; }
.order-actions .primary { border-radius:var(--ui-radius-pill); }
</style>
