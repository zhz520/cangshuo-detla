<template>
  <view class="product-page">
    <view class="product-detail" v-if="product">
      <ScreenHeader class="detail-header" title="服务详情" back center>
        <view class="screen-icon-btn header-btn" role="button" aria-label="分享" @click="shareProduct">
          <image src="/static/icons/svc-share.svg" mode="aspectFit" />
        </view>
        <view class="screen-icon-btn header-btn" role="button" :aria-label="favorite ? '取消收藏' : '收藏'" @click="toggleFavorite">
          <image :src="favorite ? '/static/icons/svc-heart-filled.svg' : '/static/icons/svc-heart.svg'" mode="aspectFit" />
        </view>
      </ScreenHeader>

      <view data-delta-content="page" class="detail-body">
        <view class="banner-wrap" data-shared-target="product">
          <swiper class="banner" :autoplay="!reducedMotion && images.length > 1" :interval="4200" :circular="images.length > 1" :current="swiperIdx" @change="e => swiperIdx = e.detail.current">
            <swiper-item v-for="(img, i) in images" :key="i">
              <AppImage :src="img" mode="aspectFill" fallback="/static/icons/图片.svg" class="banner-img" :eager="i === 0" @click="previewImg(i)" />
            </swiper-item>
          </swiper>
          <view class="img-counter" v-if="images.length > 1">{{ swiperIdx + 1 }} / {{ images.length }}</view>
        </view>

        <view class="head-block">
          <text v-if="product.categoryName" class="product-category">{{ product.categoryName }}</text>
          <text class="product-name">{{ product.name }}</text>
          <text v-if="product.subtitle" class="product-subtitle">{{ product.subtitle }}</text>
          <text v-if="flashSale.active" class="flash-badge">限时秒杀 · 每账号限 1 单 · 剩余 {{ flashSale.remainingStock }} 份</text>
          <view class="price-rating-row">
            <view class="head-price">
              <text class="price-yen">¥</text>
              <text class="price-int">{{ priceInt }}</text>
              <text class="price-dec">.{{ priceDec }}</text>
            </view>
            <view class="rating-row" @click="openReviews">
              <image class="rating-star-icon v3-icon" src="/static/icons/svc-star.svg" mode="aspectFit" />
              <text class="rating-count">{{ reviewCountLabel }}</text>
              <text v-if="reviewTotal" class="rating-arrow">›</text>
            </view>
          </view>
        </view>

        <view class="info-card">
          <text class="card-title">服务信息</text>
          <view class="info-row">
            <text class="info-label">服务内容</text>
            <text class="info-value">{{ serviceContentText || '以本页服务说明为准' }}</text>
          </view>
          <view class="info-row" v-if="product.categoryName">
            <text class="info-label">服务类别</text>
            <text class="info-value">{{ product.categoryName }}</text>
          </view>
          <view class="info-row">
            <text class="info-label">已售</text>
            <text class="info-value">{{ Number(product.salesCount || 0) }} 单</text>
          </view>
          <view class="info-row">
            <text class="info-label">限购</text>
            <text class="info-value">{{ limitLabel || '不限购' }}</text>
          </view>
        </view>

        <view class="detail-card" v-if="detailHtml">
          <text class="card-title">详情与须知</text>
          <view class="rich-body"><rich-text :nodes="detailHtml" /></view>
        </view>

        <view class="review-card" id="reviews">
          <view class="review-head">
            <text class="card-title">评价<text v-if="reviewTotal" class="review-count"> ({{ reviewTotal }})</text></text>
            <text v-if="reviewTotal" class="review-more" @click="openReviews">查看全部 ›</text>
          </view>
          <view v-if="reviews.length" class="review-item">
            <AppImage class="review-avatar" :src="reviews[0].userAvatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
            <view class="review-main">
              <view class="review-top">
                <text class="review-name">{{ reviews[0].userNickname || '匿名用户' }}</text>
                <text class="review-time">{{ formatReviewDate(reviews[0].createdAt) }}</text>
              </view>
              <text class="review-stars">{{ starText(reviews[0].rating) }}</text>
              <text class="review-text">{{ reviews[0].content }}</text>
              <view v-if="parseImages(reviews[0].images).length" class="review-images">
                <AppImage v-for="(img, i) in parseImages(reviews[0].images).slice(0, 3)" :key="i" class="review-image" :src="img" mode="aspectFill" @click="previewReviewImage(reviews[0], i)" />
              </view>
            </view>
          </view>
          <view v-else class="review-empty">暂无评价，完成订单后可发表评价</view>
        </view>

        <view class="bottom-space" />
      </view>

      <view class="bottom-bar">
        <view class="bar-action" role="button" aria-label="在线客服" @click="goChat">
          <image class="bar-icon" src="/static/icons/header-headset.svg" mode="aspectFit" />
          <text>客服</text>
        </view>
        <view class="bar-action" :class="{ active: favorite }" role="button" :aria-label="favorite ? '取消收藏' : '收藏'" @click="toggleFavorite">
          <image class="bar-icon" :src="favorite ? '/static/icons/svc-heart-filled.svg' : '/static/icons/svc-heart.svg'" mode="aspectFit" />
          <text>{{ favorite ? '已收藏' : '收藏' }}</text>
        </view>
        <view v-if="siteStore.orderPurchaseEnabled" class="buy-btn" role="button" @click="goBuy">立即购买</view>
        <view v-else-if="siteStore.orderContactPurchaseEnabled" class="buy-btn contact" role="button" @click="goChat">联系客服购买</view>
        <view v-else class="buy-btn disabled" role="button">购买已暂停</view>
      </view>

      <view v-if="showReviews" class="review-sheet-mask v3-sheet-mask" @click="showReviews = false">
        <view class="review-sheet v3-sheet-panel" role="dialog" aria-modal="true" aria-label="全部评价" @click.stop>
          <view class="sheet-handle" aria-hidden="true" />
          <view class="sheet-head">
            <text class="sheet-title">全部评价<text v-if="reviewTotal"> ({{ reviewTotal }})</text></text>
            <view class="sheet-close" role="button" aria-label="关闭评价" @click="showReviews = false">
              <image class="v3-icon" src="/static/icons/svc-close.svg" mode="aspectFit" />
            </view>
          </view>
          <scroll-view scroll-y class="sheet-body">
            <view v-for="review in reviews" :key="review.id" class="review-item">
              <AppImage class="review-avatar" :src="review.userAvatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
              <view class="review-main">
                <view class="review-top">
                  <text class="review-name">{{ review.userNickname || '匿名用户' }}</text>
                  <text class="review-time">{{ formatReviewDate(review.createdAt) }}</text>
                </view>
                <text class="review-stars">{{ starText(review.rating) }}</text>
                <text class="review-text">{{ review.content }}</text>
                <view v-if="parseImages(review.images).length" class="review-images">
                  <AppImage v-for="(img, i) in parseImages(review.images).slice(0, 3)" :key="i" class="review-image" :src="img" mode="aspectFill" @click="previewReviewImage(review, i)" />
                </view>
              </view>
            </view>
            <view v-if="!reviews.length" class="review-empty">暂无评价，完成订单后可发表评价</view>
          </scroll-view>
        </view>
      </view>

      <!-- Fullscreen dark media viewer (contain, zero gray padding) -->
      <view v-if="viewerOpen" class="media-viewer" role="dialog" aria-modal="true" aria-label="商品图片预览" @click="viewerOpen = false">
        <view class="viewer-bar" @click.stop>
          <text v-if="images.length > 1" class="viewer-counter">{{ viewerIdx + 1 }} / {{ images.length }}</text>
          <view v-else />
          <view class="viewer-close" role="button" aria-label="关闭预览" @click="viewerOpen = false">
            <image class="viewer-close-icon" src="/static/icons/svc-close.svg" mode="aspectFit" />
          </view>
        </view>
        <swiper class="viewer-swiper" :current="viewerIdx" @change="e => viewerIdx = e.detail.current" @click.stop="viewerOpen = false">
          <swiper-item v-for="(img, i) in images" :key="'v-' + i" class="viewer-slide">
            <AppImage class="viewer-img" :src="img" mode="aspectFit" fallback="/static/icons/图片.svg" />
          </swiper-item>
        </swiper>
      </view>
    </view>

    <view v-else class="detail-loading-page">
      <ScreenHeader class="detail-header" title="服务详情" back center />
      <view class="detail-body">
        <PageState :loading="!loadError" variant="detail" :error="loadError" @retry="reloadProduct" />
      </view>
    </view>
  </view>
