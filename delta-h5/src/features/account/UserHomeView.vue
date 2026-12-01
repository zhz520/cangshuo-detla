<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { safeReturn } from '../../app/legacy'
import { useSession } from '../../integrations/session'
import AccessEntry from '../../shared/AccessEntry.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import UiIcon from '../../shared/UiIcon.vue'
import { useScopedResource } from '../../shared/useScopedResource'
import { membership, playerApplication } from './accountSummary'
import { getProfile, getPublicUserHome } from './api'
import AccountMembershipCard from './AccountMembershipCard.vue'
import AccountUid from './AccountUid.vue'
import { membershipPresentation, membershipTone } from './membershipPresentation'
import './membershipTheme.css'

const session = useSession(), route = useRoute()
const privateRoute = computed(() => route.name === 'account-home')
const publicId = computed(() => {
  const id = route.params.id
  return route.name === 'public-user-home' && typeof id === 'string' && /^[1-9][0-9]{0,18}$/.test(id) ? id : ''
})
const token = () => privateRoute.value || publicId.value ? session.tokens.user : ''
const profile = useScopedResource(token, signal => getProfile(token(), signal))
const publicHome = useScopedResource(publicId, async signal => {
  const id = publicId.value
  const response = await getPublicUserHome(id, signal)
  if (String(response?.id) !== id) throw new Error('用户主页不存在')
  return response
})
const ownerId = computed(() => {
  const id = profile.data.value?.uid ?? profile.data.value?.id
  return typeof id === 'string' || Number.isSafeInteger(id) ? String(id) : ''
})
const isOwner = computed(() => Boolean(token()) && (privateRoute.value ||
  (Boolean(publicHome.data.value) && ownerId.value === publicId.value)))
const ownerToken = () => isOwner.value ? token() : ''
const player = useScopedResource(ownerToken, signal => playerApplication(ownerToken(), signal))
const member = useScopedResource(ownerToken, signal => membership(ownerToken(), signal))
const details = computed(() => member.data.value && membershipPresentation(member.data.value))
const identity = computed(() => privateRoute.value ? profile.data.value : publicHome.data.value)
const displayId = computed(() => (privateRoute.value ? ownerId.value : identity.value?.id) || undefined)
const tier = computed(() => (isOwner.value ? details.value?.tier : undefined) ??
  (privateRoute.value ? undefined : publicHome.data.value?.membership))
const tone = computed(() => tier.value?.name ? membershipTone(tier.value.rank) : undefined)
const playerLink = computed(() => {
  const other = publicHome.data.value
  if (other?.verifiedPlayer && /^[1-9][0-9]{0,18}$/.test(String(other.playerId ?? ''))) {
    return { name:'player', params:{id:String(other.playerId)} }
  }
  if (isOwner.value && player.data.value?.registered && player.data.value.status === 'ACTIVE') return '/work/player'
  return undefined
})
const publicJoinDate = computed(() => /^\d{4}-\d{2}-\d{2}$/.test(publicHome.data.value?.joinedAt ?? '')
  ? publicHome.data.value?.joinedAt : undefined)
</script>

