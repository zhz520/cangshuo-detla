<template>
  <view class="category-page tab-page">
    <ScreenHeader title="分类" />
    <view data-delta-content="tab" class="category-body" :class="{ 'neo-body': isNeo }">
      <view v-if="!isNeo" class="catalog-top">
        <view class="search-bar" role="button" aria-label="搜索全部服务" @click="goSearch">
          <view class="search-inner">
            <image class="search-icon" src="/static/icons/header-search.svg" mode="aspectFit" />
            <text class="search-placeholder">搜索全部服务</text>
          </view>
        </view>
        <scroll-view scroll-x class="parent-tabs" :show-scrollbar="false">
          <view class="parent-tabs-inner">
            <view
              class="parent-pill"
              :class="{ active: selectedParentId === 0 }"
              @click="selectParent(null)"
            >全部</view>
            <view
              v-for="c in parentCategories"
              :key="c.id"
              class="parent-pill"
              :class="{ active: selectedParentId === c.id }"
              @click="selectParent(c)"
            >{{ c.name }}</view>
          </view>
        </scroll-view>
        <scroll-view v-if="currentChildren.length" scroll-x class="children-wrap" :show-scrollbar="false">
          <view class="children-inner">
            <view class="child-tag" :class="{ active: selectedChildId === 0 }" @click="selectChild(0)">全部</view>
            <view
              v-for="child in currentChildren"
              :key="child.id"
              class="child-tag"
              :class="{ active: selectedChildId === child.id }"
              @click="selectChild(child.id)"
            >{{ child.name }}</view>
          </view>
        </scroll-view>
        <view class="catalog-toolbar">
          <text class="catalog-summary">{{ activeCategoryTitle }} · {{ productTotal }} 项</text>
          <ProductSortPicker v-model="currentSort" @update:model-value="refreshProducts" />
        </view>
      </view>

      <scroll-view scroll-y class="main" :show-scrollbar="false" @scrolltolower="loadMoreProducts">
        <view v-if="isNeo" class="neo-category-head">
          <text class="neo-kicker">商品分类</text>
          <text class="neo-sub">按你的目标挑选合适的服务</text>
          <view class="neo-tile-grid">
            <view
              v-for="c in parentCategories"
              :key="'neo-' + c.id"
              class="neo-tile"
              :class="{ active: selectedParentId === c.id }"
              @click="selectParent(c)"
            >
              <view class="neo-tile-mark">{{ (c.name || '').slice(0, 1) }}</view>
              <text class="neo-tile-name">{{ c.name }}</text>
              <text class="neo-tile-desc">{{ (c.children || []).length }} 项服务</text>
            </view>
          </view>
          <scroll-view v-if="currentChildren.length" scroll-x class="children-wrap" :show-scrollbar="false">
            <view class="children-inner">
              <view class="child-tag" :class="{ active: selectedChildId === 0 }" @click="selectChild(0)">全部</view>
              <view
                v-for="child in currentChildren"
                :key="child.id"
                class="child-tag"
                :class="{ active: selectedChildId === child.id }"
                @click="selectChild(child.id)"
              >{{ child.name }}</view>
            </view>
          </scroll-view>
          <view class="category-sort"><ProductSortPicker v-model="currentSort" @update:model-value="refreshProducts" /></view>
        </view>

        <view class="product-section">
          <view
            v-for="p in products"
            :key="p.id"
            class="product-row"
            @click="goProductDetail(p.id, $event)"
          >
            <view class="product-cover-wrap">
              <AppImage class="product-cover" :src="p.coverImage" :width="320" mode="aspectFill" fallback="/static/icons/图片.svg" />
            </view>
            <view class="product-info">
              <text class="product-name">{{ p.name }}</text>
              <text v-if="p.subtitle" class="product-subtitle">{{ p.subtitle }}</text>
              <view class="product-bottom">
                <text class="product-price">¥{{ Number(p.price || 0).toFixed(2) }}</text>
              </view>
            </view>
            <view class="row-arrow" aria-hidden="true"><image src="/static/icons/arrow-right.svg" mode="aspectFit" /></view>
          </view>
          <PageState
            v-if="productError && !products.length"
            :error="productError"
            @retry="refreshProducts"
          />
          <LoadFeedback v-else-if="productLoading" :phase="products.length ? 'more' : 'initial'" />
          <EmptyState v-else-if="!productLoading && products.length === 0" text="当前分类暂无服务" />
          <view v-if="productFinished && products.length > 0" class="loading-tip">没有更多了</view>
          <view class="bottom-space" />
        </view>
      </scroll-view>
    </view>
    <CustomTabBar :current="1" />
  </view>
</template>