</template>

<script setup>
import { useReducedMotion } from '@/composables/useReducedMotion'
import AppImage from '@/components/AppImage.vue'
import ScreenHeader from '@/components/ScreenHeader.vue'
import PageState from '@/components/PageState.vue'
import { ref, computed } from 'vue'
import { onLoad, onShow, onShareAppMessage, onShareTimeline } from '@dcloudio/uni-app'
import { productDescriptionHtml } from '@/utils/product-content'
import { getProductRichDetail, getProductDetail, getFlashSale } from '@/api/product'
import { getReviewsByProduct } from '@/api/review'
import { openCustomerService } from '@/utils/customer-service'
import { useSiteStore } from '@/store/site'
import { useUserStore } from '@/store/user'
import { addFavorite, getFavoriteStatus, removeFavorite } from '@/api/user'

const reducedMotion = useReducedMotion()
const siteStore = useSiteStore()
const userStore = useUserStore()
const productId = ref('')
const designatedPlayerId = ref('')
const product = ref(null)
const loadError = ref('')
const flashSale = ref({ active: false })
const swiperIdx = ref(0)
const favorite = ref(false)
const favoriteBusy = ref(false)
const reviews = ref([])
const reviewTotal = ref(0)
const reviewLoading = ref(false)
const showReviews = ref(false)
const viewerOpen = ref(false)
const viewerIdx = ref(0)

