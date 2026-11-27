<template>
  <view class="product-list">
    <ScreenHeader class="product-list-header" :title="designatedPlayer ? '预约服务' : '搜索服务'" back center />

    <view v-if="designatedPlayer" class="designation-note">正在为 {{ designatedPlayer.nickname }} 预约服务，请选择服务项目</view>

    <view class="search-bar">
      <image class="search-icon" src="/static/icons/header-search.svg" mode="aspectFit" />
      <input
        v-model="keyword"
        class="search-input"
        placeholder="搜索服务名称"
        placeholder-class="search-placeholder"
        confirm-type="search"
        @confirm="doSearch"
        :focus="autoFocus"
      />
      <view v-if="keyword" class="search-clear" role="button" aria-label="清空搜索" @click="clearSearch">
        <image class="v3-icon" src="/static/icons/svc-close.svg" mode="aspectFit" />
      </view>
    </view>

    <view class="sort-bar">
      <text class="result-count">{{ keyword ? `找到 ${products.length} 项服务` : `共 ${products.length} 项服务` }}</text>
      <ProductSortPicker v-model="currentSort" @update:model-value="refresh" />
    </view>

    <scroll-view data-delta-content="page" scroll-y class="list" @scrolltolower="loadMore">
      <view v-if="products.length" class="product-grid">
        <view
          v-for="p in products"
          :key="p.id"
          class="product-card"
          @click="goDetail(p, $event)"
        >
          <view class="cover-wrap">
            <AppImage class="cover" :src="p.coverImage" :width="320" mode="aspectFill" fallback="/static/icons/图片.svg" />
          </view>
          <view class="product-info">
            <text class="product-name">{{ p.name }}</text>
            <text v-if="p.subtitle" class="product-subtitle">{{ p.subtitle }}</text>
            <text class="product-price">¥{{ Number(p.price || 0).toFixed(2) }}</text>
          </view>
          <view class="row-arrow" aria-hidden="true"><image src="/static/icons/arrow-right.svg" mode="aspectFit" /></view>
        </view>
      </view>
      <PageState v-if="loading || error" :phase="phase" :loading="loading" :error="error && products.length ? '仍显示上次结果。' + error : error" @retry="retry" />
      <view v-else-if="!loading && !products.length" class="empty-box">
        <image class="empty-icon v3-icon" src="/static/icons/header-search.svg" mode="aspectFit" />
        <text class="empty-title">没有找到相关服务</text>
        <text class="empty-desc">换个关键词或看看其他分类</text>
      </view>
      <view v-if="!error && !loading && finished && products.length" class="loading-more">没有更多了</view>
    </scroll-view>
  </view>
</template>

<script setup>
import AppImage from '@/components/AppImage.vue'
import PageState from '@/components/PageState.vue'
import { usePagedList } from '@/composables/usePagedList'
import { ref } from 'vue'
import { onLoad, onUnload } from '@dcloudio/uni-app'
import ProductSortPicker from '@/components/ProductSortPicker.vue'
import ScreenHeader from '@/components/ScreenHeader.vue'
import { productSortParams } from '@/utils/product-sort'
import { navigateWithSharedMedia } from '@/utils/shared-transition.mjs'
import { getProductList } from '@/api/product'
import { getPublicPlayer } from '@/api/player'

const designatedPlayerId = ref('')
const designatedPlayer = ref(null)
const keyword = ref('')
const categoryId = ref('')
const parentCategoryId = ref('')
const autoFocus = ref(false)
const currentSort = ref('default')

const { items: products, query, phase, loading, finished, error, retry, setQuery, refresh: reload, loadMore, dispose } = usePagedList({
  retainOnQueryChange: true,
  async fetchPage({ pageNum, pageSize, query }) {
    const res = await getProductList({ ...JSON.parse(query), pageNum, pageSize }, { silent: true })
    const data = res.data
    return { records: data?.records || data?.rows, total: data?.total }
  }
})
onUnload(dispose)

