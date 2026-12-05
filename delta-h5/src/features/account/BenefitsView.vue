<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,defineAsyncComponent,ref } from 'vue'
import { useRoute } from 'vue-router'
import { usePullRefresh } from '../../shared/usePullRefresh'
import type { CarouselCardItem } from '../../../../contracts/neon-card-carousel'
import { useSession } from '../../integrations/session'
import { useStorefrontSite } from '../../app/site'
import { positiveId,request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
type Money=string|number
import { membership } from './accountSummary'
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
    <section class="card stack">
      <p v-if="!data.member.enabled">会员等级未启用</p>
      <template v-else>
        <div class="member-banner">
          <h2>{{ data.member.tier?.name || '普通会员' }}</h2><p>有效净消费 ¥{{ money(data.member.netSpend) }}</p>
        </div>
        <div class="heading"><span>当前折扣</span><strong>{{ discount < 1 ? (discount*10).toFixed(1)+' 折' : '无折扣' }}</strong></div>
        <template v-if="data.member.nextTier">
          <div class="heading"><span>下一等级</span><strong>{{ data.member.nextTier.name }}</strong></div>
          <progress v-if="membershipProgress!=null" :value="membershipProgress" max="100" aria-label="会员升级进度" />
          <p>再消费 ¥{{ remaining }} 升级</p>
        </template>
        <p v-else>已达最高等级</p>
      </template>
    </section>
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
progress { width: 100%; height: var(--ui-space-2); accent-color: var(--accent); border-radius: var(--ui-radius-pill); }
.coupon-terms { display:flex; flex-wrap:wrap; gap:var(--ui-space-2); }
.heading { flex-wrap: wrap; }
.coupon-head { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: var(--ui-space-2); padding-block-end: var(--ui-space-2); overflow-wrap: anywhere; }
.coupon-head strong { font-variant-numeric: tabular-nums; }
</style>
<style scoped src="./choice-tabs.css"></style>