onShareAppMessage(() => {
  const p = product.value
  if (!p) return { title: '服务', path: '/pages/index/index' }
  return { title: p.name + ' ¥' + Number(p.price || 0).toFixed(2), path: '/pages/product/detail?id=' + p.id, imageUrl: p.coverImage || p.image || '' }
})
onShareTimeline(() => {
  const p = product.value
  if (!p) return { title: '服务' }
  return { title: p.name + ' ¥' + Number(p.price || 0).toFixed(2), query: 'id=' + p.id, imageUrl: p.coverImage || p.image || '' }
})

const displayPrice = computed(() => flashSale.value.active ? flashSale.value.price : product.value?.price)
const priceInt = computed(() => Number(displayPrice.value || 0).toFixed(2).split('.')[0])
const priceDec = computed(() => Number(displayPrice.value || 0).toFixed(2).split('.')[1])
const ratingLabel = computed(() => Number(product.value?.avgRating || 5).toFixed(1))
const reviewCountLabel = computed(() => reviewTotal.value ? `${ratingLabel.value} · ${reviewTotal.value} 条评价` : '暂无评价')
const limitLabel = computed(() => {
  const type = Number(product.value?.perUserLimitType || 0)
  const labels = { 1: '永久限购 1 次', 2: '7 天内限购 1 次', 3: '30 天内限购 1 次', 4: '24 小时内限购 1 次' }
  if (labels[type]) return labels[type]
  return product.value?.perUserLimitEnabled === 1 && product.value?.perUserLimitCount ? '限购 ' + product.value.perUserLimitCount + ' 次' : ''
})
const serviceContentText = computed(() => String(product.value?.serviceContent || '').trim())
const detailHtml = computed(() => productDescriptionHtml(product.value?.detail || product.value?.description))
const images = computed(() => {
  if (!product.value) return []
  const raw = product.value.images
  if (!raw) return [product.value.coverImage || product.value.image]
  try {
    const arr = JSON.parse(raw)
    if (Array.isArray(arr) && arr.filter(Boolean).length) return arr.filter(Boolean)
  } catch (_) {}
  const list = String(raw).split(',').filter(Boolean)
  return list.length ? list : [product.value.coverImage || product.value.image]
})

