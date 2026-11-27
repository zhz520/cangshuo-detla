<template>
  <view class="directory-page tab-page">
    <ScreenHeader title="打手" />
    <view v-if="siteStore.themeId === 'neumorphism'" class="neo-directory-head">
      <text class="neo-hero-kicker">TEAM / COMMUNITY</text>
      <text class="neo-hero-title">{{ siteStore.siteName }}</text>
      <text class="neo-hero-sub">找一位默契的队友，开始这一单</text>
    </view>

    <view class="directory-controls">
      <view class="search-bar">
        <image class="search-icon" src="/static/icons/header-search.svg" mode="aspectFit" />
        <input
          v-model="keyword"
          class="search-input"
          maxlength="50"
          placeholder="搜索打手昵称"
          placeholder-class="search-placeholder"
          confirm-type="search"
          @confirm="refresh"
        />
        <view v-if="keyword" class="search-clear" role="button" aria-label="清空搜索" @click="clearKeyword">
          <image class="v3-icon" src="/static/icons/svc-close.svg" mode="aspectFit" />
        </view>
      </view>

      <scroll-view scroll-x class="category-tabs" :show-scrollbar="false">
        <view class="segmented-track">
          <view class="level-item" :class="{ active: selectedLevel === null }" @click="selectLevel(null)">全部打手</view>
          <view v-for="level in levels" :key="level.id" class="level-item" :class="{ active: selectedLevel === level.id }" @click="selectLevel(level.id)">{{ level.name }}</view>
        </view>
      </scroll-view>

      <view class="directory-filters">
        <picker :range="sortOptions" :value="sortIndex" @change="onSortChange">
          <view class="sort-trigger">
            <image class="sort-icon" src="/static/icons/svc-sort.svg" mode="aspectFit" />
            <text>{{ sortOptions[sortIndex] }}</text>
          </view>
        </picker>
        <view class="online-toggle">
          <text class="online-label">仅在线</text>
          <switch :checked="onlineOnly" color="#171719" style="transform: scale(0.76);" @change="onOnlineSwitch" />
        </view>
      </view>
    </view>

    <scroll-view data-delta-content="tab" scroll-y class="directory-scroll" @scrolltolower="loadMore">
      <view class="directory-content">
        <LoadFeedback v-if="(initializing || loading) && !players.length" />
        <view v-else-if="loadError && !players.length" class="hint" @click="retry">加载失败，点击重试</view>
        <template v-else>
          <view v-if="layout === 'grid'" class="player-grid">
            <PlayerShowcaseCard v-for="player in visiblePlayers" :key="player.id" :player="player" />
          </view>
          <view v-if="layout !== 'grid'" class="player-list" :class="{ compact: layout === 'compact' }">
            <PlayerListCard v-for="player in visiblePlayers" :key="player.id" :player="player" :compact="layout === 'compact'" />
          </view>
          <EmptyState v-if="!loading && !loadError && !visiblePlayers.length" :text="onlineOnly ? '暂无在线打手' : '暂无符合条件的打手'" />
          <view v-if="loadError && players.length" class="hint" @click="retry">加载失败，点击重试</view>
          <LoadFeedback v-else-if="loading && players.length && pageNum > 1" phase="more" />
          <view v-else-if="finished && visiblePlayers.length" class="hint">没有更多了</view>
        </template>
        <view class="bottom-space" />
      </view>
    </scroll-view>
    <CustomTabBar :current="2" />
  </view>
</template>

<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import { ref, computed } from 'vue'
import { onShow, onHide, onUnload } from '@dcloudio/uni-app'
import CustomTabBar from '@/components/CustomTabBar.vue'
import ScreenHeader from '@/components/ScreenHeader.vue'
import PlayerShowcaseCard from '@/components/PlayerShowcaseCard.vue'
import PlayerListCard from '@/components/PlayerListCard.vue'
import EmptyState from '@/components/EmptyState.vue'
import { getPlayerCategories, getPublicPlayerLayout, getPublicPlayers } from '@/api/player'
import { useSiteStore } from '@/store/site'

const siteStore = useSiteStore()
const levels = ref([])
const players = ref([])
const keyword = ref('')
const submittedKeyword = ref('')
const selectedLevel = ref(null)
const initializing = ref(true)
const loading = ref(false)
const loadError = ref(false)
const finished = ref(false)
const total = ref(0)
const layout = ref('grid')
const sortOptions = ['综合排序', '评分优先', '接单最多']
const sortMode = ref('default')
const onlineOnly = ref(false)
const sortIndex = computed(() => Math.max(0, ['default', 'rating', 'orders'].indexOf(sortMode.value)))
const visiblePlayers = computed(() => {
  const list = onlineOnly.value ? players.value.filter(player => player.isOnline === 1) : players.value.slice()
  if (sortMode.value === 'rating') list.sort((left, right) => Number(right.avgRating || 0) - Number(left.avgRating || 0))
  else if (sortMode.value === 'orders') list.sort((left, right) => Number(right.orderCount || 0) - Number(left.orderCount || 0))
  return list
})

let generation = 0
const pageNum = ref(1)
let visible = false
let redirectTimer
let pageShowGeneration = 0
let metaRequest
let levelsLoaded = false
let layoutLoaded = false
let lastLoadedAt = 0
const PLAYERS_TTL = 30000

onShow(async () => {
  const show = ++pageShowGeneration
  visible = true
  await siteStore.fetchSiteConfig()
  if (show !== pageShowGeneration) return
  if (!siteStore.playerDirectoryEnabled) {
    uni.showToast({ title: '打手页面暂未开放', icon: 'none' })
    clearTimeout(redirectTimer)
    redirectTimer = setTimeout(() => {
      if (visible) uni.switchTab({ url: '/pages/index/index' })
    }, 500)
    return
  }
  initializing.value = false
  loadMetadata()
  if (!loading.value && !loadError.value && (!lastLoadedAt || Date.now() - lastLoadedAt > PLAYERS_TTL)) {
    if (pageNum.value <= 2) startRefresh(true)
  }
})

