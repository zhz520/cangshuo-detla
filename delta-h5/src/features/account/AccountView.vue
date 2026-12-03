<script setup lang="ts">
import UiIcon from "../../shared/UiIcon.vue"
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import AvatarImage from '../../shared/AvatarImage.vue'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import CustomerServiceButton from '../chat/CustomerServiceButton.vue'
import TechSupportFooter from './TechSupportFooter.vue'
import SettingsGroup from './SettingsGroup.vue'
import SettingsRow from './SettingsRow.vue'
import { membership,playerApplication } from './accountSummary'
import { identity as fetchIdentity } from './identity'
import { profile as readPlayerProfile } from '../workforce/api'
import { wallet } from '../wallet/api'
import { orderTabs } from '../order/order-tabs'
import { getProfile } from './api'
import { useStorefrontSite } from '../../app/site'
import { safeReturn } from '../../app/legacy'
import AccountUid from './AccountUid.vue'
import { membershipPresentation } from './membershipPresentation'
import './membershipTheme.css'

import { useShellUnread } from '../chat/shellUnread'
import { badgeText } from '../chat/badgeSnapshot'
const {badges}=useShellUnread('user')
const session=useSession(),route=useRoute()
const {data:site}=useStorefrontSite()
const token=()=>route.name==='account'?session.tokens.user:''
const member=useScopedResource(token,s=>membership(token(),s))
const application=useScopedResource(token,s=>playerApplication(token(),s))
const playerOnly=()=>route.name==='account'&&!session.tokens.user?session.tokens.player:''
const playerProfile=useScopedResource(playerOnly,s=>readPlayerProfile(playerOnly(),s))
const allowedPlayer=computed(()=>token()?application.data.value?.registered===true&&application.data.value.status==='ACTIVE':playerProfile.data.value?.status==='ACTIVE')
const profile=useScopedResource(token,signal=>getProfile(token(),signal))
const balance=useScopedResource(token,signal=>wallet(token(),signal))
const identityMode=computed(()=>String(site.value?.identity_prompt_mode||'OFF').toUpperCase())
const identityStatus=useScopedResource(
  ()=>token() && ['REMIND','REQUIRED'].includes(identityMode.value) ? token() : '',
  signal=>fetchIdentity(token(),signal),
)
const showIdentityReminder=computed(()=>!!identityStatus.data.value?.available && identityStatus.data.value.status!=='APPROVED')
const shortcutIcons={pending:'order-pending',active:'order-progress',completed:'order-done',aftersale:'order-after',all:'menu-order'}
const orderShortcuts=orderTabs.slice(1)
const orderBadge=(key:string)=>key==='pending'?badges.value.pending('PAY'):key==='completed'?badges.value.pending('CONFIRM'):0
const details=computed(()=>member.data.value && membershipPresentation(member.data.value))
const accountLinks=[
  { icon:'menu-heart',label:'我的收藏',to:'/account/library' },
  { icon:'menu-coupon',label:'优惠券',to:'/account/coupons' },
  { icon:'menu-review',label:'服务评价',to:'/orders?tab=completed' },
]
function gated(target:string) {
  return session.tokens.user?target:{name:'login',query:{redirect:target}}
}
const loginHere=computed(()=>({name:'login',query:{redirect:safeReturn(route.fullPath)}}))
function accountAmount() {
  const amount=balance.data.value?.balance
  return amount!==undefined&&amount!==null&&Number.isFinite(Number(amount))?'¥'+Number(amount).toFixed(2):'—'
}
</script>
<template>
  <Teleport defer v-if="route.name==='account'" to="#store-header-actions">
    <RouterLink class="header-action badge-anchor" aria-label="设置" :aria-description="badges.system?'有未读通知':undefined" to="/account/services"><UiIcon name="header-settings"/><i v-if="badges.system" class="badge-indicator" aria-hidden="true"/></RouterLink>
  </Teleport>
  <div class="account-page">
  <section class="card account-head account-tier-tone" :data-tier-tone="details?.tone" aria-label="账号">
    <AvatarImage class="portrait account-tier-avatar" :src="profile.data.value?.avatar || playerProfile.data.value?.avatar" eager/>
    <div class="profile-copy">
      <div class="profile-name">
        <RouterLink class="profile-link" :to="session.tokens.user?'/account/home':loginHere">
          {{ session.tokens.user ? profile.data.value?.nickname || '个人主页' : '登录账号' }}
        </RouterLink>
        <MembershipBadge v-if="details" class="account-tier-name" :tier="details.tier" show-name/>
      </div>
      <div v-if="profile.data.value?.id != null || allowedPlayer" class="profile-meta">
        <AccountUid v-if="profile.data.value?.id != null" :id="profile.data.value.uid ?? profile.data.value.id"/>
        <span v-if="allowedPlayer" class="verified">
          <UiIcon name="ui-badge-check" :size="16"/>{{ playerOnly() && playerProfile.data.value?.nickname ? playerProfile.data.value.nickname+' · 认证打手' : '认证打手' }}
        </span>
      </div>
    </div>
    <UiIcon class="chevron" name="ui-next" :size="16"/>
  </section>
  <section class="balance-panel" aria-label="账户余额">
    <RouterLink :to="gated('/wallet')"><span>账户余额</span><strong>{{ accountAmount() }}</strong></RouterLink>
    <RouterLink :to="session.tokens.user?'/wallet/recharge':loginHere" class="button">{{ session.tokens.user ? '充值' : '登录' }}</RouterLink>
  </section>
  <RouterLink v-if="showIdentityReminder" class="card identity-prompt" to="/account/identity">
    <UiIcon name="svc-identity" :size="20"/>
    <span>{{ identityMode==='REQUIRED'?'本站要求完成实名认证后方可下单，去认证':'建议完成实名认证，保障账号与交易安全' }}</span>
    <UiIcon class="prompt-next" name="ui-next" :size="15"/>
  </RouterLink>
  <section v-if="allowedPlayer" class="card player-studio" aria-label="打手工作台入口">
    <RouterLink class="studio-link" to="/work/player">
      <span class="studio-icon" aria-hidden="true"><UiIcon name="svc-gamepad" :size="26"/></span>
      <span class="studio-copy">
        <strong>打手工作台<small class="studio-tag">已认证</small></strong>
        <span>接单大厅 · 收益 · 订单进度</span>
      </span>
      <span class="studio-go">进入<UiIcon name="ui-next" :size="15"/></span>
    </RouterLink>
    <RouterLink v-if="!session.tokens.user && session.tokens.player" class="studio-todo" to="/work/tasks?role=player">
      <UiIcon name="order-pending" :size="18"/><span>待办事项</span><UiIcon class="todo-next" name="ui-next" :size="15"/>
    </RouterLink>
  </section>
  <nav class="card order-shortcuts" aria-label="订单快捷入口">
    <div class="order-index">
      <h2>我的订单</h2><RouterLink :to="gated('/orders')">全部订单<span aria-hidden="true"> <UiIcon name="ui-next" :size="16"/></span></RouterLink>
    </div>
    <RouterLink v-for="tab in orderShortcuts" :key="tab.key" :to="gated('/orders?tab='+tab.key)"><UiIcon :name="shortcutIcons[tab.key]" :size="28"/><span>{{ tab.label }}<small v-if="orderBadge(tab.key)" class="badge-count" :aria-label="tab.key==='pending'?'待支付订单':'待确认完成订单'">{{ badgeText(orderBadge(tab.key)) }}</small></span></RouterLink>
  </nav>
  <SettingsGroup title="我的服务" quiet class="account-services">
    <SettingsRow v-if="session.tokens.user" icon="order-pending" label="待办事项" to="/work/tasks" :badge="badges.total"/>
    <SettingsRow v-for="item in accountLinks" :key="item.to" :icon="item.icon" :label="item.label" :to="gated(item.to)"/>
    <SettingsRow v-if="session.tokens.user" icon="menu-coupon" label="我的中奖记录" to="/account/lucky-wheel-records"/>
    <SettingsRow v-if="!session.tokens.user" icon="svc-guest" label="游客查单" to="/orders/lookup"/>
    <CustomerServiceButton label="客服中心" with-icon site-routing chevron />
    <SettingsRow icon="menu-help" label="帮助与反馈" :to="gated('/complaints')"/>
  </SettingsGroup>
  <button v-if="application.error.value || playerProfile.error.value" class="button" @click="token()?application.reload():playerProfile.reload()">重新读取打手身份</button>
  <TechSupportFooter />
  </div>