async function fetchProduct(id) {
  loadError.value = ''
  try {
    const res = await getProductRichDetail(id)
    const d = res.data
    product.value = d.product || d
    if (d.categoryName) product.value.categoryName = d.categoryName
  } catch (_) {
    try {
      const basic = await getProductDetail(id)
      product.value = basic.data
    } catch (err) {
      loadError.value = err?.msg || '商品信息加载失败，请重试'
      return
    }
  }
  if (product.value?.id) {
    try { flashSale.value = (await getFlashSale(product.value.id)).data || { active: false } } catch { flashSale.value = { active: false } }
    await Promise.allSettled([syncFavoriteStatus(), loadReviews()])
  }
}

function reloadProduct() { if (productId.value) fetchProduct(productId.value) }

onLoad(async (opts) => {
  productId.value = opts.id || ''
  designatedPlayerId.value = opts.playerId || ''
  await fetchProduct(opts.id)
})
onShow(() => { if (product.value) syncFavoriteStatus() })

async function loadReviews() {
  if (!product.value?.id || reviewLoading.value) return
  reviewLoading.value = true
  try {
    const res = await getReviewsByProduct(product.value.id, { pageNum: 1, pageSize: 20 })
    reviews.value = res.data?.records || []
    reviewTotal.value = Number(res.data?.total ?? reviews.value.length ?? 0)
  } catch (_) {
    reviews.value = []
    reviewTotal.value = Number(product.value?.reviewCount || 0)
  } finally { reviewLoading.value = false }
}

async function syncFavoriteStatus() {
  if (!product.value?.id || !userStore.isLoggedIn) { favorite.value = false; return }
  try { favorite.value = Boolean((await getFavoriteStatus(product.value.id)).data?.favorited) } catch (_) {}
}
async function toggleFavorite() {
  if (!userStore.checkLogin() || favoriteBusy.value || !product.value?.id) return
  favoriteBusy.value = true
  try {
    if (favorite.value) await removeFavorite(product.value.id)
    else await addFavorite(product.value.id)
    favorite.value = !favorite.value
    uni.showToast({ title: favorite.value ? '已收藏' : '已取消收藏', icon: 'none' })
  } finally { favoriteBusy.value = false }
}
function previewImg(idx) {
  // #ifdef H5
  viewerIdx.value = idx
  viewerOpen.value = true
  return
  // #endif
  uni.previewImage({ urls: images.value, current: idx })
}
function parseImages(value) {
  if (!value) return []
  try { const arr = JSON.parse(value); if (Array.isArray(arr)) return arr.filter(Boolean) } catch (_) {}
  return String(value).split(',').map(item => item.trim()).filter(Boolean)
}
function previewReviewImage(review, idx) {
  const urls = parseImages(review.images)
  if (urls.length) uni.previewImage({ urls, current: idx })
}
function starText(rating) {
  const count = Math.max(0, Math.min(5, Math.round(Number(rating || 0))))
  return '★'.repeat(count) + '☆'.repeat(5 - count)
}
function formatReviewDate(value) { return value ? String(value).slice(0, 10) : '' }
function openReviews() { if (reviewTotal.value || reviews.value.length) showReviews.value = true }
async function shareProduct() {
  // #ifdef H5
  const url = window.location.origin + window.location.pathname + '#/pages/product/detail?id=' + product.value.id
  uni.setClipboardData({ data: url, success: () => uni.showToast({ title: '链接已复制，可发送给好友', icon: 'none' }) })
  return
  // #endif
  uni.showToast({ title: '请使用右上角分享', icon: 'none' })
}
async function goChat() {
  try { await openCustomerService(product.value) }
  catch (e) { uni.showToast({ title: e?.msg || '连接客服失败', icon: 'none' }) }
}
function goBuy() {
  if (!siteStore.orderPurchaseEnabled) return uni.showToast({ title: '购买功能已暂停', icon: 'none' })
  const price = displayPrice.value || 0
  const name = encodeURIComponent(product.value.name)
  const player = flashSale.value.active ? '' : designatedPlayerId.value
  uni.navigateTo({ url: '/pages/order/create?productId=' + product.value.id + '&amount=' + price + '&productName=' + name + (player ? '&playerId=' + player : '') + (flashSale.value.active ? '&flashSale=1' : '') })
}
</script>