onLoad((opts) => {
  if (opts.playerId) {
    designatedPlayerId.value = opts.playerId
    getPublicPlayer(opts.playerId).then(res => designatedPlayer.value = res.data).catch(() => {})
  }
  if (opts.categoryId) categoryId.value = opts.categoryId
  if (opts.parentCategoryId) parentCategoryId.value = opts.parentCategoryId
  if (opts.keyword) keyword.value = opts.keyword
  if (opts.focus) autoFocus.value = true
  refresh()
})

function doSearch() { refresh() }
function clearSearch() { keyword.value = ''; refresh() }
function refresh() {
  const params = { ...productSortParams(currentSort.value) }
  if (keyword.value) params.keyword = keyword.value
  if (categoryId.value) params.categoryId = categoryId.value
  if (parentCategoryId.value) params.parentCategoryId = parentCategoryId.value
  const key = JSON.stringify(params)
  return key === query.value ? reload() : setQuery(key)
}

function goDetail(product, event) {
  const suffix = designatedPlayerId.value ? '&playerId=' + designatedPlayerId.value : ''
  const card = event?.currentTarget
  const source = typeof card?.querySelector === 'function' ? (card.querySelector('.cover-wrap') || card.querySelector('.cover')) : null
  navigateWithSharedMedia({
    source,
    targetSelector: '[data-shared-target="product"]',
    navigate: () => new Promise(resolve => uni.navigateTo({ url: '/pages/product/detail?id=' + product.id + suffix, complete: resolve }))
  })
}
</script>

<style lang="scss" scoped>
.product-list {
  height: var(--app-page-height, 100vh);
  display: flex;
  flex-direction: column;
  background: var(--store-bg);
  color: var(--store-text);
  overflow: hidden;
}
.product-list-header { flex: 0 0 auto; background: var(--store-bg); }
.designation-note {
  margin: 8rpx var(--store-gutter, 36rpx) 0;
  padding: 20rpx 26rpx;
  border-radius: 28rpx;
  background: var(--store-surface);
  color: var(--store-regular);
  font-size: 24rpx;
}
.search-bar {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 14rpx;
  height: 84rpx;
  margin: 12rpx var(--store-gutter, 36rpx) 0;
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
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  image { width: 28rpx; height: 28rpx; }
}
.sort-bar {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 16rpx var(--store-gutter, 36rpx) 8rpx;
  :deep(.sort-label) {
    padding: 8rpx 0;
    background: transparent !important;
    color: var(--store-regular);
    font-size: 24rpx;
    gap: 8rpx;
  }
}
.result-count { color: var(--store-text); font-size: 25rpx; font-weight: 600; font-variant-numeric: tabular-nums; }
.list {
  flex: 1;
  height: 0;
  min-height: 0;
  padding: 8rpx var(--store-gutter, 36rpx) calc(36rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  box-sizing: border-box;
}
.product-grid { display: flex; flex-direction: column; gap: 20rpx; }
.product-card {
  display: flex;
  align-items: center;
  gap: 22rpx;
  padding: 20rpx;
  border-radius: 34rpx;
  background: var(--store-surface);
}
.cover-wrap {
  width: 204rpx;
  aspect-ratio: 16 / 9;
  height: 115rpx;
  flex-shrink: 0;
  border-radius: 20rpx;
  overflow: hidden;
  background: var(--store-soft);
}
.cover { display: block; width: 100%; height: 100%; }
.product-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}
.product-name {
  color: var(--store-text);
  font-size: 28rpx;
  font-weight: 650;
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.product-subtitle {
  color: var(--store-regular);
  font-size: 23rpx;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.product-price { color: var(--store-text); font-size: 32rpx; font-weight: 750; font-variant-numeric: tabular-nums; }
.row-arrow { width: 30rpx; height: 30rpx; flex-shrink: 0; display: flex; align-items: center; justify-content: center; image { width: 26rpx; height: 26rpx; } }
.empty-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 110rpx 24rpx;
  color: var(--store-muted);
}
.empty-icon { width: 68rpx; height: 68rpx; margin-bottom: 20rpx; }
.empty-title { color: var(--store-text); font-size: 29rpx; font-weight: 650; }
.empty-desc { margin-top: 8rpx; color: var(--store-muted); font-size: 24rpx; }
.loading-more { padding: 28rpx; color: var(--store-muted); font-size: 23rpx; text-align: center; }
</style>