</template>

<style scoped>
.account-page { display:grid; gap:var(--ui-space-5); min-width:0; }
.account-head {
  position:relative; isolation:isolate; display:grid; grid-template-columns:auto minmax(0,1fr) auto;
  align-items:center; gap:var(--ui-space-3); padding:var(--ui-space-3) var(--ui-space-4);
}
.portrait { width:clamp(44px,13vw,52px); aspect-ratio:1; border-radius:50%; }
.profile-copy { min-inline-size:0; }
.profile-name, .profile-meta { display:flex; align-items:center; flex-wrap:wrap; column-gap:var(--ui-space-2); }
.profile-link { font-size:1.125rem; font-weight:700; line-height:1.3; overflow-wrap:anywhere; min-inline-size:0; }
.profile-link::after { content:""; position:absolute; inset:0; border-radius:var(--ui-radius-lg); }
.profile-link:focus-visible::after { outline:2px solid var(--focus); outline-offset:2px; border-radius:var(--ui-radius-lg); }
.profile-meta { color:var(--muted); font-size:var(--ui-font-caption); }
.profile-meta :deep(.uid-control) { position:relative; }
.verified { display:inline-flex; align-items:center; gap:var(--ui-space-1); min-inline-size:0; overflow-wrap:anywhere; }
.verified .ui-icon { flex:none; }
.chevron { color:var(--muted); }
.identity-prompt { display: flex; align-items: center; gap: 10px; padding: var(--ui-space-3) var(--ui-space-4); border-radius: var(--ui-radius-lg); font-size: .875rem; font-weight: 550; color: var(--text); }
.identity-prompt > span { flex: 1; }
.identity-prompt .prompt-next { color: var(--muted); opacity: .7; }
.balance-panel {
  display: flex; align-items: center; justify-content: space-between; gap: var(--ui-space-3);
  min-height: 108px; padding: var(--ui-space-5); border-radius: var(--ui-radius-lg);
  background: var(--accent); color: var(--on-accent);
}
.balance-panel > a:first-child { min-width: 0; }
.balance-panel span { font-size: .8125rem; opacity: .78; }
.balance-panel strong { display: block; margin-block-start: var(--ui-space-1); font-size: clamp(1.625rem,6.5vw,2rem); font-weight: 700; line-height: 1.12; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; letter-spacing: -.02em; }
.balance-panel .button { flex: none; border: 0; background: var(--on-accent); color: var(--accent); border-radius: var(--ui-radius-pill); min-width: 72px; min-height: 40px; padding-inline: var(--ui-space-4); font-size: .875rem; font-weight: 650; }
.order-shortcuts { display: grid; min-width: 0; padding: var(--ui-space-4) var(--ui-space-3) var(--ui-space-3); gap: var(--ui-space-1); }
.order-shortcuts h2 { grid-column: 1 / -1; font-size: .9375rem; font-weight: 650; line-height: 1.4; margin: 0; }
.order-shortcuts { grid-template-columns: repeat(4,minmax(0,1fr)); }
.order-shortcuts > a { display: grid; place-content: center; justify-items: center; gap: var(--ui-space-2); color: var(--text); font-size: .8125rem; font-weight: 500; text-align: center; min-height: 72px; }
.order-shortcuts > a :deep(.ui-icon) { color: var(--text); }
.player-studio { display: grid; gap: var(--ui-space-2); padding: var(--ui-space-3) var(--ui-space-4); border-radius: var(--ui-radius-lg); }
.studio-link { display: grid; grid-template-columns: auto minmax(0,1fr) auto; align-items: center; gap: var(--ui-space-3); min-height: 52px; }
.studio-icon { display: grid; place-items: center; width: 44px; height: 44px; background: transparent; color: var(--text); }
.studio-copy { display: grid; gap: 2px; min-width: 0; }
.studio-copy strong { display: inline-flex; align-items: center; gap: 6px; font-size: 1rem; font-weight: 650; }
.studio-tag { padding: 1px 7px; border-radius: var(--ui-radius-pill); background: transparent; border: 1px solid var(--line); color: var(--text); font-size: .6875rem; font-weight: 600; }
.studio-copy span { font-size: .78rem; color: var(--muted); }
.studio-go { display: inline-flex; align-items: center; gap: 2px; padding: 6px 12px; border-radius: var(--ui-radius-pill); background: var(--ui-subtle); color: var(--text); font-size: .8125rem; font-weight: 600; }
.studio-todo { display: flex; align-items: center; gap: 8px; min-height: 40px; padding: 6px 12px; border-radius: 12px; background: var(--ui-subtle); color: var(--text); font-size: .875rem; font-weight: 550; }
.todo-next { margin-inline-start: auto; color: var(--muted); opacity: .7; }
.account-services :deep(.button) { justify-content:start; min-height:3.5rem; gap:var(--ui-space-4); padding:var(--ui-space-2) 0; border:0; border-radius:0; background:transparent; font-size:var(--ui-font-body); font-weight:500; color:var(--text); }
.account-services :deep(.button > span) { flex:1; text-align:start; }
.account-services :deep(.button > .ui-icon) { width:24px; height:24px; color:var(--text); flex:none; }
.account-services :deep(.row-chevron) { display:inline-flex; align-items:center; color:var(--muted); opacity:.65; font-style:normal; }

.order-index { grid-column: 1/-1; display: flex; align-items: center; justify-content: space-between; gap: var(--ui-space-2); padding-inline: var(--ui-space-1); }
.order-index h2 { margin: 0; }
.order-index a { display: inline-flex; align-items: center; gap: 2px; min-height: var(--ui-touch); font-size: .8125rem; color: var(--muted); }
</style>
