<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import { request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import { usePublicResource } from '../../shared/useResource'
import { usePullRefresh } from '../../shared/usePullRefresh'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ListPager from '../../shared/ListPager.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import PublicUserLink from '../../shared/PublicUserLink.vue'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import { isHiddenIdentity, type PublicUserIdentity } from '../../shared/publicUser'

const route = useRoute(), session = useSession()
const tab = ref<'rank' | 'feed'>(route.query.tab === 'feed' ? 'feed' : 'rank')

type Privacy = { spendRankVisible: boolean; spendRankPublicProfile: boolean; purchaseFeedConsent: boolean }
type DisplayRow = PublicUserIdentity & { avatar?: string; nickname?: string; spend?: string | number; product_name?: string }

const endpoint = '/user/display/privacy'
const publicRows = usePublicResource(
  () => (tab.value === 'rank' ? 'public:spend-ranking' : 'public:purchase-feed'),
  key => request<{ enabled: boolean; items: DisplayRow[] }>('/app/display/' + key.split(':')[1])
)
const { data, pending, error, reload } = useScopedResource(
  () => session.tokens.user,
  signal => request<Privacy>(endpoint, { role: 'user', token: session.tokens.user, signal })
)
usePullRefresh(async () => {
  await Promise.allSettled([publicRows.refresh(), session.tokens.user ? reload() : Promise.resolve()])
})

const form = ref<Privacy>(), busy = ref(false), notice = ref(''), issue = ref('')
watch(data, settings => {
  form.value = settings
    ? {
        spendRankVisible: settings.spendRankVisible,
        spendRankPublicProfile: settings.spendRankVisible && settings.spendRankPublicProfile === true,
        purchaseFeedConsent: settings.purchaseFeedConsent
      }
    : undefined
})

async function save() {
  const token = session.tokens.user, payload = form.value
  if (!token || !payload || pending.value || busy.value) return
  busy.value = true; notice.value = ''; issue.value = ''
  try {
    await request(endpoint, {
      method: 'PUT',
      role: 'user',
      token,
      body: { ...payload, spendRankPublicProfile: payload.spendRankVisible && payload.spendRankPublicProfile }
    })
    if (token === session.tokens.user) {
      await Promise.all([reload(), publicRows.refresh()])
      if (data.value) notice.value = '已保存展示设置'
    }
  } catch (err) {
    if (token === session.tokens.user) issue.value = err instanceof Error ? err.message : '设置结果未确认'
  } finally {
    busy.value = false
  }
}

const items = computed(() => publicRows.data.value?.items ?? [])
const pageSize = 20
const page = ref(1)
const totalPages = computed(() => Math.max(1, Math.ceil(items.value.length / pageSize)))
watch([tab, items], () => {
  if (page.value > totalPages.value) page.value = totalPages.value
  if (page.value < 1) page.value = 1
})
watch(tab, () => { page.value = 1 })
const pagedItems = computed(() => {
  const start = (page.value - 1) * pageSize
  return items.value.slice(start, start + pageSize).map((item, idx) => ({ item, rankIndex: start + idx }))
})
const hasPodium = computed(() => tab.value === 'rank' && page.value === 1 && items.value.length > 0)
const publicRankUser = (item: DisplayRow) => item.anonymous === false && !isHiddenIdentity(item.isGuest)
const formatSpend = (value?: string | number) => {
  if (value == null || value === '') return '—'
  const n = Number(value)
  return Number.isFinite(n) ? n.toFixed(2) : String(value)
}
const rankTierClass = (index: number) => {
  if (tab.value !== 'rank') return 'feed-row'
  if (index === 0) return 'podium-card podium-gold'
  if (index === 1) return 'podium-card podium-silver'
  if (index === 2) return 'podium-card podium-bronze'
  return 'rank-row'
}
</script>

<template>
  <nav class="choice-tabs" aria-label="消费动态">
    <button class="button" :aria-pressed="tab === 'rank'" :class="{ primary: tab === 'rank' }" @click="tab = 'rank'">消费排行</button>
    <button class="button" :aria-pressed="tab === 'feed'" :class="{ primary: tab === 'feed' }" @click="tab = 'feed'">最近购买</button>
  </nav>

  <LoadFeedback
    :pending="publicRows.pending.value"
    :error="publicRows.error.value"
    :empty="publicRows.data.value?.enabled !== false && items.length === 0"
    @retry="publicRows.refresh"
  />
  <p v-if="publicRows.data.value?.enabled === false && !publicRows.error.value" class="empty">
    本站未开启{{ tab === 'rank' ? '消费排行' : '最近购买' }}
  </p>

  <section v-if="publicRows.data.value?.enabled && items.length" class="board-shell" :class="{ 'is-rank': tab === 'rank' }">
    <header v-if="tab === 'rank'" class="board-hero">
      <div class="board-hero-copy">
        <span class="board-kicker">HONOR BOARD · 本月荣耀榜</span>
        <strong class="board-headline">月度消费风云榜</strong>
      </div>
      <span class="board-count">TOP {{ items.length }}</span>
    </header>

    <ol
      class="public-list"
      :class="{ 'rank-grid': hasPodium, 'rank-single': hasPodium && items.length === 1, 'rank-duo': hasPodium && items.length === 2 }"
      :aria-label="tab === 'rank' ? '消费排名' : '购买动态'"
    >
      <li v-for="{ item, rankIndex } in pagedItems" :key="rankIndex" :class="rankTierClass(rankIndex)">
        <template v-if="tab === 'rank' && rankIndex < 3">
          <div class="podium-shine" aria-hidden="true"></div>
          <div class="podium-crest" aria-hidden="true">
            <svg v-if="rankIndex === 0" viewBox="0 0 24 24" class="crest-svg crest-gold">
              <path d="M3 18h18l-1.5-10-4.2 3.8L12 5.5 8.7 11.8 4.5 8 3 18Zm1.5 2.5h15a1 1 0 0 1 0 2h-15a1 1 0 0 1 0-2Z" fill="currentColor" />
            </svg>
            <svg v-else viewBox="0 0 24 24" class="crest-svg" :class="rankIndex === 1 ? 'crest-silver' : 'crest-bronze'">
              <path d="M12 2.5 14.9 8.4l6.5.9-4.7 4.6 1.1 6.5L12 17.3l-5.8 3.1 1.1-6.5-4.7-4.6 6.5-.9L12 2.5Z" fill="currentColor" />
            </svg>
            <span class="podium-rank-num">NO.{{ rankIndex + 1 }}</span>
          </div>

          <PublicUserLink
            :identity="publicRankUser(item) ? item : undefined"
            :aria-label="publicRankUser(item) ? '查看' + (item.nickname || '用户') + '的主页' : undefined"
            class="podium-avatar-link"
          >
            <span class="podium-ring">
              <AvatarImage :src="isHiddenIdentity(item.anonymous) ? undefined : item.avatar" class="avatar podium-avatar" />
            </span>
          </PublicUserLink>

          <div class="podium-info">
            <h2 class="podium-name">
              <PublicUserLink :identity="publicRankUser(item) ? item : undefined">{{ item.nickname || '匿名玩家' }}</PublicUserLink>
            </h2>
            <MembershipBadge v-if="publicRankUser(item) && item.customerMembership" :tier="item.customerMembership" show-name class="podium-badge" />
            <p class="podium-spend">
              <small>本月净消费</small>{{ ' ' }}<strong>¥{{ formatSpend(item.spend) }}</strong>
            </p>
          </div>
        </template>

        <template v-else-if="tab === 'rank'">
          <span class="position" aria-hidden="true">{{ rankIndex + 1 }}</span>
          <PublicUserLink
            :identity="publicRankUser(item) ? item : undefined"
            :aria-label="publicRankUser(item) ? '查看' + (item.nickname || '用户') + '的主页' : undefined"
            class="row-avatar-link"
          >
            <AvatarImage :src="isHiddenIdentity(item.anonymous) ? undefined : item.avatar" class="avatar" />
          </PublicUserLink>
          <div class="row-main">
            <div class="row-title">
              <h2>
                <PublicUserLink :identity="publicRankUser(item) ? item : undefined">{{ item.nickname || '匿名玩家' }}</PublicUserLink>
              </h2>
              <MembershipBadge v-if="publicRankUser(item) && item.customerMembership" :tier="item.customerMembership" show-name />
            </div>
            <p class="row-sub">本月净消费 ¥{{ formatSpend(item.spend) }}</p>
          </div>
          <strong class="row-amount" aria-hidden="true">¥{{ formatSpend(item.spend) }}</strong>
        </template>

        <template v-else>
          <span class="feed-dot" aria-hidden="true"></span>
          <div class="row-main">
            <h2>{{ item.nickname || '匿名玩家' }}</h2>
            <p class="row-sub">购买了 {{ item.product_name || '服务' }}</p>
          </div>
        </template>
      </li>
    </ol>
    <ListPager v-if="totalPages > 1" :page="page" :total-pages="totalPages" :total="items.length" @change="p => { page = p }" />
  </section>

  <LoadFeedback v-if="session.tokens.user" :pending="pending && !data" :error="error" @retry="reload" />
  <form v-if="form" class="card stack privacy-panel" @submit.prevent="save">
    <div class="heading">
      <h2>展示设置</h2>
      <span class="muted privacy-hint">可随时调整公开范围</span>
    </div>
    <label class="check">
      <input v-model="form.spendRankVisible" type="checkbox" :disabled="busy || pending" @change="!form.spendRankVisible && (form.spendRankPublicProfile = false)">
      在消费排行展示脱敏昵称和月净消费
    </label>
    <label class="check">
      <input v-model="form.spendRankPublicProfile" type="checkbox" :disabled="busy || pending || !form.spendRankVisible">
      在消费排行公开昵称与主页
    </label>
    <label class="check">
      <input v-model="form.purchaseFeedConsent" type="checkbox" :disabled="busy || pending">
      在购买动态展示脱敏昵称和商品
    </label>
    <button class="button primary save-btn" :disabled="busy || pending" :aria-busy="busy || undefined">保存展示设置</button>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="issue" role="alert">{{ issue }}</p>
  </form>
</template>

<style scoped>
.board-shell { display: grid; gap: 12px; }
.board-hero {
  display: flex; align-items: flex-end; justify-content: space-between; gap: 10px;
  padding: 14px 16px; border-radius: var(--ui-radius-lg);
  background: linear-gradient(135deg, #12151f 0%, #1d2233 55%, #2b2419 100%);
  color: #f8fafc;
  box-shadow: 0 12px 28px rgb(15 23 42 / .18);
  border: 1px solid rgb(245 196 105 / .22);
}
.board-hero-copy { display: grid; gap: 3px; }
.board-kicker { font-size: .68rem; font-weight: 700; letter-spacing: .12em; color: #f6d58d; }
.board-headline { font-size: 1.15rem; font-weight: 800; letter-spacing: -.01em; color: #fff; }
.board-count {
  padding: 4px 10px; border-radius: 999px; font-size: .72rem; font-weight: 750;
  color: #fce3a6; border: 1px solid rgb(246 213 141 / .35); background: rgb(255 255 255 / .06);
  font-variant-numeric: tabular-nums;
}

.public-list { list-style: none; margin: 0; padding: 0; display: grid; gap: 10px; }
.rank-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); align-items: end; gap: 8px; }
.rank-single { grid-template-columns: minmax(0, 1fr); }
.rank-duo { grid-template-columns: repeat(2, minmax(0, 1fr)); }

/* Top-3 Podium Stage: #2 left, #1 center elevated, #3 right */
.podium-card {
  position: relative; overflow: hidden; display: grid; justify-items: center; text-align: center;
  gap: 8px; padding: 14px 8px 13px; border-radius: 18px; min-width: 0;
  transition: transform .24s cubic-bezier(.22, 1, .36, 1), box-shadow .24s ease;
}
.podium-gold {
  order: 2; padding-block: 18px 16px; transform: translateY(-6px);
  background: linear-gradient(165deg, #fffdf5 0%, #fef3d3 52%, #f9e1a4 100%);
  border: 1.5px solid rgb(217 165 56 / .58);
  box-shadow: 0 14px 28px rgb(196 140 24 / .22), inset 0 1px 0 rgb(255 255 255 / .88);
  color: #3a2604;
}
.podium-silver {
  order: 1;
  background: linear-gradient(165deg, #ffffff 0%, #f1f5f9 55%, #e2e8f0 100%);
  border: 1.5px solid rgb(148 163 184 / .48);
  box-shadow: 0 10px 22px rgb(71 85 105 / .14), inset 0 1px 0 rgb(255 255 255 / .9);
  color: #1e293b;
}
.podium-bronze {
  order: 3;
  background: linear-gradient(165deg, #fffaf6 0%, #f8e7dc 55%, #edd0bc 100%);
  border: 1.5px solid rgb(186 119 76 / .46);
  box-shadow: 0 10px 22px rgb(154 88 47 / .15), inset 0 1px 0 rgb(255 255 255 / .88);
  color: #42200d;
}
.rank-single .podium-gold, .rank-duo .podium-gold { order: 1; transform: none; }
.rank-duo .podium-silver { order: 2; }

:global(html[data-theme='dark']) .podium-gold {
  background: linear-gradient(165deg, #2d2410 0%, #231b0b 60%, #171207 100%);
  border-color: rgb(245 196 105 / .52); color: #fef3c7;
}
:global(html[data-theme='dark']) .podium-silver {
  background: linear-gradient(165deg, #242b38 0%, #1a202c 60%, #131720 100%);
  border-color: rgb(203 213 225 / .36); color: #e2e8f0;
}
:global(html[data-theme='dark']) .podium-bronze {
  background: linear-gradient(165deg, #2d1d15 0%, #22150f 60%, #170e0a 100%);
  border-color: rgb(221 153 111 / .42); color: #ffedd5;
}

.podium-shine {
  position: absolute; inset: 0; pointer-events: none;
  background: linear-gradient(115deg, transparent 22%, rgb(255 255 255 / .42) 48%, transparent 72%);
  transform: translateX(-130%);
}
@media (prefers-reduced-motion: no-preference) {
  .podium-gold .podium-shine { animation: podium-sweep 4.2s ease-in-out infinite; }
  .podium-silver .podium-shine { animation: podium-sweep 5.4s ease-in-out 1.1s infinite; }
  .podium-bronze .podium-shine { animation: podium-sweep 5.8s ease-in-out 2.2s infinite; }
  @keyframes podium-sweep {
    0%, 58% { transform: translateX(-130%); }
    100% { transform: translateX(130%); }
  }
}

.podium-crest { display: inline-flex; align-items: center; gap: 3px; font-size: .7rem; font-weight: 800; letter-spacing: .04em; }
.crest-svg { width: 16px; height: 16px; flex: none; background: transparent; }
.crest-gold { color: #d99316; filter: drop-shadow(0 2px 4px rgb(217 147 22 / .35)); }
.crest-silver { color: #64748b; }
.crest-bronze { color: #b86635; }
.podium-rank-num { font-variant-numeric: tabular-nums; }

.podium-avatar-link { display: inline-flex; text-decoration: none; }
.podium-ring {
  display: inline-flex; padding: 2.5px; border-radius: 50%;
  background: linear-gradient(135deg, rgb(255 255 255 / .9), rgb(0 0 0 / .1));
}
.podium-gold .podium-ring { background: linear-gradient(135deg, #fde08d, #c68112); box-shadow: 0 4px 14px rgb(217 154 34 / .36); }
.podium-silver .podium-ring { background: linear-gradient(135deg, #e2e8f0, #64748b); }
.podium-bronze .podium-ring { background: linear-gradient(135deg, #f1c4a6, #a45628); }

.podium-avatar { width: 48px; aspect-ratio: 1; border-radius: 50%; display: block; }
.podium-gold .podium-avatar { width: 56px; }

.podium-info { display: grid; justify-items: center; gap: 4px; width: 100%; min-width: 0; }
.podium-name {
  margin: 0; font-size: .84rem; font-weight: 760; line-height: 1.25;
  max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.podium-name :deep(a) { color: inherit; text-decoration: none; }
.podium-badge { justify-self: center !important; transform: scale(.88); transform-origin: center; }
.podium-spend { margin: 0; display: grid; gap: 1px; }
.podium-spend small { font-size: .64rem; opacity: .72; }
.podium-spend strong { font-size: .88rem; font-weight: 850; font-variant-numeric: tabular-nums; letter-spacing: -.01em; }
.podium-gold .podium-spend strong { font-size: .98rem; color: #9a5d00; }
:global(html[data-theme='dark']) .podium-gold .podium-spend strong { color: #fcd34d; }

/* Rank 4+ & Feed rows */
.rank-row, .feed-row {
  grid-column: 1 / -1; order: 10;
  display: flex; align-items: center; gap: 12px; padding: 12px 14px;
  border-radius: 16px; background: var(--surface);
  border: 1px solid color-mix(in srgb, var(--line) 82%, transparent);
  box-shadow: 0 2px 8px rgb(0 0 0 / .02);
  overflow-wrap: anywhere;
}
.position {
  min-width: 24px; text-align: center; font-size: .88rem; font-weight: 750;
  color: var(--muted); font-variant-numeric: tabular-nums; flex: none;
}
.row-avatar-link { flex: none; display: inline-flex; }
.avatar { flex: none; width: 42px; aspect-ratio: 1; border-radius: 50%; }
.row-main { display: grid; gap: 3px; min-width: 0; flex: 1; }
.row-title { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; min-width: 0; }
.row-title h2, .feed-row h2 { margin: 0; font-size: .92rem; font-weight: 700; color: var(--text); }
.row-title :deep(a) { color: inherit; text-decoration: none; }
.row-sub { margin: 0; font-size: .76rem; color: var(--muted); }
.row-amount { font-size: .96rem; font-weight: 800; color: var(--text); font-variant-numeric: tabular-nums; white-space: nowrap; flex: none; }

.feed-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--accent); flex: none; }

.privacy-panel { margin-top: 6px; }
.privacy-hint { font-size: .75rem; }
.save-btn { margin-top: 2px; }
</style>
<style scoped src="./choice-tabs.css"></style>
