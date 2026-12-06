<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import { onMounted,onScopeDispose,ref } from 'vue'
import { useRoute } from 'vue-router'
import { useNoticeCounts } from '../chat/useNoticeCounts'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import UiIcon from '../../shared/UiIcon.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { ApiError } from '../../integrations/http'
import { revokeSession } from '../account/api'
import { profile,setOnline,switchPlayer,workList,workOverview } from './api'
const session=useSession(),route=useRoute()
const token=()=>route.name==='player-home'?session.tokens.player:''
import { badgeText } from '../chat/badgeSnapshot'
const {system,chat,badges}=useNoticeCounts('player',token)
const {data,pending,error,reload}=useScopedResource(token,s=>profile(token(),s))
const overview=useScopedResource(token,s=>workOverview(token(),s))
const recent=useScopedResource(token,s=>workList(token(),false,1,s,{status:'ASSIGNED',pageSize:3}))
function money(value:unknown){return value!=null&&Number.isFinite(Number(value))?'¥'+Number(value).toFixed(2):'—'}
const busy=ref(false),issue=ref(''),apply=ref(false)
const visible=()=>{if(token()&&document.visibilityState==='visible'&&!pending.value&&!busy.value){
  void reload();void overview.reload();void recent.reload()
}}
onMounted(()=>document.addEventListener('visibilitychange',visible))
onScopeDispose(()=>document.removeEventListener('visibilitychange',visible))
async function enter() {
  const token = session.tokens.user
  if (!token || busy.value) return
  busy.value = true; issue.value = ''; apply.value=false
  try {
    const result = await switchPlayer(token)
    if (!result?.token) throw new Error('未取得打手登录凭据')
    if (token === session.tokens.user) session.setToken('player',result.token)
  } catch (err) {
    apply.value = err instanceof ApiError && [1002,1003,1004].includes(err.code)
    issue.value = err instanceof Error ? err.message : '进入工作中心失败'
  } finally { busy.value=false }
}
async function online() {
  const token=session.tokens.player, player=data.value
  if (!token || busy.value || player?.status !== 'ACTIVE') return
  busy.value=true; issue.value=''
  try { await setOnline(token,player.isOnline!==1) }
  catch(err) { issue.value=err instanceof Error?err.message:'状态未确认' }
  finally { if(token===session.tokens.player) await reload(); busy.value=false }
}
async function quit() {
  const token=session.tokens.player
  if (!token || busy.value) return
  busy.value=true; issue.value=''
  try { await revokeSession('player',token) }
  catch { issue.value='服务端退出未确认，本机已退出打手身份。' }
  finally { if(token===session.tokens.player) session.setToken('player',''); busy.value=false }
}
</script>
<template>
  <section class="workbench">
    <div v-if="!session.tokens.player" class="card entry-card">
      <span class="entry-badge" aria-hidden="true"><UiIcon name="svc-gamepad" :size="28"/></span>
      <div class="entry-copy">
        <h2>打手工作台</h2>
        <p>{{ session.tokens.user ? '切换到接单员身份查看派单、大厅与收益明细' : '登录账号后即可切换打手身份或申请入驻' }}</p>
      </div>
      <button v-if="session.tokens.user" class="button primary entry-cta" :disabled="busy" @click="enter">进入打手工作台</button>
      <RouterLink v-else class="button primary entry-cta" :to="{ name:'login',query:{ redirect:'/work/player' } }">登录后进入</RouterLink>
    </div>
    <LoadFeedback :pending="pending" :error="error" @retry="reload" />
    <template v-if="data && session.tokens.player">
      <section class="card duty" aria-label="打手身份与接单状态">
        <header class="player-head">
          <AvatarImage :src="data.avatar" class="portrait" />
          <div class="player-meta">
            <div class="name-line">
              <h2>{{ data.nickname || '打手工作台' }}<VerifiedPlayerBadge v-if="data.status === 'ACTIVE'"/></h2>
              <span class="level-chip">{{ data.levelName || '未设置等级' }}</span>
            </div>
            <p class="duty-sub">编号 #{{ data.id }}</p>
          </div>
        </header>
        <div class="duty-bar" :class="{ active: data.status === 'ACTIVE' && data.isOnline === 1 }">
          <div class="duty-status">
            <span class="status-title">
              <i class="duty-dot" :class="{ on: data.status === 'ACTIVE' && data.isOnline === 1 }" aria-hidden="true"></i>
              <strong>{{ data.status === 'ACTIVE' ? (data.isOnline === 1 ? '接单中' : '休息中') : '当前账号不可接单' }}</strong>
            </span>
            <small>{{ data.status === 'ACTIVE' ? (data.isOnline === 1 ? '正在接收派单与大厅新单' : '已暂停接单推送，可随时开启') : '联系客服或等待账号恢复后可开启' }}</small>
          </div>
          <button v-if="data.status==='ACTIVE'" type="button" class="duty-switch" :class="{ on: data.isOnline === 1 }" :disabled="busy || pending" @click="online">
            <span class="switch-label">{{ data.isOnline === 1 ? '暂停接单' : '开启接单' }}</span>
            <span class="switch-track" aria-hidden="true"><i class="switch-thumb"></i></span>
          </button>
        </div>
      </section>

      <RouterLink class="card stack income" to="/work/player/earnings" aria-label="我的收益">
        <span class="heading"><span class="income-label">累计收入</span><span class="income-more">收益明细 <UiIcon name="ui-next" :size="15"/></span></span>
        <strong>{{ money(overview.data.value?.wallet?.totalIncome) }}</strong>
        <dl>
          <div><dt>今日完成</dt><dd>{{ overview.data.value?.todayCompleted ?? '—' }}</dd></div>
          <div><dt>今日收入</dt><dd>{{ money(overview.data.value?.todayIncome) }}</dd></div>
          <div><dt>可用余额</dt><dd>{{ money(overview.data.value?.wallet?.balance) }}</dd></div>
        </dl>
      </RouterLink>

      <div v-if="overview.error.value" class="heading"><span class="muted">收益暂不可用</span><button class="button" @click="overview.reload">重试读取收益</button></div>

      <nav class="card quick-links" aria-label="接单员快捷入口">
        <RouterLink class="quick-link" to="/work/player/hall"><UiIcon name="svc-gamepad" :size="26"/><span>接单大厅</span></RouterLink>
        <RouterLink class="quick-link" to="/work/player/orders"><UiIcon name="menu-order" :size="26"/><span>我的接单<small v-if="badges.assigned" class="badge-count" :aria-label="'待接'+badges.assigned+'项'">{{ badgeText(badges.assigned) }}</small></span></RouterLink>
        <RouterLink class="quick-link" to="/work/tasks?role=player"><UiIcon name="order-pending" :size="26"/><span>待办事项<small v-if="badges.total" class="badge-count" :aria-label="'待办'+badges.total+'项'">{{ badgeText(badges.total) }}</small></span></RouterLink>
        <RouterLink class="quick-link" to="/work/player/withdraw"><UiIcon name="svc-wallet" :size="26"/><span>押金与提现</span></RouterLink>
      </nav>

      <section v-if="recent.error.value || recent.data.value?.records?.length" class="card stack pending-box" aria-label="待处理订单">
        <div class="heading"><h2>待处理订单</h2><RouterLink class="see-all" to="/work/player/orders?status=ASSIGNED">查看全部<UiIcon name="ui-next" :size="14"/></RouterLink></div>
        <LoadFeedback :error="recent.error.value" @retry="recent.reload()" />
        <div class="pending-list">
          <RouterLink v-for="row in recent.data.value?.records" :key="row.id" class="pending-row"
            :to="{name:'player-order',params:{id:row.id}}">
            <span class="pending-copy">
              <strong>{{ row.productName || row.orderNo || '查看订单' }}</strong>
              <small v-if="row.orderNo || row.amount != null">{{ row.orderNo }}<template v-if="row.amount != null"> · {{ money(row.amount) }}</template></small>
            </span>
            <UiIcon name="ui-next" :size="15"/>
          </RouterLink>
        </div>
      </section>

      <nav class="card menu" aria-label="工作与管理">
        <RouterLink to="/account/wechat-notifications?role=player"><UiIcon name="svc-wechat" :size="22"/><span>公众号通知</span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink to="/work/player/homepage"><UiIcon name="svc-user" :size="22"/><span>我的打手主页</span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink to="/work/player/withdraw/history"><UiIcon name="menu-order" :size="22"/><span>提现记录</span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink to="/work/player/accounts"><UiIcon name="svc-bank" :size="22"/><span>提现账户</span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink to="/work/player/deposit/refund"><UiIcon name="order-after" :size="22"/><span>押金退款</span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink v-if="badges.pending('ACCEPT')" to="/work/tasks?role=player&kind=ACCEPT"><UiIcon name="order-pending" :size="22"/><span>待接单<small v-if="badges.pending('ACCEPT')" class="badge-count" :aria-label="'待接单'+badges.pending('ACCEPT')+'项'">{{ badgeText(badges.pending('ACCEPT')) }}</small></span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink v-if="badges.pending('RELAY_ACCEPT')" to="/work/tasks?role=player&kind=RELAY_ACCEPT"><UiIcon name="menu-order" :size="22"/><span>待接力<small v-if="badges.pending('RELAY_ACCEPT')" class="badge-count" :aria-label="'待接力'+badges.pending('RELAY_ACCEPT')+'项'">{{ badgeText(badges.pending('RELAY_ACCEPT')) }}</small></span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink to="/work/player/invites"><UiIcon name="svc-users" :size="22"/><span>协同邀请<small v-if="badges.pending('INVITE')" class="badge-count" :aria-label="'待处理邀请'+badges.pending('INVITE')+'项'">{{ badgeText(badges.pending('INVITE')) }}</small></span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink to="/work/player/reviews"><UiIcon name="menu-review" :size="22"/><span>收到的评价</span><UiIcon name="ui-next" :size="15"/></RouterLink>
        <RouterLink to="/work/player/messages">
          <UiIcon name="tab-messages" :size="22"/>
          <span class="menu-title">打手消息<em v-if="chat" class="count-pill">{{ chat>99?'99+':chat }}</em></span>
          <UiIcon name="ui-next" :size="15"/>
        </RouterLink>
        <RouterLink to="/work/player/inbox">
          <UiIcon name="header-bell" :size="22"/>
          <span class="menu-title">系统通知<em v-if="system" class="count-pill">{{ system>99?'99+':system }}</em></span>
          <UiIcon name="ui-next" :size="15"/>
        </RouterLink>
      </nav>

      <div class="foot-actions">
        <RouterLink to="/account" class="button foot-btn">返回用户端</RouterLink>
        <button v-if="session.tokens.player" :disabled="busy" class="button foot-btn" @click="quit">退出打手身份</button>
      </div>
    </template>
    <p v-if="issue" role="alert">{{ issue }}</p>
    <RouterLink v-if="apply || (!session.tokens.player && session.tokens.user)" class="button apply-btn" to="/work/player/apply">入驻申请与进度</RouterLink>
  </section>
