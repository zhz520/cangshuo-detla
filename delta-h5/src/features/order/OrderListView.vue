<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed, onUnmounted, ref, shallowRef, watch } from 'vue'
import { usePullRefresh } from '../../shared/usePullRefresh'
import { useRoute } from 'vue-router'
import { orderTab,orderTabs,orderStatusLabel,canRepeatOrder,canContactPlayer } from './order-tabs'
import type { Order } from '../../../../contracts/api-types'
import { useOrderActor } from '../../integrations/session'
import { getOrderList, type CustomerOrder } from './api'
import { getProfile } from '../account/api'
import { useScopedResource } from '../../shared/useScopedResource'
import AvatarImage from '../../shared/AvatarImage.vue'
import PublicUserLink from '../../shared/PublicUserLink.vue'
import { publicUserHome } from '../../shared/publicUser'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ListPager from '../../shared/ListPager.vue'
import { useShellUnread } from '../chat/shellUnread'
import { badgeText } from '../chat/badgeSnapshot'
const {badges}=useShellUnread('user')
const {role,token:actorToken}=useOrderActor()
const route=useRoute(),tab=computed(()=>orderTab(route.query.tab))
const ownerToken=()=>route.name==='orders'&&role.value==='user'?actorToken.value:''
const {data:owner}=useScopedResource(ownerToken,s=>getProfile(ownerToken(),s))
// 只有当前正式账号与订单归属一致时才显示本人操作；游客查单不开放这些入口。
function ownerActions(item:Order) {
  return role.value==='user'&&!!owner.value?.id&&String(owner.value.id)===String(item.userId)
}
function amount(value?:number){return value!=null&&Number.isFinite(Number(value))?'¥'+Number(value).toFixed(2):''}
const directStatus=computed(()=>tab.value.statuses.length===1?tab.value.statuses[0]:undefined)
const visible=computed(()=> items.value.filter(item => tab.value.statuses.length===0 ||
  tab.value.statuses.some(status=>status===item.status)))

