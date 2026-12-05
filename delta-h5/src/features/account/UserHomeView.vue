<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { safeReturn } from '../../app/legacy'
import { useSession } from '../../integrations/session'
import AccessEntry from '../../shared/AccessEntry.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import { useScopedResource } from '../../shared/useScopedResource'
import { membership, playerApplication } from './accountSummary'
import { getProfile, getPublicUserHome } from './api'
import AccountMembershipCard from './AccountMembershipCard.vue'
import AccountUid from './AccountUid.vue'
import HomeActivity from './HomeActivity.vue'
import HomePlayerCard from './HomePlayerCard.vue'
import { membershipPresentation, membershipTone } from './membershipPresentation'

const session=useSession(), route=useRoute()
const privateRoute=computed(()=>route.name==='account-home')
function validId(value:unknown) {
  return (typeof value==='string' || Number.isSafeInteger(value)) && /^[1-9][0-9]{0,18}$/.test(String(value)) ? String(value) : ''
}
const routeId=computed(()=>route.name==='public-user-home' ? validId(route.params.id) : '')
const token=()=>privateRoute.value || routeId.value ? session.tokens.user : ''
const profile=useScopedResource(token,signal=>getProfile(token(),signal))
const ownerId=computed(()=>validId(profile.data.value?.uid ?? profile.data.value?.id))
const publicId=computed(()=>privateRoute.value ? ownerId.value : routeId.value)
const publicHome=useScopedResource(publicId,async signal=>{
  const id=publicId.value
  const home=await getPublicUserHome(id,signal)
  if(String(home?.id)!==id)throw new Error('用户主页不存在')
  return home
})
const home=publicHome.data
const owner=computed(()=>Boolean(token() && ownerId.value && (privateRoute.value || ownerId.value===String(home.value?.id))))
const preview=ref(false)
watch([publicId,token,privateRoute],()=>{preview.value=false},{flush:'sync'})
const managing=computed(()=>owner.value && !preview.value)
// 公开主页只展示公开投影；本人开启管理视图时才读取申请状态和会员详情。
const ownerToken=()=>managing.value ? token() : ''
const player=useScopedResource(ownerToken,signal=>playerApplication(ownerToken(),signal))
const member=useScopedResource(ownerToken,signal=>membership(ownerToken(),signal))
const details=computed(()=>member.data.value && membershipPresentation(member.data.value))
const identity=computed(()=>managing.value && privateRoute.value ? profile.data.value : home.value)
const tier=computed(()=>(managing.value ? details.value?.tier : undefined) ?? home.value?.membership)
const tone=computed(()=>tier.value?.name ? membershipTone(tier.value.rank) : undefined)
</script>
<template>
  <AccessEntry v-if="privateRoute && !session.tokens.user" :to="{name:'login',query:{redirect:safeReturn(route.fullPath)}}">登录后查看个人主页</AccessEntry>
  <div v-else class="account-home">
    <LoadFeedback v-if="privateRoute" :pending="profile.pending.value" :error="profile.error.value" @retry="profile.reload"/>
    <LoadFeedback :pending="publicHome.pending.value && !identity" :error="!privateRoute && !routeId ? '用户不存在或已不可用' : publicHome.error.value" @retry="publicHome.reload"/>
    <button v-if="owner" class="preview" type="button" role="switch" :aria-checked="preview" @click="preview=!preview">
      访客视角预览<span class="switch-track" aria-hidden="true"></span>
    </button>
    <section v-if="identity" class="card identity account-tier-tone" :data-tier-tone="tone" aria-label="账号身份">
      <div class="cover" aria-hidden="true"></div>
      <div class="identity-body">
        <div class="portrait-row">
          <AvatarImage class="avatar account-tier-avatar" :src="identity.avatar" eager/>
          <RouterLink v-if="managing" class="button edit" to="/account/profile">编辑资料</RouterLink>
        </div>
        <div class="name-line">
          <h2>{{ identity.nickname || (managing ? '我的账号' : '用户') }}</h2>
          <VerifiedPlayerBadge v-if="home?.verifiedPlayer === true"/>
          <MembershipBadge v-if="tier?.name" :tier="tier" class="account-tier-name" show-name/>
        </div>
        <p v-if="identity.bio" class="bio">{{ identity.bio }}</p>
        <div class="meta">
          <AccountUid v-if="publicId" :id="publicId"/>
          <time v-if="home?.joinedAt" :datetime="home.joinedAt">{{ home.joinedAt }} 加入</time>
        </div>
        <dl v-if="home" class="stats">
          <div><dt>公开评价</dt><dd>{{ home.showReviews ? home.reviewCount ?? '—' : '未公开' }}</dd></div>
          <div><dt>关注打手</dt><dd>{{ home.showFollows ? home.followingCount ?? '—' : '未公开' }}</dd></div>
          <div><dt>陪伴天数</dt><dd>{{ home.companionDays ?? '—' }}</dd></div>
        </dl>
      </div>
    </section>
    <section v-if="home?.playerCard || (managing && player.data.value?.registered && player.data.value.status==='ACTIVE')" class="card player-card" aria-label="打手名片">
      <header><h2>{{ managing ? '我的打手名片' : 'TA 的打手名片' }}</h2>
        <RouterLink v-if="managing && player.data.value?.registered && player.data.value.status==='ACTIVE'" to="/work/player">打手工作台 ›</RouterLink>
      </header>
      <HomePlayerCard v-if="home?.playerCard" :player="home.playerCard"/>
    </section>
    <template v-if="managing">
      <LoadFeedback v-if="player.error.value" :error="player.error.value" @retry="player.reload"/>
      <LoadFeedback :pending="member.pending.value" :error="member.error.value" @retry="member.reload"/>
      <AccountMembershipCard v-if="member.data.value" :enabled="member.data.value.enabled" :details="details"/>
    </template>
    <HomeActivity v-if="home" :key="String(home.id)" :id="String(home.id)" :owner="managing"
      :show-reviews="home.showReviews===true" :show-follows="home.showFollows===true"/>
  </div>