<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import PageState from '@/components/PageState.vue'
import EmptyState from '@/components/EmptyState.vue'
import { clientStorage } from '@/utils/client-storage'
import AppImage from '@/components/AppImage.vue'
import { ref, computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import CustomTabBar from '@/components/CustomTabBar.vue'
import ScreenHeader from '@/components/ScreenHeader.vue'
import ProductSortPicker from '@/components/ProductSortPicker.vue'
import { useSiteStore } from '@/store/site'
import { productSortParams } from '@/utils/product-sort'
import { navigateWithSharedMedia } from '@/utils/shared-transition.mjs'
import { getCategoryTree } from '@/api/category'
import { getProductList } from '@/api/product'

const categoryTree = ref([])
const siteStore = useSiteStore()
const isNeo = computed(() => siteStore.themeId === 'neumorphism')
const selectedParentId = ref(0)
const selectedChildId = ref(0)
const loading = ref(false)

const products = ref([])
const productTotal = ref(0)
const productLoading = ref(false)
const productError = ref('')
const productFinished = ref(false)
const productPageNum = ref(1)
const currentSort = ref('default')
let productGeneration = 0

const parentCategories = computed(() => categoryTree.value)
const currentChildren = computed(() => {
  const parent = categoryTree.value.find(c => c.id === selectedParentId.value)
  return parent?.children || []
})
const activeCategoryTitle = computed(() => {
  if (selectedChildId.value) {
    const child = currentChildren.value.find(c => c.id === selectedChildId.value)
    if (child?.name) return child.name
  }
  if (selectedParentId.value) {
    const parent = parentCategories.value.find(c => c.id === selectedParentId.value)
    if (parent?.name) return parent.name
  }
  return '全部服务'
})

const queryCategoryId = computed(() => selectedChildId.value || null)
const queryParentCategoryId = computed(() => (!selectedChildId.value && selectedParentId.value) ? selectedParentId.value : null)
const inited = ref(false)

onShow(async () => {
  const storedId = clientStorage.get('selectedCategoryId')
  if (storedId) clientStorage.remove('selectedCategoryId')

  if (!inited.value) {
    loading.value = true
    try {
      const res = await getCategoryTree()
      const tree = res.data || []
      categoryTree.value = tree
      if (storedId) applyStoredId(tree, Number(storedId))
      else selectedParentId.value = isNeo.value && tree.length ? tree[0].id : 0
    } catch (e) {
      categoryTree.value = []
    }
    loading.value = false
    inited.value = true
    refreshProducts()
  } else if (storedId) {
    applyStoredId(categoryTree.value, Number(storedId))
    refreshProducts()
  }
})

function applyStoredId(tree, id) {
  const isParent = tree.some(c => c.id === id)
  if (isParent) {
    selectedParentId.value = id
    selectedChildId.value = 0
  } else {
    for (const p of tree) {
      const child = (p.children || []).find(c => c.id === id)
      if (child) {
        selectedParentId.value = p.id
        selectedChildId.value = child.id
        break
      }
    }
  }
}

function selectParent(c) {
  selectedParentId.value = c ? c.id : 0
  selectedChildId.value = 0
  refreshProducts()
}
function selectChild(childId) {
  selectedChildId.value = childId
  refreshProducts()
}

function refreshProducts() {
  productGeneration++
  productLoading.value = false
  productError.value = ''
  productPageNum.value = 1
  products.value = []
  productFinished.value = false
  loadProducts()
}

async function loadProducts() {
  if (productLoading.value) return
  productLoading.value = true
  productError.value = ''
  const generation = productGeneration, page = productPageNum.value
  try {
    const params = { pageNum: page, pageSize: 10, ...productSortParams(currentSort.value) }
    if (queryCategoryId.value) params.categoryId = queryCategoryId.value
    else if (queryParentCategoryId.value) params.parentCategoryId = queryParentCategoryId.value
    const res = await getProductList(params)
    if (generation !== productGeneration) return
    const list = res.data?.records || res.data?.rows || []
    if (list.length < 10) productFinished.value = true
    products.value = page === 1 ? list : [...products.value, ...list]
    const total = Number(res.data?.total)
    productTotal.value = Number.isFinite(total) ? total : products.value.length
  } catch (e) {
    if (generation === productGeneration) {
      if (page > 1) productPageNum.value = page - 1
      else productError.value = '服务列表读取失败，请检查网络后重试。'
    }
  } finally { if (generation === productGeneration) productLoading.value = false }
}

function goProductDetail(id, event) {
  const row = event?.currentTarget
  const source = typeof row?.querySelector === 'function' ? (row.querySelector('.product-cover-wrap') || row.querySelector('.product-cover')) : null
  navigateWithSharedMedia({
    source,
    targetSelector: '[data-shared-target="product"]',
    navigate: () => new Promise(resolve => uni.navigateTo({ url: `/pages/product/detail?id=${id}`, complete: resolve }))
  })
}

function goSearch() { uni.navigateTo({ url: '/pages/product/list?focus=1' }) }
function loadMoreProducts() {
  if (!productLoading.value && !productFinished.value) {
    productPageNum.value++
    loadProducts()
  }
}
</script>

<style lang="scss" scoped>
.category-page {
  height: var(--app-page-height, 100vh);
  min-height: var(--app-page-height, 100vh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--store-bg);
}
.category-body {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.catalog-top {
  flex-shrink: 0;
  padding: 4rpx var(--store-gutter, 36rpx) 0;
}
.search-bar { margin-bottom: 20rpx; }
.search-inner {
  display: flex;
  align-items: center;
  gap: 16rpx;
  height: 84rpx;
  padding: 0 26rpx;
  border-radius: 28rpx;
  background: var(--store-surface);
}
.search-icon { width: 34rpx; height: 34rpx; flex-shrink: 0; }
.search-placeholder { color: var(--store-muted); font-size: 26rpx; }

.parent-tabs { width: 100%; white-space: nowrap; margin-bottom: 16rpx; }
.parent-tabs-inner { display: inline-flex; gap: 14rpx; padding: 2rpx 0; }
.parent-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 62rpx;
  padding: 0 26rpx;
  border-radius: 999rpx;
  background: var(--store-surface);
  color: var(--store-text);
  font-size: 25rpx;
  font-weight: 550;
  flex-shrink: 0;
  &.active {
    background: var(--store-primary);
    color: var(--store-onprimary);
    font-weight: 650;
  }
}

.children-wrap { width: 100%; white-space: nowrap; margin-bottom: 14rpx; }
.children-inner { display: inline-flex; gap: 10rpx; padding: 6rpx; border-radius: 24rpx; background: var(--store-soft); }
.child-tag {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  height: 54rpx;
  padding: 0 24rpx;
  border: 0;
  border-radius: 18rpx;
  background: transparent;
  color: var(--store-regular);
  font-size: 23rpx;
  font-weight: 500;
  white-space: nowrap;
  &.active {
    background: var(--store-surface);
    color: var(--store-text);
    font-weight: 650;
  }
}

.catalog-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  padding: 6rpx 2rpx 16rpx;
  :deep(.sort-label) {
    padding: 8rpx 0;
    background: transparent !important;
    color: var(--store-regular);
    font-size: 24rpx;
    gap: 8rpx;
  }
}
.catalog-summary {
  color: var(--store-text);
  font-size: 25rpx;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}