<style lang="scss" scoped>
.product-page { min-height: var(--app-page-height, 100vh); background: var(--store-bg); }
.product-detail {
  min-height: var(--app-page-height, 100vh);
  background: var(--store-bg);
  color: var(--store-text);
  padding-bottom: calc(168rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
}
.detail-header { position: sticky; top: 0; z-index: 30; background: var(--store-bg); }
.detail-body { padding: 8rpx var(--store-gutter, 36rpx) 0; }
.detail-loading-page { min-height: var(--app-page-height, 100vh); background: var(--store-bg); }

/* Stable 16:9 hero media container prevents any layout jump on transition or load */
.banner-wrap {
  position: relative;
  width: 100%;
  aspect-ratio: 16 / 9;
  overflow: hidden;
  border-radius: 42rpx;
  background: var(--store-soft);
}
.banner { width: 100%; height: 100%; }
.banner-img { display: block; width: 100%; height: 100%; background: var(--store-soft); }
.img-counter {
  position: absolute;
  right: 22rpx;
  bottom: 20rpx;
  padding: 6rpx 18rpx;
  border-radius: 999rpx;
  background: rgba(17, 17, 19, 0.62);
  color: #FFFFFF;
  font-size: 22rpx;
  font-variant-numeric: tabular-nums;
}

.head-block { padding: 28rpx 4rpx 8rpx; }
.product-category { display: block; color: var(--store-muted); font-size: 24rpx; margin-bottom: 8rpx; }
.product-name { display: block; color: var(--store-text); font-size: 42rpx; font-weight: 700; line-height: 1.25; letter-spacing: -0.02em; }
.product-subtitle { display: block; margin-top: 10rpx; color: var(--store-regular); font-size: 26rpx; line-height: 1.45; }
.flash-badge { display: inline-flex; margin-top: 14rpx; padding: 8rpx 18rpx; border-radius: 999rpx; background: var(--store-surface); color: var(--store-text); font-size: 22rpx; font-weight: 650; }
.price-rating-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16rpx;
  margin-top: 20rpx;
}
.head-price { display: flex; align-items: baseline; color: var(--store-text); }
.price-yen { font-size: 32rpx; font-weight: 700; }
.price-int { font-size: 52rpx; font-weight: 750; line-height: 1; font-variant-numeric: tabular-nums; }
.price-dec { font-size: 32rpx; font-weight: 700; }
.rating-row { display: inline-flex; align-items: center; gap: 8rpx; color: var(--store-muted); font-size: 24rpx; }
.rating-star-icon { width: 28rpx; height: 28rpx; }
.rating-count { color: var(--store-muted); }
.rating-arrow { color: var(--store-muted); font-size: 28rpx; line-height: 1; }

.info-card, .detail-card, .review-card {
  margin-top: 24rpx;
  padding: 32rpx 30rpx;
  border-radius: 38rpx;
  background: var(--store-surface);
}
.card-title { display: block; color: var(--store-text); font-size: 31rpx; font-weight: 700; line-height: 1.3; margin-bottom: 12rpx; }
.info-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 24rpx;
  padding: 18rpx 0;
}
.info-label { flex-shrink: 0; color: var(--store-muted); font-size: 26rpx; line-height: 1.5; }
.info-value { flex: 1; min-width: 0; color: var(--store-text); font-size: 26rpx; font-weight: 600; line-height: 1.5; text-align: right; overflow-wrap: anywhere; }

.rich-body { margin-top: 10rpx; color: var(--store-regular); font-size: 26rpx; line-height: 1.75; overflow-wrap: anywhere; }
.rich-body :deep(img) { display: block; max-width: 100%; height: auto; margin: 14rpx auto; border-radius: 20rpx; }
.rich-body :deep(iframe), .rich-body :deep(script) { display: none; }

