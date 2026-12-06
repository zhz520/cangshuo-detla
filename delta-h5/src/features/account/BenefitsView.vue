<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import UiIcon from '../../shared/UiIcon.vue'
import { computed,defineAsyncComponent,ref } from 'vue'
import { useRoute } from 'vue-router'
import { usePullRefresh } from '../../shared/usePullRefresh'
import type { CarouselCardItem } from '../../../../contracts/neon-card-carousel'
import { useSession } from '../../integrations/session'
import { useStorefrontSite } from '../../app/site'
import { positiveId,request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { membershipTone } from './membershipTone'
import './membershipTheme.css'
type Money=string|number
import { membership, type MembershipTier } from './accountSummary'
type Coupon={id:number|string;name:string;status?:string;type?:string;coupon_value?:Money;couponValue?:Money;min_spend?:Money;valid_days?:number;per_user_limit?:number;expires_at?:string}
type Invite={enabled?:boolean;code?:string;invitedCount?:number;rewardTotal?:Money;relations?:{id?:number|string;nickname?:string;status:string;created_at?:string}[]}
const route=useRoute(),session=useSession(),{data:site}=useStorefrontSite(),name=String(route.name)
const mode=name==='member'?'member':name==='coupons'?'coupons':'invite'
const {data,pending,error,reload}=useScopedResource(()=>route.name===name?session.tokens.user:'',async signal=>{
  const args={role:'user' as const,token:session.tokens.user,signal}
  if(mode==='member')return {member:await membership(session.tokens.user,signal)}
  if(mode==='invite')return {invite:await request<Invite>('/user/invites',args)}
  const [available,mine]=await Promise.all([request<Coupon[]>('/user/coupons/available',args),request<Coupon[]>('/user/coupons/mine',args)])
  return {available,mine}
})
const LivingPostersCarousel = defineAsyncComponent(() => import('./LivingPostersCarousel.vue'))
const NeonCardCarousel = defineAsyncComponent(() => import('../wallet/NeonCardCarousel.vue'))
const tab=ref<'available'|'mine'>('available'),code=ref(''),busy=ref(false),issue=ref(''),notice=ref('')
const highlightedCoupon=ref('')
usePullRefresh(reload)
const couponCards = computed<CarouselCardItem[]>(() => (data.value?.[tab.value] ?? []).slice(0, 6).map(item => ({
  id: String(item.id),
  label: item.name || '优惠券',
  valueText: item.type === 'DISCOUNT'
    ? (Number(item.coupon_value ?? item.couponValue ?? 1) * 10).toFixed(1) + ' 折'
    : '¥' + (item.coupon_value ?? item.couponValue ?? '0'),
  extraText: item.min_spend != null ? `满 ¥${money(item.min_spend)} 可用` : undefined,
  tier: item.type === 'DISCOUNT' ? 'premium' : 'plus',
})))
const inviteLink=computed(()=>data.value?.invite?.code ? new URL('/?invite='+encodeURIComponent(data.value.invite.code),location.origin).href : '')
function money(value:unknown){return Number.isFinite(Number(value))&&value!=null?Number(value).toFixed(2):'—'}
const membershipProgress=computed(()=>{
  const member=data.value?.member
  const start=Number(member?.tier?.minSpend??0),target=Number(member?.nextThreshold),spend=Number(member?.netSpend??0)
  return !Number.isFinite(target)||target<=start?undefined:Math.min(100,Math.max(0,(spend-start)/(target-start)*100))
})
const discount=computed(()=>Number(data.value?.member?.tier?.discountRate??1))
const remaining=computed(()=>Math.max(0,Number(data.value?.member?.nextThreshold??0)-Number(data.value?.member?.netSpend??0)).toFixed(2))
const tierLadder=computed<MembershipTier[]>(()=>{
  const member=data.value?.member
  if(!member?.enabled)return []
  if(Array.isArray(member.tiers)&&member.tiers.length)return member.tiers
  return [member.tier,member.nextTier].filter((item):item is MembershipTier=>Boolean(item&&item.name))
})
const currentRank=computed(()=>Number(data.value?.member?.tier?.rank??0))
const discountPercentText=computed(()=>discount.value<1?((1-discount.value)*100).toFixed(0)+'% 立减':'尊享会员')
const memberPerks=computed(()=>[
  { icon:'svc-tag', title:'下单专享折扣', desc: discount.value<1 ? `全场下单自动享 ${(discount.value*10).toFixed(1)} 折优惠` : '累计消费升级即可解锁全站折扣' },
  { icon:'menu-member', title:'专属身份铭牌', desc: `${data.value?.member?.tier?.name||'当前等级'}徽章在订单与个人主页尊享展示` },
  { icon:'menu-wallet', title:'阶梯充赠礼遇', desc: '充值中心多档尊享充赠，畅玩更省心' },
  { icon:'header-headset', title:'优先服务响应', desc: '专属客服通道与高优先级订单保障' }
])
const couponStates:Record<string,string>={AVAILABLE:'可使用',LOCKED:'待支付',USED:'已使用',EXPIRED:'已过期'}
const invitationStates:Record<string,string>={PENDING:'等待首单',REWARDED:'奖励已发放',REFUNDED:'奖励已冲正'}
async function copy(){
  if(!inviteLink.value)return
  try {await navigator.clipboard.writeText(inviteLink.value);notice.value='邀请链接已复制'}
  catch {issue.value='无法自动复制，请长按链接复制'}
}
async function mutate(path:string,body:object={},message:string){
  const token=session.tokens.user
  if(!token||busy.value||pending.value)return
  busy.value=true;issue.value='';notice.value=''
  try{await request(path,{method:'POST',role:'user',token,body});if(token===session.tokens.user){code.value='';notice.value=message;await reload()}}
  catch(err){if(token===session.tokens.user)issue.value=err instanceof Error?err.message:'结果未确认'}
  finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" :to="{name:'login',query:{redirect:route.path}}">登录后查看</AccessEntry>
  <LoadFeedback v-else :pending="pending&&!data" :error="error" @retry="reload" />
  <template v-if="data?.member">
    <LivingPostersCarousel
      v-if="data.member.enabled"
      :tier-name="data.member.tier?.name || '普通会员'"
      :next-tier-name="data.member.nextTier?.name"
      :discount-text="discount < 1 ? (discount*10).toFixed(1)+' 折' : '专属折扣'"
      cta-to="/wallet/recharge"
    />
    <section v-if="!data.member.enabled" class="card stack">
      <p>会员等级未启用</p>
    </section>
    <template v-else>
      <section class="member-hero-card account-tier-tone" :data-tier-tone="membershipTone(currentRank)">
        <div class="member-hero-top">
          <div class="member-hero-id">
            <MembershipBadge v-if="data.member.tier" :tier="data.member.tier" show-name />
            <h2 class="member-hero-title">{{ data.member.tier?.name || '普通会员' }}</h2>
          </div>
          <div class="member-discount-pill">
            <strong>{{ discount < 1 ? (discount*10).toFixed(1)+' 折' : '无折扣' }}</strong>
            <small>{{ discountPercentText }}</small>
          </div>
        </div>
        <div class="member-metrics">
          <div>
            <span>有效净消费</span>
            <strong>¥{{ money(data.member.netSpend) }}</strong>
          </div>
          <div>
            <span>当前折扣</span>
            <strong>{{ discount < 1 ? (discount*10).toFixed(1)+' 折' : '无折扣' }}</strong>
          </div>
        </div>
        <div class="member-progress-block">
          <template v-if="data.member.nextTier">
            <div class="heading">
              <span>下一等级 · {{ data.member.nextTier.name }}</span>
              <strong>再消费 ¥{{ remaining }} 升级</strong>
            </div>
            <progress v-if="membershipProgress!=null" :value="membershipProgress" max="100" aria-label="会员升级进度" />
          </template>
          <div v-else class="max-tier-bar">
            <span>已达最高等级 · 尊享全站礼遇</span>
            <RouterLink class="member-recharge-link" to="/wallet/recharge">去充值 ›</RouterLink>
          </div>
        </div>
      </section>

      <section class="card stack member-perks-card" aria-label="专属权益">
        <div class="heading"><h2>专属会员权益</h2><RouterLink class="muted-link" to="/wallet/recharge">前往充值 ›</RouterLink></div>
        <div class="perk-grid">
          <article v-for="perk in memberPerks" :key="perk.title" class="perk-item">
            <span class="perk-icon" aria-hidden="true"><UiIcon :name="perk.icon" :size="18"/></span>
            <strong>{{ perk.title }}</strong>
            <small>{{ perk.desc }}</small>
          </article>
        </div>
      </section>

      <section v-if="tierLadder.length" class="card stack member-ladder-card" aria-label="等级成长阶梯">
        <div class="heading"><h2>等级成长阶梯</h2><span class="muted">共 {{ tierLadder.length }} 个等级</span></div>
        <ol class="tier-ladder">
          <li v-for="tier in tierLadder" :key="tier.code || tier.name" class="tier-row"
            :class="{ current: Number(tier.rank) === currentRank, unlocked: Number(tier.rank) <= currentRank }">
            <div class="tier-row-main">
              <MembershipBadge :tier="tier" show-name />
              <small class="muted">满 ¥{{ money(tier.minSpend ?? 0) }} 解锁</small>
            </div>
            <div class="tier-row-right">
              <strong>{{ Number(tier.discountRate ?? 1) < 1 ? (Number(tier.discountRate)*10).toFixed(1)+' 折' : '标准价' }}</strong>
              <span class="tier-state">{{ Number(tier.rank) === currentRank ? '当前' : Number(tier.rank) < currentRank ? '已达成' : '待解锁' }}</span>
            </div>
          </li>
        </ol>
      </section>

      <section class="card stack member-rules-card">
        <h2>升级说明</h2>
        <p class="muted">有效净消费按已完成订单的实际消费累计，退款金额会自动扣除。达到门槛后等级与折扣实时生效，无需手动领取。</p>
      </section>
    </template>
  </template>
  <template v-if="data?.available">
    <NeonCardCarousel v-if="couponCards.length > 1" v-model="highlightedCoupon" :items="couponCards" />
    <nav class="choice-tabs" aria-label="优惠券"><button class="button" :aria-pressed="tab==='available'" :class="{primary:tab==='available'}" @click="tab='available'">可领取</button><button class="button" :aria-pressed="tab==='mine'" :class="{primary:tab==='mine'}" @click="tab='mine'">我的优惠券</button></nav>
    <p v-if="!data[tab]?.length" class="empty">{{ tab==='available' && site?.coupon_issue_enabled==='false' ? '优惠券领取暂未开启' : '暂无优惠券' }}</p>
    <article v-for="item in data[tab]" :key="item.id" class="card stack coupon">
      <div class="coupon-head"><h2>{{ item.name }}</h2><strong v-if="item.coupon_value!=null || item.couponValue!=null">{{ item.type==='DISCOUNT' ? (Number(item.coupon_value??item.couponValue)*10).toFixed(1)+' 折' : '立减 ¥'+(item.coupon_value??item.couponValue) }}</strong></div>
      <p v-if="item.min_spend!=null">满 ¥{{ money(item.min_spend) }} 可用</p><p v-if="item.expires_at" class="muted">{{ item.expires_at }} 到期</p>
      <p v-if="tab==='available' && (item.valid_days || item.per_user_limit)" class="coupon-terms muted">
        <span v-if="item.valid_days">领取后 {{ item.valid_days }} 天有效</span><span v-if="item.per_user_limit">每人限领 {{ item.per_user_limit }} 张</span>
      </p>
      <button v-if="tab==='available'" class="button" :disabled="busy||pending" @click="mutate('/user/coupons/'+positiveId(item.id)+'/claim',{},'已领取优惠券')">领取</button>
      <p v-else-if="item.status">{{ couponStates[item.status] || item.status }}</p>
    </article>
  </template>
  <template v-if="data?.invite">
    <section v-if="data.invite.enabled===false" class="card stack">
      <p>邀请奖励活动暂未开启，历史邀请记录仍可查看。</p>
      <div class="heading"><span>已邀请 {{ data.invite.invitedCount ?? 0 }} 人</span><strong>累计奖励 ¥{{ money(data.invite.rewardTotal ?? 0) }}</strong></div>
    </section>
    <template v-else>
      <section v-if="inviteLink" class="card stack">
        <div class="member-banner"><h2>我的邀请码</h2><strong>{{ data.invite.code }}</strong></div>
        <div class="heading"><span>已邀请 {{ data.invite.invitedCount ?? 0 }} 人</span><strong>累计奖励 ¥{{ money(data.invite.rewardTotal ?? 0) }}</strong></div>
        <input :value="inviteLink" readonly aria-label="邀请链接">
        <button class="button" @click="copy">复制邀请链接</button>
      </section>
      <form class="card stack" @submit.prevent="mutate('/user/invites/bind',{code:code.toUpperCase()},'已绑定邀请码')">
        <label class="control">填写邀请码<input v-model.trim="code" maxlength="8" required :disabled="busy"></label>
        <button class="button" :disabled="busy||pending||!/^[A-Z2-9]{8}$/i.test(code)">绑定邀请码</button>
      </form>
    </template>
    <section v-if="data.invite.relations?.length" class="card stack" aria-label="邀请记录">
      <h2>邀请记录</h2>
      <article v-for="(row,index) in data.invite.relations" :key="row.id ?? index" class="heading">
        <span>{{ invitationStates[row.status] || row.status }}</span><time v-if="row.created_at" class="muted">{{ row.created_at.slice(0,10) }}</time>
      </article>
    </section>
  </template>
  <p v-if="issue" role="alert">{{ issue }}</p><p v-if="notice" role="status">{{ notice }}</p>
</template>

<style scoped>
.member-banner { padding-block-end: var(--ui-space-2); }
.member-banner strong { display: block; margin-block-start: var(--ui-space-1); font-size: 1.625rem; letter-spacing: .05em; overflow-wrap: anywhere; }
.member-hero-card {
  position: relative; overflow: hidden; display: grid; gap: 14px; padding: 18px;
  border-radius: var(--ui-radius-lg); color: var(--text);
  background: linear-gradient(145deg, var(--surface) 0%, color-mix(in srgb, var(--tier-accent, var(--accent)) 14%, var(--surface)) 100%);
  border: 1px solid color-mix(in srgb, var(--tier-accent, var(--accent)) 28%, var(--line));
  box-shadow: var(--theme-elevation, 0 10px 26px rgb(0 0 0 / .06));
}
.member-hero-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
.member-hero-id { display: grid; gap: 6px; min-width: 0; }
.member-hero-title { font-size: 1.25rem; font-weight: 800; letter-spacing: -.02em; }
.member-discount-pill {
  display: grid; justify-items: end; padding: 6px 12px; border-radius: 14px;
  background: color-mix(in srgb, var(--tier-accent, var(--accent)) 14%, var(--surface));
  border: 1px solid color-mix(in srgb, var(--tier-accent, var(--accent)) 26%, transparent);
}
.member-discount-pill strong { font-size: 1.05rem; font-weight: 800; font-variant-numeric: tabular-nums; }
.member-discount-pill small { font-size: .7rem; color: var(--muted); }
.member-metrics { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; padding-block: 10px; border-block: 1px solid color-mix(in srgb, var(--line) 72%, transparent); }
.member-metrics > div { display: grid; gap: 3px; }
.member-metrics span { font-size: .75rem; color: var(--muted); }
.member-metrics strong { font-size: 1.05rem; font-weight: 750; font-variant-numeric: tabular-nums; }
.member-progress-block { display: grid; gap: 8px; font-size: .84rem; }
.max-tier-bar { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: .84rem; font-weight: 600; }
.member-recharge-link, .muted-link { font-size: .82rem; font-weight: 650; color: var(--accent); white-space: nowrap; }
.perk-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.perk-item {
  display: grid; gap: 5px; padding: 12px; border-radius: 14px;
  background: color-mix(in srgb, var(--accent) 3%, var(--surface));
  border: 1px solid color-mix(in srgb, var(--line) 82%, transparent);
}
.perk-icon { display: inline-grid; place-items: center; width: 32px; height: 32px; border-radius: 10px; color: var(--accent); background: color-mix(in srgb, var(--accent) 9%, transparent); }
.perk-item strong { font-size: .86rem; font-weight: 700; }
.perk-item small { font-size: .75rem; color: var(--muted); line-height: 1.45; }
.tier-ladder { list-style: none; margin: 0; padding: 0; display: grid; gap: 8px; }
.tier-row {
  display: flex; align-items: center; justify-content: space-between; gap: 10px;
  padding: 11px 12px; border-radius: 14px; border: 1px solid color-mix(in srgb, var(--line) 80%, transparent);
  background: var(--surface);
}
.tier-row.current {
  border-color: color-mix(in srgb, var(--accent) 44%, var(--line));
  background: color-mix(in srgb, var(--accent) 5%, var(--surface));
  box-shadow: 0 4px 14px rgb(0 0 0 / .04);
}
.tier-row-main { display: grid; gap: 4px; min-width: 0; }
.tier-row-right { display: grid; justify-items: end; gap: 2px; flex: none; }
.tier-row-right strong { font-size: .92rem; font-variant-numeric: tabular-nums; }
.tier-state { font-size: .72rem; color: var(--muted); font-weight: 600; }
.tier-row.current .tier-state { color: var(--accent); }
progress { width: 100%; height: var(--ui-space-2); accent-color: var(--accent); border-radius: var(--ui-radius-pill); }
.coupon-terms { display:flex; flex-wrap:wrap; gap:var(--ui-space-2); }
.heading { flex-wrap: wrap; }
.coupon-head { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: var(--ui-space-2); padding-block-end: var(--ui-space-2); overflow-wrap: anywhere; }
.coupon-head strong { font-variant-numeric: tabular-nums; }
</style>
<style scoped src="./choice-tabs.css"></style>