<template>
  <AccessEntry v-if="privateRoute && !session.tokens.user" :to="{ name:'login', query:{ redirect:safeReturn(route.fullPath) } }">登录后查看个人主页</AccessEntry>
  <div v-else class="account-home">
    <LoadFeedback v-if="privateRoute" :pending="profile.pending.value" :error="profile.error.value" @retry="profile.reload"/>
    <LoadFeedback v-else :pending="publicHome.pending.value"
      :error="publicId ? publicHome.error.value : '用户不存在或已不可用'" @retry="publicHome.reload"/>
    <section v-if="identity" class="card identity account-tier-tone" :data-tier-tone="tone" aria-label="账号身份">
      <div class="identity-main">
        <AvatarImage class="avatar account-tier-avatar" :src="identity.avatar" eager/>
        <div class="identity-text">
          <div class="identity-name">
            <h2>{{ identity.nickname || (isOwner ? '我的账号' : '用户') }}</h2>
            <span v-if="tier?.name" class="account-tier-name">
              <MembershipBadge :tier="tier"/><span>{{ tier.name }}</span>
            </span>
          </div>
          <div class="identity-meta">
            <AccountUid v-if="displayId" :id="displayId"/>
            <RouterLink v-if="playerLink" class="role-link" :to="playerLink">
              <UiIcon name="ui-badge-check" :size="16"/>认证打手
            </RouterLink>
          </div>
          <dl v-if="!privateRoute && publicHome.data.value" class="public-summary">
            <div v-if="publicHome.data.value.reviewCount != null"><dt>公开评价</dt><dd>{{ publicHome.data.value.reviewCount }}</dd></div>
            <div v-if="publicJoinDate"><dt>加入日期</dt><dd><time :datetime="publicJoinDate">{{ publicJoinDate }}</time></dd></div>
          </dl>
        </div>
      </div>
      <RouterLink v-if="isOwner" class="button edit" to="/account/profile">编辑资料</RouterLink>
    </section>
    <template v-if="isOwner">
      <LoadFeedback v-if="player.error.value" :error="player.error.value" @retry="player.reload"/>
      <LoadFeedback :pending="member.pending.value" :error="member.error.value" @retry="member.reload"/>
      <AccountMembershipCard v-if="member.data.value" :enabled="member.data.value.enabled" :details="details"/>
    </template>
  </div>
</template>

<style scoped>
.account-home { display:grid; gap:var(--ui-space-4); min-width:0; }
.identity { display:grid; gap:var(--ui-space-3); padding:var(--ui-space-5); isolation:isolate; position:relative; }
.identity[data-tier-tone] {
  background-image:linear-gradient(130deg,color-mix(in srgb,var(--tier-accent) 18%,transparent),transparent 65%);
}
.identity[data-tier-tone="6"] {
  --tier-accent:#f5cc77;
  color:#fff1d8; background:linear-gradient(128deg,#29221e,#141318 60%,#32271b);
}
.identity[data-tier-tone="6"]::before {
  content:""; position:absolute; inset:0; z-index:-1; pointer-events:none; border-radius:inherit;
  background:linear-gradient(112deg,transparent 32%,rgb(245 204 119 / .15) 48%,transparent 64%) 100% 0 / 250% 100%;
}
@media (prefers-reduced-motion:no-preference) {
  .identity[data-tier-tone="6"]::before { animation:member-gold-sweep 1.15s var(--ease) both; }
}
@keyframes member-gold-sweep { from { background-position:0 0; } to { background-position:100% 0; } }
.identity-main { display:grid; grid-template-columns:auto minmax(0,1fr); gap:var(--ui-space-3); align-items:center; }
.avatar { width:clamp(52px,16vw,72px); aspect-ratio:1; border-radius:50%; }
.identity-text { min-width:0; overflow-wrap:anywhere; }
.identity-name, .identity-meta { display:flex; flex-wrap:wrap; align-items:center; column-gap:var(--ui-space-3); }
.identity h2 { margin:0; font-size:var(--ui-font-page); line-height:1.3; }
.identity-meta { font-size:var(--ui-font-caption); color:var(--muted); }
.identity[data-tier-tone="6"] .identity-meta { color:#ebd9b6; }
.public-summary { display:flex; flex-wrap:wrap; gap:var(--ui-space-1) var(--ui-space-3); margin:0; font-size:var(--ui-font-caption); }
.public-summary > div { display:flex; gap:var(--ui-space-1); align-items:baseline; max-width:100%; }
.public-summary dt { color:var(--muted); }
.identity[data-tier-tone="6"] .public-summary dt { color:#ebd9b6; }
.public-summary dd { margin:0; font-variant-numeric:tabular-nums; }
.identity-meta :deep(button:focus-visible), .role-link:focus-visible, .edit:focus-visible { outline:2px solid currentColor; }
.role-link { display:inline-flex; align-items:center; gap:var(--ui-space-1); min-height:var(--ui-touch); }
.edit { justify-self:start; min-height:var(--ui-touch); }
.identity[data-tier-tone="6"] .edit { color:inherit; border-color:#9d8051; background:rgb(255 241 216 / .07); }
</style>