.review-head { display: flex; align-items: center; justify-content: space-between; gap: 14rpx; .card-title { margin-bottom: 0; } }
.review-count { color: var(--store-muted); font-size: 25rpx; font-weight: 500; }
.review-more { color: var(--store-regular); font-size: 24rpx; }
.review-item { display: flex; gap: 18rpx; padding-top: 24rpx; }
.review-avatar { width: 68rpx; height: 68rpx; flex-shrink: 0; border-radius: 50%; }
.review-main { flex: 1; min-width: 0; }
.review-top { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
.review-name { color: var(--store-text); font-size: 26rpx; font-weight: 650; }
.review-time { color: var(--store-muted); font-size: 22rpx; }
.review-stars { display: block; margin-top: 6rpx; color: var(--store-text); font-size: 22rpx; letter-spacing: 2rpx; }
.review-text { display: block; margin-top: 10rpx; color: var(--store-regular); font-size: 25rpx; line-height: 1.6; overflow-wrap: anywhere; }
.review-images { display: flex; gap: 12rpx; margin-top: 14rpx; }
.review-image { width: 156rpx; height: 104rpx; border-radius: 16rpx; }
.review-empty { padding: 36rpx 0 12rpx; color: var(--store-muted); font-size: 24rpx; text-align: center; }
.bottom-space { height: 24rpx; }

.bottom-bar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 40;
  display: flex;
  align-items: center;
  gap: 20rpx;
  padding: 16rpx var(--store-gutter, 36rpx) calc(16rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  background: var(--store-surface);
  box-shadow: 0 -4rpx 20rpx rgba(0, 0, 0, 0.04);
}
.bar-action {
  min-width: 88rpx;
  min-height: 88rpx;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4rpx;
  color: var(--store-text);
  font-size: 20rpx;
}
.bar-icon { width: 42rpx; height: 42rpx; }
.buy-btn {
  flex: 1;
  height: 92rpx;
  line-height: 92rpx;
  border-radius: 30rpx;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-size: 29rpx;
  font-weight: 650;
  text-align: center;
  &.disabled { background: var(--store-soft); color: var(--store-muted); }
  &.contact { background: var(--store-soft); color: var(--store-text); }
}

.sheet-handle { width: 72rpx; height: 8rpx; border-radius: 999rpx; background: var(--store-line); margin: 16rpx auto 8rpx; flex-shrink: 0; }
.review-sheet-mask { position: fixed; inset: 0; z-index: 60; display: flex; align-items: flex-end; background: rgba(17, 17, 19, 0.42); }
.review-sheet { width: 100%; max-height: 76vh; display: flex; flex-direction: column; border-radius: 52rpx 52rpx 0 0; background: var(--store-surface); overflow: hidden; }
.sheet-head { display: flex; align-items: center; justify-content: space-between; padding: 8rpx 20rpx 12rpx 36rpx; }
.sheet-title { color: var(--store-text); font-size: 32rpx; font-weight: 700; }
.sheet-close { display: inline-flex; align-items: center; justify-content: center; width: max(44px, 76rpx); height: max(44px, 76rpx); image { width: 34rpx; height: 34rpx; } }
.sheet-body { max-height: 62vh; padding: 0 36rpx calc(40rpx + var(--app-safe-bottom, env(safe-area-inset-bottom))); box-sizing: border-box; }

.media-viewer {
  position: fixed;
  inset: 0;
  z-index: 1200;
  background: #0D0D0F;
  display: flex;
  flex-direction: column;
}
.viewer-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: calc(20rpx + env(safe-area-inset-top)) 24rpx 12rpx 36rpx;
}
.viewer-counter { color: #F7F7F8; font-size: 26rpx; font-weight: 600; font-variant-numeric: tabular-nums; }
.viewer-close {
  width: max(44px, 80rpx);
  height: max(44px, 80rpx);
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.12);
}
.viewer-close-icon { width: 34rpx; height: 34rpx; filter: brightness(0) invert(1); }
.viewer-swiper { flex: 1; width: 100%; height: 0; }
.viewer-slide { display: flex; align-items: center; justify-content: center; width: 100%; height: 100%; padding: 24rpx; box-sizing: border-box; }
.viewer-img { width: 100%; height: 100%; }
</style>