</template>
<style scoped>
.account-home { min-width:0; display:grid; gap:var(--ui-space-3); }
.preview { justify-self:end; display:inline-flex; gap:8px; align-items:center; min-height:44px; padding:0 4px; border:0; background:none; color:var(--text); font-size:.875rem; }
.switch-track { display:flex; width:34px; height:20px; padding:2px; align-items:center; border:1px solid var(--muted); border-radius:20px; }
.switch-track::after { content:""; width:14px; height:14px; border-radius:50%; background:var(--muted); }
.preview[aria-checked="true"] .switch-track { background:var(--accent); border-color:var(--accent); justify-content:end; }
.preview[aria-checked="true"] .switch-track::after { background:var(--on-accent); }
.identity { padding:0; overflow:hidden; min-width:0; }
.cover { position:relative; height:64px; background-color:var(--ui-subtle);
  background-image:repeating-linear-gradient(128deg,transparent 0 24px,color-mix(in srgb,var(--tier-glint) 24%,transparent) 25px,transparent 26px 48px),
    linear-gradient(112deg,color-mix(in srgb,var(--tier-accent) 45%,var(--surface)),color-mix(in srgb,var(--tier-glint) 55%,var(--surface))); }
.identity[data-tier-tone="6"] .cover { background-color:#252329; background-image:linear-gradient(120deg,#262329,#3c3631 57%,#a48b50); }
.identity[data-tier-tone="7"] .cover { background-image:linear-gradient(118deg,#98392f,#e38557 64%,#fecb71); }
.identity[data-tier-tone="8"] .cover { background-image:linear-gradient(120deg,#8e82c3,#b6a2ce 37%,#b7e6e1 72%,#d4b4d6); }
@media (prefers-reduced-motion:no-preference) {
  .identity:is([data-tier-tone="6"],[data-tier-tone="7"],[data-tier-tone="8"]) .cover::after {
    content:""; position:absolute; inset:0; background:linear-gradient(110deg,transparent 35%,rgb(255 255 255 /.3),transparent 65%);
    animation:cover-sweep 1.4s ease-out both;
  }
  @keyframes cover-sweep { from { transform:translateX(-100%); } to { transform:translateX(100%); } }
}
.identity-body { position:relative; padding:0 var(--ui-space-4) var(--ui-space-4); }
.portrait-row,.player-card header,.meta,.name-line { display:flex; flex-wrap:wrap; align-items:center; gap:4px 12px; }
.portrait-row { justify-content:space-between; align-items:end; }
.avatar { width:64px; height:64px; margin-top:-26px; border-radius:50%; background:var(--surface); }
.edit { min-height:44px; margin-top:4px; font-size:.875rem; }
.name-line { margin-top:10px; }
.name-line h2,.player-card h2 { margin:0; color:var(--text); overflow-wrap:anywhere; }
.name-line h2 { font-size:var(--ui-font-page); }
.bio { margin:6px 0 0; white-space:pre-line; color:var(--text); font-size:.9375rem; overflow-wrap:anywhere; }
.meta { color:var(--muted); font-size:var(--ui-font-caption); }
.stats { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); padding-top:12px; border-top:1px solid var(--line); margin:0; text-align:center; }
.stats div { display:flex; flex-direction:column-reverse; gap:2px; min-width:0; }
.stats dt { color:var(--muted); font-size:.8125rem; }
.stats dd { margin:0; font-size:1rem; font-weight:700; font-variant-numeric:tabular-nums; overflow-wrap:anywhere; }
.player-card header { justify-content:space-between; }
.player-card h2 { font-size:var(--ui-font-section); }
.player-card header a { display:inline-flex; min-height:44px; align-items:center; font-size:.875rem; }
</style>
