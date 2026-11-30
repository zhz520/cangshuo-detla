<script setup lang="ts">
import UiIcon from "../../shared/UiIcon.vue"
import { computed,ref,watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import MediaImage from '../../shared/MediaImage.vue'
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

const session=useSession(),route=useRoute()
const {data:site}=useStorefrontSite()
const defaultAvatar=computed(()=>site.value?.site_logo || '/static/images/delta-default-avatar.png')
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
const copied=ref('')
watch(token,()=>{copied.value=''},{flush:'sync'})
async function copyUid(){
  const owner=token(),uid=profile.data.value?.id
  if(!uid)return
  try{await navigator.clipboard.writeText(String(uid));if(token()===owner)copied.value='UID 已复制'}
  catch{if(token()===owner)copied.value='可长按 UID 复制'}
}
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
    <RouterLink class="header-action" aria-label="设置" to="/account/services"><UiIcon name="header-settings"/></RouterLink>
  </Teleport>
  <div class="account-page">
  <section class="account-head" aria-label="账号">
    <RouterLink class="profile" :to="session.tokens.user?'/account/profile':loginHere">
      <MediaImage class="portrait" :src="profile.data.value?.avatar || defaultAvatar"/>
      <strong>{{ session.tokens.user ? profile.data.value?.nickname || '个人资料' : '登录账号' }}</strong>
      <span class="chevron" aria-hidden="true"><UiIcon name="ui-next" :size="16"/></span>
    </RouterLink>
    <button v-if="profile.data.value?.id" class="uid" @click="copyUid" aria-label="复制 UID">UID: {{ profile.data.value.id }} <UiIcon name="svc-copy" :size="14"/></button>
    <div v-if="allowedPlayer || (member.data.value?.enabled && member.data.value.tier?.name)" class="identities">
      <RouterLink v-if="allowedPlayer" class="identity-pill player-pill" to="/work/player"><UiIcon name="ui-badge-check" :size="14"/><span>{{ playerOnly() && playerProfile.data.value?.nickname ? playerProfile.data.value.nickname+' · 认证打手' : '认证打手' }}</span></RouterLink>
      <RouterLink v-if="member.data.value?.enabled && member.data.value.tier?.name" class="identity-pill member-pill" to="/account/membership"><UiIcon name="svc-member" :size="14"/><span>{{ member.data.value.tier.name }}</span></RouterLink>
    </div>
    <small v-if="copied" role="status">{{copied}}</small>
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
    <RouterLink v-for="tab in orderShortcuts" :key="tab.key" :to="gated('/orders?tab='+tab.key)"><UiIcon :name="shortcutIcons[tab.key]" :size="28"/>{{ tab.label }}</RouterLink>
  </nav>
  <SettingsGroup title="我的服务" quiet class="account-services">
    <SettingsRow v-for="item in accountLinks" :key="item.to" :icon="item.icon" :label="item.label" :to="gated(item.to)"/>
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
  display: grid; grid-template-columns: 64px minmax(0,1fr) auto; column-gap: var(--ui-space-3);
  padding: var(--ui-space-2) var(--ui-space-1) var(--ui-space-1); align-items: center;
}
.profile {
  grid-area: 1 / 1 / 3 / -1; display: grid; grid-template-columns: 64px minmax(0,1fr) auto; grid-template-rows: 1fr 1fr; column-gap: inherit;
  align-items: center; min-height: 68px;
}
@supports (grid-template-rows: subgrid) { .profile { grid-template-columns: subgrid; grid-template-rows: subgrid; } }
.portrait { grid-area: 1 / 1 / 3 / 2; width: 64px; aspect-ratio: 1; border-radius: 50%; }
.profile strong { grid-area: 1 / 2 / 3 / 3; font-size: 1.1875rem; font-weight: 700; line-height: 1.3; overflow-wrap: anywhere; }
.account-head:has(.uid) .profile strong { grid-row: 1; align-self: end; }
.chevron { grid-area: 1 / 3 / 3 / 4; display: inline-flex; color: var(--muted); opacity: .65; }
.uid {
  position: relative; grid-area: 2 / 2; justify-self: start; align-self: start;
  display: inline-flex; align-items: center; gap: var(--ui-space-1); min-height: var(--ui-touch); max-width: 100%;
  padding: 0; border: 0; background: none; color: var(--muted); font-size: .8125rem; overflow-wrap: anywhere;
}
.account-head small { grid-column: 2 / -1; color: var(--muted); }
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
.identities { grid-column: 2 / -1; display: flex; flex-wrap: wrap; gap: 6px; padding-block-start: 4px; }
.identity-pill {
  display: inline-flex; align-items: center; gap: 5px; min-height: 28px; padding: 4px 10px;
  border-radius: var(--ui-radius-pill); font-size: .75rem; font-weight: 600; overflow-wrap: anywhere;
}
.player-pill { background: var(--accent); color: var(--on-accent); }
.member-pill { background: var(--ui-subtle); color: var(--text); }
.player-studio { display: grid; gap: var(--ui-space-2); padding: var(--ui-space-3) var(--ui-space-4); border-radius: var(--ui-radius-lg); }
.studio-link { display: grid; grid-template-columns: auto minmax(0,1fr) auto; align-items: center; gap: var(--ui-space-3); min-height: 52px; }
.studio-icon { display: grid; place-items: center; width: 44px; height: 44px; border-radius: 14px; background: var(--ui-subtle); color: var(--text); }
.studio-copy { display: grid; gap: 2px; min-width: 0; }
.studio-copy strong { display: inline-flex; align-items: center; gap: 6px; font-size: 1rem; font-weight: 650; }
.studio-tag { padding: 1px 7px; border-radius: var(--ui-radius-pill); background: var(--accent); color: var(--on-accent); font-size: .6875rem; font-weight: 600; }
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