</template>
<style scoped>
.workbench { display: grid; gap: var(--ui-space-4); min-width: 0; }
.entry-card { display: grid; justify-items: center; text-align: center; gap: var(--ui-space-3); padding: var(--ui-space-6) var(--ui-space-4); border-radius: var(--ui-radius-lg); }
.entry-badge { display: inline-flex; align-items: center; justify-content: center; width: 40px; height: 40px; background: transparent; color: var(--text); }
.entry-copy h2 { font-size: 1.15rem; font-weight: 700; }
.entry-copy p { margin-block-start: 4px; font-size: .875rem; color: var(--muted); }
.entry-cta, .apply-btn { width: 100%; border-radius: var(--ui-radius-pill); min-height: 46px; }
.duty { display: grid; gap: var(--ui-space-3); padding: var(--ui-space-4); border-radius: var(--ui-radius-lg); }
.player-head { display: flex; align-items: center; gap: var(--ui-space-3); overflow-wrap: anywhere; }
.portrait { width: 54px; height: 54px; aspect-ratio: 1; flex: none; border-radius: 50%; }
.player-meta { display: grid; gap: 3px; min-width: 0; flex: 1; }
.name-line { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.name-line h2 { font-size: 1.125rem; font-weight: 700; }
.level-chip { padding: 2px 9px; border-radius: var(--ui-radius-pill); background: var(--ui-subtle); color: var(--text); font-size: .75rem; font-weight: 600; }
.duty-sub { font-size: .78rem; color: var(--muted); font-variant-numeric: tabular-nums; }
.duty-bar {
  display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: var(--ui-space-3);
  padding: 12px 14px; border-radius: 14px; background: var(--ui-subtle);
  transition: background-color var(--ui-motion-normal) ease;
}
.duty-status { display: grid; gap: 2px; min-width: 0; }
.status-title { display: inline-flex; align-items: center; gap: 7px; font-size: .9375rem; }
.duty-status small { font-size: .75rem; color: var(--muted); }
.duty-dot { width: 8px; height: 8px; border-radius: 50%; border: 1.5px solid var(--muted); background: transparent; flex: none; }
.duty-dot.on { background: var(--accent); border-color: var(--accent); box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 16%, transparent); }
.duty-switch {
  display: inline-flex; align-items: center; gap: 8px; min-height: 40px; padding: 4px 6px 4px 12px;
  border: 0; border-radius: var(--ui-radius-pill); background: var(--surface); color: var(--text);
  font-size: .8125rem; font-weight: 600; box-shadow: 0 2px 8px rgb(0 0 0 / .06);
  transition: transform var(--ui-motion-fast) var(--ease), background-color var(--ui-motion-normal) ease;
}
.duty-switch:active:not(:disabled) { transform: scale(.97); }
.switch-track {
  position: relative; width: 40px; height: 24px; border-radius: var(--ui-radius-pill);
  background: var(--line); padding: 3px; display: flex; align-items: center;
  transition: background-color var(--ui-motion-normal) ease;
}
.duty-switch.on .switch-track { background: var(--accent); }
.switch-thumb {
  width: 18px; height: 18px; border-radius: 50%; background: var(--surface);
  box-shadow: 0 1px 3px rgb(0 0 0 / .22); transition: transform var(--ui-motion-normal) var(--ease);
}
.duty-switch.on .switch-thumb { transform: translateX(16px); background: var(--on-accent); }
.income { background: var(--accent); color: var(--on-accent); border-radius: var(--ui-radius-lg); padding: var(--ui-space-5); overflow-wrap: anywhere; }
.income-label, .income-more { display: inline-flex; align-items: center; gap: 2px; font-size: .8125rem; opacity: .78; }
.income strong { font-size: 1.875rem; line-height: 1.15; letter-spacing: -.02em; font-variant-numeric: tabular-nums; }
.income dl { display: grid; grid-template-columns: repeat(3,minmax(0,1fr)); gap: var(--ui-space-2); margin: var(--ui-space-2) 0 0; }
.income dl > div { padding: 10px 8px; border-radius: 12px; background: color-mix(in srgb, var(--on-accent) 10%, transparent); }
.income dt { font-size: .72rem; opacity: .76; }
.income dd { margin: var(--ui-space-1) 0 0; font-weight: 650; font-variant-numeric: tabular-nums; }
.quick-links { display: grid; grid-template-columns: repeat(4,minmax(0,1fr)); padding: var(--ui-space-2); gap: var(--ui-space-1); border-radius: var(--ui-radius-lg); }
.quick-link { display: grid; justify-items: center; align-content: center; gap: var(--ui-space-2); min-height: 70px; text-align: center; color: var(--text); font-weight: 500; font-size: .8125rem; overflow-wrap: anywhere; border-radius: 12px; }
@media (max-width: 21rem) { .quick-link { font-size: .75rem; } }
.pending-box { border-radius: var(--ui-radius-lg); }
.see-all { display: inline-flex; align-items: center; gap: 2px; font-size: .8125rem; color: var(--muted); }
.pending-list { display: grid; gap: var(--ui-space-2); }
.pending-row {
  display: flex; align-items: center; justify-content: space-between; gap: var(--ui-space-2);
  padding: 12px 14px; border-radius: 14px; background: var(--ui-subtle); color: var(--text);
}
.pending-copy { display: grid; gap: 2px; min-width: 0; }
.pending-copy strong { font-size: .9375rem; font-weight: 600; overflow-wrap: anywhere; }
.pending-copy small { font-size: .78rem; color: var(--muted); font-variant-numeric: tabular-nums; }
.menu { display: grid; gap: 2px; padding-block: var(--ui-space-2); border-radius: var(--ui-radius-lg); }
.menu a { display: flex; align-items: center; gap: var(--ui-space-3); min-height: 48px; color: var(--text); font-size: .9375rem; font-weight: 500; }
.menu a .ui-icon:first-child { color: var(--text); flex: none; }
.menu a .ui-icon:last-child { margin-inline-start: auto; color: var(--muted); opacity: .65; }
.menu-title { display: inline-flex; align-items: center; gap: 8px; }
.count-pill {
  font-style: normal; padding: 1px 8px; border-radius: var(--ui-radius-pill);
  background: var(--ui-unread); color: #FFFFFF; font-size: .72rem; font-weight: 700;
}
.foot-actions { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: var(--ui-space-2); }
.foot-btn { border-radius: var(--ui-radius-pill); min-height: 44px; font-size: .875rem; }
</style>
