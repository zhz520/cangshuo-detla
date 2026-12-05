<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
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
import ProductCart from '../catalog/ProductCart.vue'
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
    <div class="account-header-tools">
      <ProductCart header-action :checkout-enabled="site?.order_purchase_enabled !== 'false'" />
      <RouterLink class="header-action badge-anchor" aria-label="设置" :aria-description="badges.system?'有未读通知':undefined" to="/account/services"><UiIcon name="header-settings"/><i v-if="badges.system" class="badge-indicator" aria-hidden="true"/></RouterLink>
    </div>
  </Teleport>
  <div class="account-page">
  <section class="card account-head account-tier-tone" :data-tier-tone="details?.tone" aria-label="账号">
    <AvatarImage class="portrait account-tier-avatar" :src="profile.data.value?.avatar || playerProfile.data.value?.avatar" eager/>
    <div class="profile-copy">
      <div class="profile-name">
        <RouterLink class="profile-link" :to="session.tokens.user?'/account/home':loginHere">
          {{ session.tokens.user ? profile.data.value?.nickname || '个人主页' : '登录账号' }}
        </RouterLink>
        <VerifiedPlayerBadge v-if="allowedPlayer && session.tokens.user"/>
        <MembershipBadge v-if="details" class="account-tier-name" :tier="details.tier" show-name/>
      </div>
      <div v-if="profile.data.value?.id != null || (allowedPlayer && playerOnly())" class="profile-meta">
        <AccountUid v-if="profile.data.value?.id != null" :id="profile.data.value.uid ?? profile.data.value.id"/>
        <span v-if="allowedPlayer && playerOnly()">{{ playerProfile.data.value?.nickname || '打手' }}<VerifiedPlayerBadge/>
        </span>
      </div>
    </div>
    <UiIcon class="chevron" name="ui-next" :size="16"/>
  </section>
  <section class="member-spotlight account-tier-tone" :data-tier-tone="details?.tone" aria-label="会员等级">
    <RouterLink class="member-spotlight-main" :to="session.tokens.user ? '/account/membership' : loginHere">
      <div class="spotlight-top">
        <span class="spotlight-kicker">会员等级</span>
        <span v-if="details?.discount" class="spotlight-chip">{{ details.discount }}</span>
      </div>
      <div class="spotlight-title">
        <strong>{{ session.tokens.user ? (details?.tier.name || '普通会员') : '登录查看会员等级' }}</strong>
        <UiIcon name="ui-next" :size="16" class="spotlight-arrow" />
      </div>
      <p class="spotlight-sub">
        <template v-if="!session.tokens.user">解锁会员折扣、充值加赠与专属权益</template>
        <template v-else-if="details?.nextTier && details.remaining != null">再消费 ¥{{ details.remaining }} 升级 {{ details.nextTier.name }}</template>
        <template v-else-if="details?.tier">已享当前等级专属权益 · 点击查看详情与充值</template>
        <template v-else>查看会员成长权益与余额充值</template>
      </p>
      <div v-if="session.tokens.user && details?.progress != null && details.nextTier" class="spotlight-progress" aria-hidden="true">
        <span :style="{ width: Math.max(6, Math.min(100, details.progress)) + '%' }" />
      </div>
    </RouterLink>
    <div class="spotlight-foot">
      <RouterLink class="spotlight-balance" :to="gated('/wallet')">
        <span>可用余额</span>
        <strong>{{ accountAmount() }}</strong>
      </RouterLink>
      <RouterLink class="spotlight-cta" :to="session.tokens.user ? '/account/membership' : loginHere">
        {{ session.tokens.user ? '等级与充值' : '去登录' }}
      </RouterLink>
    </div>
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
        <strong>打手工作台</strong>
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
    <SettingsRow icon="svc-wallet" label="钱包与流水" :to="gated('/wallet')"/>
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
.account-header-tools { display: inline-flex; align-items: center; gap: 4px; }
.account-page { display:grid; gap:var(--ui-space-4); min-width:0; }
.account-head {
  position:relative; isolation:isolate; display:grid; grid-template-columns:auto minmax(0,1fr) auto;
  align-items:center; gap:var(--ui-space-3); padding:var(--ui-space-4);
  border: 1px solid color-mix(in srgb, var(--line) 75%, transparent);
}
.portrait { width:clamp(48px,13vw,56px); aspect-ratio:1; border-radius:50%; }
.profile-copy { min-inline-size:0; }
.profile-name, .profile-meta { display:flex; align-items:center; flex-wrap:wrap; column-gap:var(--ui-space-2); }
.profile-link { font-size:1.125rem; font-weight:700; line-height:1.3; overflow-wrap:anywhere; min-inline-size:0; }
.profile-link::after { content:""; position:absolute; inset:0; border-radius:var(--ui-radius-lg); }
.profile-link:focus-visible::after { outline:2px solid var(--focus); outline-offset:2px; border-radius:var(--ui-radius-lg); }
.profile-meta { color:var(--muted); font-size:var(--ui-font-caption); margin-top: 2px; }
.profile-meta :deep(.uid-control) { position:relative; }
.chevron { color:var(--muted); }
.identity-prompt { display: flex; align-items: center; gap: 10px; padding: var(--ui-space-3) var(--ui-space-4); border-radius: var(--ui-radius-lg); font-size: .875rem; font-weight: 550; color: var(--text); }
.identity-prompt > span { flex: 1; }
.identity-prompt .prompt-next { color: var(--muted); opacity: .7; }
.member-spotlight {
  position: relative;
  overflow: hidden;
  display: grid;
  gap: 12px;
  padding: 16px 18px 14px;
  border-radius: var(--ui-radius-lg);
  background: linear-gradient(135deg, var(--surface) 0%, color-mix(in srgb, var(--accent) 7%, var(--surface)) 100%);
  border: 1px solid color-mix(in srgb, var(--accent) 18%, var(--line));
  box-shadow: var(--theme-elevation, 0 6px 20px rgb(0 0 0 / .04));
  color: var(--text);
}
.member-spotlight::after {
  content: "";
  position: absolute;
  right: -36px;
  top: -36px;
  width: 132px;
  height: 132px;
  border-radius: 50%;
  background: radial-gradient(circle, color-mix(in srgb, var(--accent) 14%, transparent), transparent 68%);
  pointer-events: none;
}
.member-spotlight-main {
  position: relative;
  z-index: 1;
  display: grid;
  gap: 5px;
  color: inherit;
}
.spotlight-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.spotlight-kicker {
  font-size: .75rem;
  font-weight: 600;
  color: var(--muted);
  letter-spacing: .02em;
}
.spotlight-chip {
  padding: 2px 9px;
  border-radius: var(--ui-radius-pill);
  font-size: .72rem;
  font-weight: 700;
  background: color-mix(in srgb, var(--accent) 12%, transparent);
  color: var(--accent);
}
.spotlight-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.spotlight-title strong {
  font-size: 1.25rem;
  font-weight: 800;
  line-height: 1.2;
  letter-spacing: -.015em;
}
.spotlight-arrow { color: var(--muted); flex: none; }
.spotlight-sub {
  margin: 0;
  font-size: .8rem;
  color: var(--muted);
  line-height: 1.4;
}
.spotlight-progress {
  margin-top: 4px;
  height: 5px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--line) 85%, transparent);
  overflow: hidden;
}
.spotlight-progress span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
}
.spotlight-foot {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 10px;
  border-top: 1px solid color-mix(in srgb, var(--line) 75%, transparent);
}
.spotlight-balance {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
  color: var(--text);
}
.spotlight-balance span { font-size: .78rem; color: var(--muted); }
.spotlight-balance strong {
  font-size: 1.05rem;
  font-weight: 750;
  font-variant-numeric: tabular-nums;
}
.spotlight-cta {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 34px;
  padding: 0 14px;
  border-radius: var(--ui-radius-pill);
  background: var(--accent);
  color: var(--on-accent);
  font-size: .8rem;
  font-weight: 650;
}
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
