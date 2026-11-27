<template>
  <view class="library-page">
    <view class="library-head">
      <view class="library-tabs">
        <view class="library-tab" :class="{ active: activeTab === 'favorites' }" @click="switchTab('favorites')">收藏商品</view>
        <view class="library-tab" :class="{ active: activeTab === 'follows' }" @click="switchTab('follows')">关注打手</view>
      </view>
    </view>
    <scroll-view scroll-y class="library-list" :show-scrollbar="false" @scrolltolower="loadMore">
      <PageState :loading="loading && !rows.length" :error="error" :empty="loaded && !rows.length" :empty-text="activeTab === 'favorites' ? '还没有收藏商品' : '还没有关注打手'" @retry="load">
        <template v-if="activeTab === 'favorites'">
          <view v-for="item in rows" :key="item.id" class="library-card" @click="openFavorite(item)">
            <AppImage class="library-cover" :width="200" :src="item.coverImage || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
            <view class="library-info">
              <text class="library-name">{{ item.name }}</text>
              <text v-if="item.subtitle" class="library-sub">{{ item.subtitle }}</text>
              <view class="library-meta"><text class="library-price">¥{{ Number(item.price || 0).toFixed(2) }}</text><text class="library-status">{{ item.status === 1 ? '可下单' : '已下架' }}</text></view>
            </view>
            <text class="remove-link" @click.stop="removeFavoriteItem(item)">取消</text>
          </view>
        </template>
        <template v-else>
          <view v-for="item in rows" :key="item.id" class="library-card" @click="openPlayer(item)">
            <AppImage class="library-cover round" :width="160" :src="item.avatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
            <view class="library-info">
              <view class="library-title-row"><text class="library-name">{{ item.nickname || '打手' }}</text><text class="online-dot" :class="{ online: item.isOnline === 1 }">{{ item.isOnline === 1 ? '• 在线' : '○ 离线' }}</text></view>
              <text class="library-sub">{{ item.levelName || ('Lv.' + (item.level || 1)) }} · 完成 {{ item.orderCount || 0 }} 单</text>
              <text v-if="item.introduction" class="library-sub intro">{{ item.introduction }}</text>
            </view>
            <text class="remove-link" @click.stop="unfollowItem(item)">取消</text>
          </view>
        </template>
      </PageState>
      <LoadFeedback v-if="rows.length && loading" :phase="pageNum > 1 ? 'more' : 'refresh'" />
      <view v-else-if="rows.length && finished" class="load-tip">已显示全部</view>
      <view class="list-bottom-space" />
    </scroll-view>
  </view>
</template>

<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppImage from '@/components/AppImage.vue'
import PageState from '@/components/PageState.vue'
import { getFavorites, getFollows, removeFavorite, unfollowPlayer } from '@/api/user'
import { useUserStore } from '@/store/user'

const userStore = useUserStore()
const activeTab = ref('favorites')
const rows = ref([])
const loading = ref(false), loaded = ref(false), finished = ref(false), error = ref('')
let pageNum = 1, loadToken = 0, activeRequest = null

function switchTab(tab) {
  if (activeTab.value === tab) return
  activeTab.value = tab
  rows.value = []
  loaded.value = false
  pageNum = 1
  finished.value = false
  load()
}

async function load() {
  if (activeRequest) return activeRequest
  if (!userStore.isLoggedIn) {
    loaded.value = true
    error.value = '登录后可查看收藏和关注'
    return
  }
  const token = ++loadToken
  loading.value = true
  error.value = ''
  const request = (async () => {
    try {
      const params = { pageNum, pageSize: 20 }
      const response = activeTab.value === 'favorites' ? await getFavorites(params) : await getFollows(params)
      if (token !== loadToken) return
      const page = response.data || {}
      const records = page.records || []
      rows.value = pageNum === 1 ? records : rows.value.concat(records)
      finished.value = records.length < 20 || rows.value.length >= Number(page.total || 0)
      loaded.value = true
    } catch (e) {
      if (token === loadToken) error.value = e?.msg || e?.message || '加载失败，请重试'
    } finally {
      if (token === loadToken) { loading.value = false; activeRequest = null }
    }
  })()
  activeRequest = request
  return request
}