onHide(() => {
  visible = false
  pageShowGeneration++
  clearTimeout(redirectTimer)
})
onUnload(() => { generation++ })

function loadMetadata() {
  if (metaRequest || (levelsLoaded && layoutLoaded)) return
  metaRequest = Promise.allSettled([
    levelsLoaded ? undefined : getPlayerCategories().then(({ data }) => {
      if (Array.isArray(data)) { levels.value = data; levelsLoaded = true }
    }),
    layoutLoaded ? undefined : getPublicPlayerLayout().then(({ data }) => {
      if (['grid', 'list', 'compact'].includes(data?.layout)) {
        layout.value = data.layout
        layoutLoaded = true
      }
    })
  ]).finally(() => { metaRequest = null })
}

function selectLevel(id) { selectedLevel.value = id; refresh() }
function clearKeyword() { keyword.value = ''; refresh() }
function onSortChange(event) { sortMode.value = ['default', 'rating', 'orders'][Number(event.detail.value)] || 'default' }
function onOnlineSwitch(event) { onlineOnly.value = Boolean(event?.detail?.value) }

function refresh() {
  submittedKeyword.value = keyword.value.trim()
  return startRefresh(false)
}
function startRefresh(preserve) {
  generation++
  pageNum.value = 1
  finished.value = false
  loading.value = false
  if (!preserve) {
    players.value = []
    total.value = 0
    lastLoadedAt = 0
  }
  return loadPlayers()
}

async function loadPlayers() {
  if (!visible || initializing.value || !siteStore.playerDirectoryEnabled || loading.value || finished.value) return
  const current = generation
  const page = pageNum.value
  loading.value = true
  loadError.value = false
  try {
    const params = { keyword: submittedKeyword.value, pageNum: page, pageSize: 12 }
    if (selectedLevel.value !== null) params.level = selectedLevel.value
    const { data } = await getPublicPlayers(params)
    if (current !== generation) return
    if (!Array.isArray(data?.records)) throw new Error('打手列表响应格式错误')
    const { records } = data
    if (page === 1) players.value = records
    else players.value.push(...records)
    const reportedTotal = data.total == null || data.total === '' ? NaN : Number(data.total)
    total.value = Number.isFinite(reportedTotal) ? reportedTotal : players.value.length
    finished.value = records.length < 12 || (Number.isFinite(reportedTotal) && page * 12 >= reportedTotal)
    pageNum.value = page + 1
    lastLoadedAt = Date.now()
  } catch (_) {
    if (current === generation) loadError.value = true
  } finally {
    if (current === generation) loading.value = false
  }
}

function loadMore() { if (pageNum.value > 1 && !loadError.value) loadPlayers() }
function retry() { return loadPlayers() }
</script>

<style lang="scss" scoped>
.directory-page {
  height: var(--app-page-height, 100vh);
  min-height: var(--app-page-height, 100vh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--store-bg);
}
.directory-controls {
  flex-shrink: 0;
  padding: 4rpx var(--store-gutter, 36rpx) 8rpx;
}
.search-bar {
  display: flex;
  align-items: center;
  gap: 14rpx;
  height: 84rpx;
  padding: 0 24rpx;
  border-radius: 28rpx;
  background: var(--store-surface);
  box-sizing: border-box;
}
.search-icon { width: 34rpx; height: 34rpx; flex-shrink: 0; }
.search-input {
  flex: 1;
  min-width: 0;
  height: 100%;
  background: transparent;
  color: var(--store-text);
  font-size: 26rpx;
}
.search-clear {
  width: 44rpx;
  height: 44rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  image { width: 28rpx; height: 28rpx; }
}

.category-tabs { width: 100%; margin-top: 18rpx; white-space: nowrap; }
.segmented-track {
  display: flex;
  width: 100%;
  min-width: max-content;
  padding: 6rpx;
  border-radius: 24rpx;
  background: var(--store-soft);
  box-sizing: border-box;
  gap: 6rpx;
}
.level-item {
  flex: 1;
  min-width: 136rpx;
  height: 60rpx;
  padding: 0 22rpx;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 18rpx;
  color: var(--store-regular);
  font-size: 24rpx;
  font-weight: 500;
  white-space: nowrap;
  &.active {
    background: var(--store-surface);
    color: var(--store-text);
    font-weight: 650;
  }
}

.directory-filters {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16rpx 2rpx 6rpx;
}
.sort-trigger {
  display: inline-flex;
  align-items: center;
  gap: 10rpx;
  color: var(--store-text);
  font-size: 25rpx;
  font-weight: 600;
}
.sort-icon { width: 32rpx; height: 32rpx; }
.online-toggle {
  display: inline-flex;
  align-items: center;
  gap: 8rpx;
}
.online-label { color: var(--store-regular); font-size: 24rpx; }

.directory-scroll {
  flex: 1;
  height: 0;
  min-height: 0;
  padding: 4rpx var(--store-gutter, 36rpx) 0;
  box-sizing: border-box;
}
.directory-content { padding-bottom: 4rpx; }
.player-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 18rpx;
}
.player-list {
  display: flex;
  flex-direction: column;
  gap: 18rpx;
}
.player-list.compact { gap: 12rpx; }
.hint {
  display: block;
  padding: 36rpx 0;
  color: var(--store-muted);
  font-size: 24rpx;
  text-align: center;
}
.bottom-space { height: calc(168rpx + var(--app-safe-bottom, env(safe-area-inset-bottom))); }
</style>