.main {
  flex: 1;
  min-height: 0;
  width: 100%;
  padding: 0 var(--store-gutter, 36rpx);
  box-sizing: border-box;
  overflow: hidden;
}

/* #ifdef H5 */
.main :deep(.uni-scroll-view::-webkit-scrollbar),
.main :deep(.uni-scroll-view-content::-webkit-scrollbar) { width: 0; height: 0; display: none; }
/* #endif */

.product-section { min-height: 200rpx; }
.product-row {
  display: flex;
  align-items: center;
  gap: 22rpx;
  padding: 20rpx;
  margin-bottom: 20rpx;
  border: 0;
  border-radius: 34rpx;
  background: var(--store-surface);
  overflow: hidden;
}
.product-cover-wrap {
  width: 204rpx;
  aspect-ratio: 16 / 9;
  height: 115rpx;
  flex-shrink: 0;
  border-radius: 20rpx;
  overflow: hidden;
  background: var(--store-soft);
}
.product-cover {
  display: block;
  width: 100%;
  height: 100%;
}
.product-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 8rpx;
  overflow: hidden;
}
.product-name {
  display: -webkit-box;
  overflow: hidden;
  color: var(--store-text);
  font-size: 28rpx;
  font-weight: 650;
  line-height: 1.35;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 1;
}
.product-subtitle {
  display: block;
  width: 100%;
  overflow: hidden;
  color: var(--store-regular);
  font-size: 23rpx;
  line-height: 1.4;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.product-bottom {
  display: flex;
  align-items: center;
  margin-top: 2rpx;
}
.product-price {
  color: var(--store-text);
  font-size: 32rpx;
  font-weight: 750;
  font-variant-numeric: tabular-nums;
}
.row-arrow {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 30rpx;
  height: 30rpx;
  flex-shrink: 0;
  background: transparent;
  image { width: 26rpx; height: 26rpx; }
}
.loading-tip {
  padding: 28rpx;
  color: var(--store-muted);
  font-size: 23rpx;
  text-align: center;
}
.bottom-space { height: calc(168rpx + var(--app-safe-bottom, env(safe-area-inset-bottom))); }
</style>