function loadMore() {
  if (loading.value || finished.value) return
  pageNum += 1
  load()
}
function openFavorite(item) {
  if (item.status !== 1) return uni.showToast({ title: '商品已下架', icon: 'none' })
  uni.navigateTo({ url: '/pages/product/detail?id=' + item.id })
}
function openPlayer(item) { uni.navigateTo({ url: '/pages/players/detail?id=' + item.id }) }
async function removeFavoriteItem(item) {
  if (!await confirmRemove('取消收藏该商品？')) return
  await removeFavorite(item.id)
  rows.value = rows.value.filter(row => row.id !== item.id)
  uni.showToast({ title: '已取消收藏', icon: 'none' })
}
async function unfollowItem(item) {
  if (!await confirmRemove('取消关注该打手？')) return
  await unfollowPlayer(item.id)
  rows.value = rows.value.filter(row => row.id !== item.id)
  uni.showToast({ title: '已取消关注', icon: 'none' })
}
async function confirmRemove(content) {
  return new Promise(resolve => uni.showModal({ title: '提示', content, success: result => resolve(result.confirm), fail: () => resolve(false) }))
}
onShow(() => { if (!activeRequest) load() })
</script>

<style lang="scss" scoped>
.library-page { min-height: var(--app-page-height, 100vh); background: var(--store-bg, #F5F5F6); }
.library-head { padding: 20rpx var(--store-gutter, 36rpx) 12rpx; }
.library-tabs { display: flex; gap: 8rpx; padding: 8rpx; background: var(--store-surface-2, #EBECEF); border-radius: 24rpx; }
.library-tab { flex: 1; padding: 16rpx 0; border-radius: 18rpx; text-align: center; font-size: 27rpx; color: var(--store-regular); font-weight: 500; }
.library-tab.active { background: var(--store-surface); color: var(--store-text); font-weight: 600; box-shadow: 0 2rpx 8rpx rgba(18, 18, 22, 0.06); }
.library-list { height: calc(var(--app-page-height, 100vh) - 120rpx); box-sizing: border-box; padding: 16rpx var(--store-gutter, 36rpx); }
.library-card {
  display: flex;
  align-items: center;
  gap: 22rpx;
  padding: 24rpx;
  margin-bottom: 20rpx;
  border-radius: 32rpx;
  background: var(--store-surface);
  box-shadow: var(--store-shadow);
}
.library-cover { width: 192rpx; height: 108rpx; aspect-ratio: 16 / 9; border-radius: 20rpx; flex: 0 0 auto; background: var(--store-soft); overflow: hidden; }
.library-cover.round { width: 96rpx; height: 96rpx; aspect-ratio: 1 / 1; border-radius: 50%; }
.library-info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
.library-title-row { display: flex; align-items: center; gap: 12rpx; }
.library-name { font-size: 29rpx; font-weight: 600; color: var(--store-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.library-sub { font-size: 23rpx; color: var(--store-muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.library-sub.intro { max-width: 100%; }
.library-meta { display: flex; align-items: center; gap: 16rpx; }
.library-price { font-size: 28rpx; color: var(--store-text); font-weight: 700; font-variant-numeric: tabular-nums; }
.library-status { font-size: 22rpx; color: var(--store-muted); }
.online-dot { font-size: 21rpx; color: var(--store-muted); flex-shrink: 0; }
.online-dot.online { color: var(--store-text); font-weight: 600; }
.remove-link { flex: 0 0 auto; padding: 12rpx 8rpx; color: var(--store-danger, #AE3838); font-size: 24rpx; font-weight: 500; }
.load-tip { padding: 24rpx; text-align: center; color: var(--store-muted); font-size: 23rpx; }
.list-bottom-space { height: calc(80rpx + var(--app-safe-bottom, env(safe-area-inset-bottom))); }
</style>