const items = shallowRef<CustomerOrder[]>([])
const next = ref(1), currentPage = ref(1), totalPages = ref(1), total = ref(0)
const ended = ref(false), pending = ref(false), error = ref('')
let job: AbortController | undefined
async function fetchOrderPage(page: number, replace: boolean) {
  const token = actorToken.value, scope=role.value
  if (!token || pending.value || (!replace && ended.value)) return
  if (replace) job?.abort()
  const current = new AbortController()
  job = current; pending.value = true; error.value = ''
  try {
    const result = await getOrderList(page, token, current.signal,scope,directStatus.value)
    if (current.signal.aborted || token !== actorToken.value || scope!==role.value) return
    const rows = result.records ?? []
    if (replace) {
      items.value = rows.filter(order => !!order.id)
      window.scrollTo?.({ top: 0, behavior: 'smooth' })
    } else {
      const byId = new Map(items.value.map(order => [order.id, order]))
      rows.forEach(order => { if (order.id) byId.set(order.id,order) })
      items.value = [...byId.values()]
    }
    const rawTotal = Number(result.total)
    const rawPages = Number(result.pages)
    if (Number.isFinite(rawTotal) && rawTotal > 0) total.value = rawTotal
    if (Number.isFinite(rawPages) && rawPages > 0) totalPages.value = rawPages
    else if (total.value > 0) totalPages.value = Math.max(1, Math.ceil(total.value / 20))
    else totalPages.value = rows.length >= 20 ? Math.max(totalPages.value, page + 1) : Math.max(page, 1)
    currentPage.value = page
    next.value = page + 1
    ended.value = !rows.length || (rawPages > 0 ? page >= rawPages : rows.length < 20)
  } catch (e) {
    if (!current.signal.aborted) error.value = e instanceof Error ? e.message : '订单列表读取失败'
  } finally { if (!current.signal.aborted) pending.value = false }
}
const load = () => fetchOrderPage(next.value, false)
const goToPage = (target: number) => fetchOrderPage(target, true)
function reload() {
  job?.abort(); items.value = []; next.value = 1; currentPage.value = 1; totalPages.value = 1; total.value = 0; ended.value = false; pending.value = false; error.value = ''
  void load()
}
watch([role,actorToken,directStatus], reload, { immediate: true,flush:'sync' })
usePullRefresh(reload)
onUnmounted(() => job?.abort())
</script>
<template>
  <RouterLink to="/orders/lookup" class="button lookup-entry">{{ role==='user'?'绑定游客订单':'游客查单' }}</RouterLink>
  <AccessEntry v-if="!actorToken" :to="{name:'login',query:{redirect:route.fullPath}}">登录查看我的订单</AccessEntry>
  <section v-else class="stack order-list" aria-label="我的订单">
    <nav class="order-tabs" aria-label="订单状态">
      <RouterLink v-for="option in orderTabs" :key="option.key" class="button" :class="{primary:tab.key===option.key}"
        :aria-current="tab.key===option.key?'page':undefined" :to="{name:'orders',query:option.key==='all'?{}:{tab:option.key}}">{{ option.label }}<small v-if="option.key==='pending' && badges.pending('PAY')" class="badge-count">{{ badgeText(badges.pending('PAY')) }}</small><small v-if="option.key==='completed' && badges.pending('CONFIRM')" class="badge-count" aria-label="待确认完成">{{badgeText(badges.pending('CONFIRM'))}}</small></RouterLink>
    </nav>
    <template v-for="item in visible" :key="item.id">
      <article v-if="item.id" class="card stack">
        <RouterLink class="stack" :to="{ name:'order', params:{ id:item.id } }">
          <span class="order-main"><strong class="title">{{ item.productName }}</strong><strong v-if="amount(item.amount)" class="price">{{ amount(item.amount) }}</strong></span>
          <span class="ord-pair"><span class="ord-metadata">{{ item.orderNo }}</span><span class="order-state">{{ orderStatusLabel(item.status) }}</span></span>
          <span v-if="item.playerName" class="player-summary"><AvatarImage :src="item.playerAvatar" class="small-avatar" />{{ item.playerName }}<VerifiedPlayerBadge v-if="role==='user' && publicUserHome({userId:item.playerUserId})"/></span>
        </RouterLink>
        <footer class="order-foot">
          <span class="order-total"><time v-if="item.createdAt" class="muted">{{ item.createdAt.replace('T',' ').slice(0,16) }}</time></span>
          <PublicUserLink v-if="role==='user' && item.playerName && publicUserHome({userId:item.playerUserId})" :identity="{userId:item.playerUserId}"
            :aria-label="'查看'+item.playerName+'的主页'">主页</PublicUserLink>
          <nav v-if="ownerActions(item)" class="order-actions" aria-label="订单操作">
            <RouterLink v-if="canRepeatOrder(item.status)" class="button" :to="{name:'checkout-repeat',params:{id:item.id}}">再次下单</RouterLink>
            <RouterLink v-if="canContactPlayer(item.status,item.playerId)" class="button" :to="{name:'conversation-by-order',params:{id:item.id}}">聊天</RouterLink>
            <RouterLink v-if="item.status==='PENDING_PAYMENT'" class="button primary" :to="{name:'order-payment',params:{id:item.id}}">去支付</RouterLink>
            <RouterLink v-else-if="item.status==='COMPLETED'" class="button primary" :to="{name:'order',params:{id:item.id}}">确认完成</RouterLink>
            <RouterLink v-else-if="item.status==='CONFIRMED'" class="button primary"
              :to="{name:'review-create',query:{orderId:item.id}}">去评价</RouterLink>
          </nav>
        </footer>
      </article>
    </template>
    <p v-if="!pending&&!error&&!ended&&!visible.length" class="muted">已加载的订单中没有这一状态，可继续加载。</p>
    <LoadFeedback :pending="pending" :error="error" :empty="ended && !visible.length" @retry="load" />
    <button v-if="!ended && !pending && !error" class="button" @click="load">加载更多</button>
    <ListPager v-if="totalPages > 1" :page="currentPage" :total-pages="totalPages" :total="total" :disabled="pending" @change="goToPage" />
  </section>
</template>
<style scoped>
.lookup-entry{justify-self:end}
.order-main{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:baseline;gap:var(--ui-space-3)}
.order-main .price{font-size:1.125rem;font-variant-numeric:tabular-nums}
.order-list{overflow-wrap:anywhere}
.order-tabs{min-inline-size:0}
.order-tabs{display:flex;gap:var(--ui-space-2);overflow-x:auto;padding:var(--ui-space-1)}
.order-tabs a{white-space:nowrap;flex:1 0 auto;padding-inline:var(--ui-space-3);border-radius:var(--ui-radius-pill)}
.order-state{flex:none;white-space:nowrap;font-size:.82rem;background:var(--tab-active);border-radius:var(--ui-radius-pill);padding:var(--ui-space-1) var(--ui-space-2)}
.player-summary{display:flex;align-items:center;gap:var(--ui-space-2);color:var(--muted);overflow-wrap:anywhere}
.small-avatar{width:2rem;aspect-ratio:1;flex:none;border-radius:50%}
.order-foot{display:flex;align-items:center;justify-content:space-between;gap:var(--ui-space-3);flex-wrap:wrap;padding-block-start:var(--ui-space-2)}
.order-total,.order-actions{display:flex;align-items:center;gap:var(--ui-space-2);flex-wrap:wrap}
.order-total time{font-size:.82rem}
.order-actions{margin-inline-start:auto;justify-content:flex-end}
.order-actions a{padding-inline:var(--ui-space-4);white-space:nowrap}
</style>
<style src="./order-layout.css"></style>
