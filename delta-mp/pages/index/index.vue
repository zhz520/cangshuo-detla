<template>
  <view class="home-page tab-page">
    <ScreenHeader title="首页">
      <view
        v-if="siteStore.customerServiceHomeIconVisible"
        class="screen-icon-btn"
        role="button"
        aria-label="在线客服"
        @click="goCustomerService"
      >
        <image src="/static/icons/header-headset.svg" mode="aspectFit" />
      </view>
      <view class="screen-icon-btn" role="button" aria-label="消息通知" @click="goMessages">
        <image src="/static/icons/header-bell.svg" mode="aspectFit" />
        <view v-if="unreadCount > 0" class="screen-dot" />
      </view>
    </ScreenHeader>

    <scroll-view data-delta-content="tab" scroll-y class="home-scroll" :show-scrollbar="false">
      <view class="home-content">
        <view v-if="isNeo" class="neo-home-head">
          <text class="neo-home-kicker">PLAY BEYOND LIMITS</text>
          <text class="neo-home-title">{{ siteStore.siteName }}</text>
          <text class="neo-home-sub">{{ siteStore.subtitle }}</text>
        </view>

        <view class="search-bar" role="button" aria-label="搜索服务、打手" @click="goSearch">
          <view class="search-inner">
            <image class="search-icon" src="/static/icons/header-search.svg" mode="aspectFit" />
            <text class="search-placeholder">搜索服务、打手</text>
          </view>
        </view>

        <swiper
          v-if="banners.length"
          class="hero-card hero-swiper"
          :class="{ banner: isNeo }"
          :autoplay="!reducedMotion && (banners.length > 1)"
          :interval="4500"
          :circular="banners.length > 1"
          :indicator-dots="banners.length > 1"
          indicator-color="rgba(255,255,255,.32)"
          indicator-active-color="#FFFFFF"
        >
          <swiper-item v-for="(item, index) in banners" :key="item.id">
            <view class="hero-slide" :class="{ 'hero-feature': isStorefrontBanner(item) }" @click="onBannerClick(item)">
              <AppImage v-if="item.imageUrl" class="hero-bg" :src="item.imageUrl" :width="1080" mode="aspectFill" :eager="index === 0" />
              <view v-if="hasHeroText(item)" class="hero-shade" />
              <view v-if="hasHeroText(item)" class="hero-copy hero-copy-dark">
                <text v-if="heroCopy(item).title" class="hero-title">{{ heroCopy(item).title }}</text>
                <text v-if="heroCopy(item).subtitle" class="hero-sub">{{ heroCopy(item).subtitle }}</text>
                <view v-if="heroCopy(item).button" class="hero-action">
                  <text>{{ heroCopy(item).button }}</text>
                  <text class="hero-arrow">›</text>
                </view>
              </view>
            </view>
          </swiper-item>
        </swiper>

        <view v-else-if="!isNeo" class="hero-card hero-feature" @click="goCategoryPage">
          <AppImage class="hero-bg" :src="storefrontBanner" mode="aspectFill" eager />
          <view class="hero-shade" />
          <view class="hero-copy hero-copy-dark">
            <text class="hero-eyebrow">{{ siteStore.siteName }}</text>
            <text class="hero-title">{{ heroTitle }}</text>
            <text v-if="heroSubtitle" class="hero-sub">{{ heroSubtitle }}</text>
            <view class="hero-action">
              <text>浏览服务</text>
              <text class="hero-arrow">›</text>
            </view>
          </view>
        </view>

        <view v-if="categories.length" class="category-grid">
          <view
            v-for="cat in categories"
            :key="cat.id"
            class="category-item"
            @click="goCategory(cat.id)"
          >
            <view class="category-icon-wrap">
              <AppImage
                :width="160"
                class="category-icon"
                :class="{ 'bundled-category-icon': !cat.icon || cat.icon.startsWith('/static/') }"
                :style="{ width: (Number(cat.iconSize) || 48) + 'rpx', height: (Number(cat.iconSize) || 48) + 'rpx' }"
                :src="cat.icon || '/static/icons/header-grid.svg'"
                mode="aspectFit"
              />
            </view>
            <text class="category-name">{{ cat.name }}</text>
          </view>
        </view>

        <view v-if="notices.length" class="notice-bar" role="button" aria-label="平台公告" @click="openNoticeList">
          <view class="notice-label">
            <image class="notice-label-icon" src="/static/icons/header-megaphone.svg" mode="aspectFit" />
          </view>
          <swiper class="notice-swiper" vertical :autoplay="!reducedMotion && (notices.length > 1)" :interval="3500" :duration="400" :circular="notices.length > 1" :disable-touch="!reducedMotion">
            <swiper-item v-for="item in notices" :key="item.id">
              <view class="notice-swiper-item">
                <text class="notice-title">{{ item.title }}</text>
              </view>
            </swiper-item>
          </swiper>
          <text class="notice-more">公告 · {{ notices.length }}条 ›</text>
        </view>

        <view class="section">
          <view class="section-header">
            <scroll-view scroll-x class="recommend-tabs" :show-scrollbar="false" scroll-with-animation>
              <view
                v-for="tab in recommendTabs"
                :key="tab.id"
                class="recommend-tab"
                :class="{ active: currentRecommendCategoryId === tab.id }"
                @click="switchRecommendCategory(tab.id)"
              >
                {{ tab.name }}
              </view>
            </scroll-view>
            <view class="section-actions">
              <view class="section-more" role="button" @click="showHomeActions = true">排序 <view class="section-more-chevron" /></view>
            </view>
          </view>
          <view class="product-grid">
            <ProductCard v-for="p in recommendProducts" :key="p.id" :product="p" cover-mode="aspectFill" />
          </view>
          <PageState v-if="recommendLoading || recommendError" :phase="recommendProducts.length ? 'refresh' : 'initial'" :loading="recommendLoading" :error="recommendError" @retry="loadRecommendProducts" />
          <view v-else-if="!recommendProducts.length" class="recommend-empty" @click="goCategoryPage">
            <text>暂时没有推荐商品</text>
            <text class="recommend-empty-link">去分类页看看 ›</text>
          </view>
        </view>

        <view class="tab-page-bottom-spacer" :class="{ 'ticker-spacer': purchaseFeedEnabled && purchaseFeed.length }" />
      </view>
    </scroll-view>

    <CustomTabBar :current="0" />

    <RecentPurchaseTicker
      v-if="purchaseFeedEnabled"
      :items="purchaseFeed"
      @more="goDisplay('feed')"
    />

    <view v-if="showHomeActions" class="home-sheet-mask v3-sheet-mask" @click="showHomeActions = false">
      <view class="home-sheet v3-sheet-panel" role="dialog" aria-modal="true" aria-label="商品排序" @click.stop>
        <view class="sheet-handle" aria-hidden="true" />
        <view class="home-sheet-head">
          <text>商品排序</text>
          <view class="sheet-close-btn" role="button" aria-label="关闭排序" @click="showHomeActions = false">
            <image class="v3-icon" src="/static/icons/svc-close.svg" mode="aspectFit" />
          </view>
        </view>
        <view
          v-for="option in homeSortOptions"
          :key="option.value"
          class="home-sheet-option"
          :class="{ active: currentSort === option.value }"
          @click="chooseHomeSort(option.value)"
        >
          <text>{{ option.label }}</text>
          <text v-if="currentSort === option.value" class="home-sheet-check">✓</text>
        </view>
        <view class="home-sheet-all" role="button" @click="goCategoryPage">查看全部服务 ›</view>
      </view>
    </view>

    <view class="notice-list-mask v3-sheet-mask" v-if="showNoticeList" @click="showNoticeList = false">
      <view class="notice-list-popup v3-sheet-panel" role="dialog" aria-modal="true" aria-label="平台公告列表" @click.stop>
        <view class="sheet-handle" aria-hidden="true" />
        <view class="notice-list-header">
          <text class="notice-list-title">平台公告</text>
          <view class="sheet-close-btn" role="button" aria-label="关闭公告列表" @click="showNoticeList = false">
            <image class="v3-icon" src="/static/icons/svc-close.svg" mode="aspectFit" />
          </view>
        </view>
        <scroll-view scroll-y class="notice-list-body">
          <view
            v-for="item in notices"
            :key="item.id"
            class="notice-list-item"
            @click="openNoticeDetail(item); showNoticeList = false"
          >
            <view class="notice-list-dot" />
            <view class="notice-list-info">
              <text class="notice-list-name">{{ item.title }}</text>
              <text v-if="item.createdAt || item.createTime" class="notice-list-time">{{ formatTime(item.createdAt || item.createTime) }}</text>
            </view>
            <image class="notice-list-arrow v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </scroll-view>
      </view>
    </view>

    <view class="notice-popup v3-sheet-mask" v-if="showNoticePopup" @click="handleCloseNoticePopup">
      <view
        class="popup-content v3-sheet-panel"
        role="dialog"
        aria-modal="true"
        aria-labelledby="notice-popup-heading"
        @click.stop
      >
        <view class="sheet-handle" aria-hidden="true" />
        <view class="popup-header">
          <text id="notice-popup-heading" ref="noticeHeadingRef" tabindex="-1" class="popup-title">平台公告</text>
          <view class="sheet-close-btn popup-close" role="button" aria-label="关闭公告" @click="handleCloseNoticePopup">
            <image class="v3-icon" src="/static/icons/svc-close.svg" mode="aspectFit" />
          </view>
        </view>
        <scroll-view scroll-y class="popup-body">
          <text class="popup-meta">{{ popupCurrentIndex + 1 }} / {{ popupNotices.length }}<text v-if="currentNoticeDate"> · {{ currentNoticeDate }}</text></text>
          <text class="popup-notice-title">{{ popupNotices[popupCurrentIndex]?.title }}</text>
          <rich-text v-if="noticeHtml" :nodes="noticeHtml" />
        </scroll-view>
        <view class="popup-footer">
          <view class="popup-actions">
            <view
              v-if="popupNotices.length > 1"
              class="popup-nav-btn"
              role="button"
              @click="stepNotice"
            >{{ popupCurrentIndex < popupNotices.length - 1 ? '下一条' : '上一条' }}</view>
            <view class="popup-btn" role="button" @click="handleCloseNoticePopup">我知道了</view>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup>
import { useHomeNotices } from '@/composables/useHomeNotices'
import { useHomeRecommendations } from '@/composables/useHomeRecommendations'
import { useReducedMotion } from '@/composables/useReducedMotion'
import { clientStorage } from '@/utils/client-storage'
import AppImage from '@/components/AppImage.vue'
import { computed, nextTick, ref, watch } from 'vue'
import { onShow, onPullDownRefresh, onShareAppMessage, onShareTimeline } from '@dcloudio/uni-app'
import ProductCard from '@/components/ProductCard.vue'
import CustomTabBar from '@/components/CustomTabBar.vue'
import RecentPurchaseTicker from '@/components/RecentPurchaseTicker.vue'
import ScreenHeader from '@/components/ScreenHeader.vue'
import PageState from '@/components/PageState.vue'
import { productSortOptions, productSortParams } from '@/utils/product-sort'
import { productDescriptionHtml } from '@/utils/product-content'
import { bannerAction } from '@/utils/banner'
import { getRecommendProducts, getRecommendCategories } from '@/api/product'
import { getActiveBanners } from '@/api/banner'
import { getActiveNotices } from '@/api/notice'
import { getCategoryTree } from '@/api/category'
import { getPurchaseFeed } from '@/api/display'
import { openCustomerService } from '@/utils/customer-service'
import { useUserStore } from '@/store/user'
import { useRemindStore } from '@/store/remind'
import { useSiteStore } from '@/store/site'

const reducedMotion = useReducedMotion()
const userStore = useUserStore()
const siteStore = useSiteStore()
const remindStore = useRemindStore()
const isNeo = computed(() => siteStore.themeId === 'neumorphism')
const unreadCount = computed(() => Number(remindStore.systemUnread || 0) + Number(remindStore.messageUnread || 0))
const heroTitle = computed(() => siteStore.siteName || '')
const heroSubtitle = computed(() => siteStore.subtitle || '')
const storefrontBanner = '/static/images/home-hero-operator.jpg'
const noticeHeadingRef = ref(null)
let noticeTriggerEl = null

function heroCopy(item) {
  return {
    title: item?.title || '',
    subtitle: item?.subtitle || '',
    button: item?.buttonText || ''
  }
}
function hasHeroText(item) {
  const copy = heroCopy(item)
  return Boolean(copy.title || copy.subtitle || copy.button)
}
function isStorefrontBanner(item) {
  if (isNeo.value) return false
  if (item.imageUrl === storefrontBanner) return true
  // #ifdef H5
  try {
    const url = new URL(item.imageUrl, window.location.origin)
    return url.origin === window.location.origin && url.pathname === storefrontBanner
  } catch {}
  // #endif
  return false
}

onShareAppMessage(() => ({
  title: siteStore.siteName + ' - ' + siteStore.subtitle,
  path: '/pages/index/index'
}))
onShareTimeline(() => ({
  title: siteStore.siteName + ' - ' + siteStore.subtitle
}))

const banners = ref([])
const categories = ref([])
const purchaseFeed = ref([])
const purchaseFeedEnabled = ref(false)
const HOME_CACHE_KEY = 'home-feed-v1'
const HOME_TTL = 60000
let lastLoadedAt = 0
let lastPurchaseFeedAt = 0
try {
  const cached = clientStorage.get(HOME_CACHE_KEY)
  if (cached?.banners) banners.value = cached.banners
  if (cached?.categories) categories.value = cached.categories
  if (typeof cached?.purchaseFeedEnabled === 'boolean') purchaseFeedEnabled.value = cached.purchaseFeedEnabled
  if (Array.isArray(cached?.purchaseFeed)) purchaseFeed.value = cached.purchaseFeed
} catch (_) {}

const homeSortOptions = productSortOptions
const { recommendProducts, recommendLoading, recommendError, recommendTabs, currentRecommendCategoryId, currentSort, showHomeActions, switchRecommendCategory, chooseHomeSort, loadRecommendProducts, loadRecommendations } = useHomeRecommendations({ getRecommendProducts, getRecommendCategories, productSortParams })
const { notices, showNoticeList, popupCurrentIndex, popupNotices, showNoticePopup, noticeHtml, openNoticeDetail, closeNoticePopup, loadNotices } = useHomeNotices({ siteStore, clientStorage, getActiveNotices, productDescriptionHtml })

const currentNoticeDate = computed(() => {
  const item = popupNotices.value[popupCurrentIndex.value]
  const raw = item?.createdAt || item?.createTime
  if (!raw) return ''
  const d = new Date(String(raw).replace(' ', 'T'))
  if (Number.isNaN(d.getTime())) return ''
  return `${d.getFullYear()}年${d.getMonth() + 1}月${d.getDate()}日`
})

// Focus dialog heading (never the close X button) and restore focus cleanly on close.
watch(showNoticePopup, async (open) => {
  // #ifdef H5
  if (open) {
    noticeTriggerEl = document.activeElement instanceof HTMLElement ? document.activeElement : null
    await nextTick()
    const heading = document.getElementById('notice-popup-heading') || noticeHeadingRef.value?.$el || noticeHeadingRef.value
    heading?.focus?.({ preventScroll: true })
  } else if (noticeTriggerEl && document.contains(noticeTriggerEl)) {
    noticeTriggerEl.focus?.({ preventScroll: true })
    noticeTriggerEl = null
  }
  // #endif
})

function openNoticeList() {
  showNoticeList.value = true
}

function stepNotice() {
  if (popupCurrentIndex.value < popupNotices.value.length - 1) popupCurrentIndex.value++
  else if (popupCurrentIndex.value > 0) popupCurrentIndex.value--
}

function handleCloseNoticePopup() {
  closeNoticePopup()
}

function formatTime(t) {
  if (!t) return ''
  const d = new Date(String(t).replace(' ', 'T'))
  if (Number.isNaN(d.getTime())) return ''
  return `${d.getMonth() + 1}-${d.getDate()}`
}

async function loadData({ force = false } = {}) {
  if (!force && lastLoadedAt && Date.now() - lastLoadedAt < HOME_TTL) return
  const config = siteStore.fetchSiteConfig()
  const opts = { loading: false, silent: true }
  const bannerLoad = getActiveBanners(opts).then(res => {
    const list = res.data?.records || res.data
    banners.value = Array.isArray(list) ? list : []
  })
  const noticeLoad = loadNotices(opts, config)
  const categoryLoad = getCategoryTree(opts).then(res => {
    categories.value = Array.isArray(res.data) ? res.data.slice(0, 8) : []
  })
  const recommendLoad = loadRecommendations(opts)
  await Promise.allSettled([bannerLoad, noticeLoad, categoryLoad, recommendLoad])
  lastLoadedAt = Date.now()
  try { clientStorage.set(HOME_CACHE_KEY, { banners: banners.value, categories: categories.value, purchaseFeedEnabled: purchaseFeedEnabled.value, purchaseFeed: purchaseFeed.value, at: lastLoadedAt }) } catch (_) {}
}

onShow(() => {
  if (!lastLoadedAt || Date.now() - lastLoadedAt > HOME_TTL) loadData()
  if (!lastPurchaseFeedAt || Date.now() - lastPurchaseFeedAt > HOME_TTL) loadPurchaseFeed()
  remindStore.refreshBadges()
})

async function loadPurchaseFeed({ force = false } = {}) {
  if (!force && lastPurchaseFeedAt && Date.now() - lastPurchaseFeedAt < HOME_TTL) return
  try {
    const res = await getPurchaseFeed({ loading: false })
    purchaseFeedEnabled.value = res.data?.enabled === true
    purchaseFeed.value = Array.isArray(res.data?.items) ? res.data.items.slice(0, 20) : []
    lastPurchaseFeedAt = Date.now()
    try { clientStorage.set(HOME_CACHE_KEY, { banners: banners.value, categories: categories.value, purchaseFeedEnabled: purchaseFeedEnabled.value, purchaseFeed: purchaseFeed.value, at: lastLoadedAt || Date.now() }) } catch (_) {}
  } catch (_) {
    purchaseFeedEnabled.value = false
    purchaseFeed.value = []
  }
}

onPullDownRefresh(async () => {
  await loadData({ force: true })
  await loadPurchaseFeed({ force: true })
  uni.stopPullDownRefresh()
})

function goSearch() { uni.navigateTo({ url: '/pages/product/list?focus=1' }) }
function goCategoryPage() { showHomeActions.value = false; uni.switchTab({ url: '/pages/category/index' }) }
function goMessages() { uni.switchTab({ url: '/pages/chat/list' }) }

function onBannerClick(item) {
  const action = bannerAction(item)
  if (action.type === 'preview') {
    if (action.url) uni.previewImage({ current: action.url, urls: [action.url] })
  } else if (action.type === 'page') uni.navigateTo({ url: action.url })
  else if (action.type === 'tab') uni.switchTab({ url: action.url })
  else if (action.type === 'external') {
    // #ifdef H5
    window.location.assign(action.url)
    return
    // #endif
    uni.setClipboardData({ data: action.url, success: () => uni.showToast({ title: '链接已复制，请在浏览器打开', icon: 'none' }) })
  } else uni.showToast({ title: '跳转链接无效，请联系客服', icon: 'none' })
}

function goCategory(id) {
  if (id) clientStorage.set('selectedCategoryId', id)
  uni.switchTab({ url: '/pages/category/index' })
}
function goDisplay(tab = 'rank') { uni.navigateTo({ url: `/pages/display/index?tab=${encodeURIComponent(tab)}` }) }
async function goCustomerService() {
  try { await openCustomerService() }
  catch (e) { uni.showToast({ title: e?.msg || '连接客服失败', icon: 'none' }) }
}
</script>

<style lang="scss" scoped>
.home-page {
  height: var(--app-page-height, 100vh);
  min-height: var(--app-page-height, 100vh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--store-bg);
}
.home-scroll { flex: 1; height: 0; min-height: 0; width: 100%; }
.home-content {
  padding: 6rpx var(--store-gutter, 36rpx) calc(168rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
}
.ticker-spacer { height: 148rpx; }

.search-bar { margin: 4rpx 0 0; }
.search-inner {
  display: flex;
  align-items: center;
  gap: 16rpx;
  height: 84rpx;
  padding: 0 26rpx;
  border: 0;
  border-radius: 28rpx;
  background: var(--store-surface);
}
.search-icon { width: 34rpx; height: 34rpx; flex-shrink: 0; }
.search-placeholder { color: var(--store-muted); font-size: 26rpx; }

.hero-card {
  position: relative;
  margin-top: 22rpx;
  height: 312rpx;
  overflow: hidden;
  border-radius: 40rpx;
  background: #171719;
}
.hero-swiper { width: 100%; }
.hero-slide { position: relative; width: 100%; height: 100%; overflow: hidden; }
.hero-bg { position: absolute; inset: 0; width: 100%; height: 100%; }
.hero-shade {
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, rgba(17, 17, 19, 0.88) 0%, rgba(17, 17, 19, 0.56) 54%, rgba(17, 17, 19, 0.14) 100%);
  pointer-events: none;
}
.hero-copy {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: center;
  height: 100%;
  width: 72%;
  padding: 24rpx 28rpx;
  box-sizing: border-box;
}
.hero-eyebrow {
  font-size: 21rpx;
  color: rgba(255, 255, 255, 0.68);
  margin-bottom: 8rpx;
}
.hero-copy-dark {
  .hero-title { color: #FFFFFF; }
  .hero-sub { color: rgba(255, 255, 255, 0.76); }
}
.hero-title {
  display: block;
  color: #FFFFFF;
  font-size: 40rpx;
  font-weight: 750;
  line-height: 1.24;
  letter-spacing: -0.02em;
  overflow-wrap: anywhere;
}
.hero-sub {
  display: block;
  margin-top: 8rpx;
  color: rgba(255, 255, 255, 0.74);
  font-size: 23rpx;
  line-height: 1.45;
}
.hero-action {
  display: inline-flex;
  align-items: center;
  gap: 8rpx;
  margin-top: 22rpx;
  height: 62rpx;
  padding: 0 26rpx;
  border-radius: 999rpx;
  background: #FFFFFF;
  color: #171719;
  font-size: 24rpx;
  font-weight: 650;
}
.hero-arrow { font-size: 26rpx; line-height: 1; }

.category-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 24rpx 8rpx;
  padding: 28rpx 12rpx;
  background: var(--store-surface);
  margin: 22rpx 0 0;
  border-radius: 36rpx;
}
.category-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14rpx;
  min-width: 0;
  &:active { opacity: 0.72; }
}
.category-icon-wrap {
  display: flex;
  align-items: center;
  justify-content: center;
  background: transparent;
}
.category-icon { width: 48rpx; height: 48rpx; }
.category-name {
  max-width: 100%;
  color: var(--store-text);
  font-size: 23rpx;
  font-weight: 550;
  text-align: center;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.notice-bar {
  display: flex;
  align-items: center;
  margin: 20rpx 0 0;
  padding: 0 24rpx;
  height: 82rpx;
  background: var(--store-surface);
  border-radius: 28rpx;
  overflow: hidden;
}
.notice-label {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  margin-right: 16rpx;
  .notice-label-icon { width: 34rpx; height: 34rpx; }
}
.notice-swiper { flex: 1; min-width: 0; height: 100%; }
.notice-swiper-item { display: flex; align-items: center; height: 100%; min-width: 0; }
.notice-title {
  min-width: 0;
  font-size: 26rpx;
  font-weight: 600;
  color: var(--store-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.notice-more { flex-shrink: 0; font-size: 22rpx; color: var(--store-muted); margin-left: 16rpx; }

.section { padding: 30rpx 0 0; }
.section-header {
  display: flex;
  align-items: center;
  gap: 14rpx;
  min-width: 0;
}
.recommend-tabs { flex: 1; min-width: 0; white-space: nowrap; height: 64rpx; }
.recommend-tab {
  display: inline-flex;
  align-items: center;
  height: 60rpx;
  padding: 0 24rpx;
  font-size: 24rpx;
  color: var(--store-regular);
  background: var(--store-surface);
  border-radius: 999rpx;
  margin-right: 12rpx;
  font-weight: 500;
  &.active { color: var(--store-onprimary); background: var(--store-primary); font-weight: 650; }
}
.section-actions { display: flex; align-items: center; gap: 6rpx; flex-shrink: 0; }
.section-more {
  display: inline-flex;
  align-items: center;
  gap: 8rpx;
  height: 60rpx;
  padding: 0 18rpx;
  background: transparent;
  color: var(--store-regular);
  font-size: 24rpx;
  white-space: nowrap;
}
.section-more-chevron {
  width: 9rpx;
  height: 9rpx;
  border: solid currentColor;
  border-width: 0 2rpx 2rpx 0;
  transform: translateY(-2rpx) rotate(45deg);
}
.product-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20rpx;
  margin-top: 20rpx;
}
.recommend-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10rpx;
  padding: 56rpx 24rpx;
  margin-top: 20rpx;
  border-radius: 36rpx;
  color: var(--store-muted);
  font-size: 24rpx;
  background: var(--store-surface);
}
.recommend-empty-link { color: var(--store-text); font-weight: 650; }

/* Unified iOS bottom sheet handle & close icon button */
.sheet-handle {
  width: 72rpx;
  height: 8rpx;
  border-radius: 999rpx;
  background: var(--store-line);
  margin: 16rpx auto 8rpx;
  flex-shrink: 0;
}
.sheet-close-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: max(44px, 76rpx);
  height: max(44px, 76rpx);
  border-radius: 50%;
  background: transparent;
  image { width: 34rpx; height: 34rpx; }
  &:active { background: var(--store-soft); }
}

.home-sheet-mask {
  position: fixed;
  inset: 0;
  z-index: 998;
  display: flex;
  align-items: flex-end;
  background: rgba(17, 17, 19, 0.42);
}
.home-sheet {
  width: 100%;
  padding: 0 36rpx calc(32rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  border-radius: 52rpx 52rpx 0 0;
  background: var(--store-surface);
  box-sizing: border-box;
}
.home-sheet-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8rpx 0 12rpx;
  color: var(--store-text);
  font-size: 32rpx;
  font-weight: 700;
}
.home-sheet-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 92rpx;
  padding: 0 4rpx;
  color: var(--store-regular);
  font-size: 28rpx;
  &.active { color: var(--store-text); font-weight: 650; }
}
.home-sheet-check { color: var(--store-text); font-size: 28rpx; font-weight: 700; }
.home-sheet-all {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 92rpx;
  margin-top: 16rpx;
  border-radius: 30rpx;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-size: 28rpx;
  font-weight: 650;
}

.notice-list-mask {
  position: fixed;
  inset: 0;
  z-index: 999;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  background: rgba(17, 17, 19, 0.42);
}
.notice-list-popup {
  width: 100%;
  max-height: 74vh;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--store-surface);
  border-radius: 52rpx 52rpx 0 0;
}
.notice-list-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8rpx 20rpx 12rpx 36rpx;
  .notice-list-title { font-size: 34rpx; font-weight: 700; color: var(--store-text); }
}
.notice-list-body { height: 50vh; padding: 8rpx 0 calc(28rpx + var(--app-safe-bottom, env(safe-area-inset-bottom))); }
.notice-list-item {
  display: flex;
  align-items: center;
  min-height: 96rpx;
  padding: 20rpx 36rpx;
}
.notice-list-dot {
  width: 10rpx;
  height: 10rpx;
  border-radius: 50%;
  background: var(--store-text);
  flex-shrink: 0;
  margin-right: 20rpx;
}
.notice-list-info { flex: 1; min-width: 0; }
.notice-list-name {
  display: block;
  color: var(--store-text);
  font-size: 28rpx;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.notice-list-time { display: block; margin-top: 6rpx; color: var(--store-muted); font-size: 22rpx; }
.notice-list-arrow { flex-shrink: 0; width: 28rpx; height: 28rpx; margin-left: 12rpx; }

.notice-popup {
  position: fixed;
  inset: 0;
  z-index: 999;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  background: rgba(17, 17, 19, 0.42);
  .popup-content {
    width: 100%;
    max-width: 540px;
    max-height: 78vh;
    display: flex;
    flex-direction: column;
    overflow: hidden;
    background: var(--store-surface);
    border-radius: 52rpx 52rpx 0 0;
  }
  .popup-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 8rpx 20rpx 10rpx 36rpx;
    .popup-title { font-size: 36rpx; font-weight: 700; color: var(--store-text); outline: none; }
  }
  .popup-body {
    min-height: 0;
    max-height: 50vh;
    padding: 32rpx 32rpx 44rpx;
    .popup-meta { display: block; margin-bottom: 14rpx; color: var(--store-muted); font-size: 24rpx; }
    .popup-notice-title { display: block; margin-bottom: 20rpx; color: var(--store-text); font-size: 34rpx; font-weight: 700; line-height: 1.35; }
  }
  .popup-footer {
    flex-shrink: 0;
    padding: 32rpx 32rpx calc(28rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
    background: var(--store-surface);
    box-shadow: 0 -8rpx 24rpx rgba(0, 0, 0, 0.04);
    .popup-actions { display: flex; gap: 20rpx; align-items: center; }
    .popup-nav-btn {
      flex: 1;
      height: 92rpx;
      line-height: 92rpx;
      text-align: center;
      border-radius: 30rpx;
      background: var(--store-soft);
      color: var(--store-text);
      font-size: 28rpx;
      font-weight: 600;
    }
    .popup-btn {
      flex: 1;
      height: 92rpx;
      line-height: 92rpx;
      text-align: center;
      border-radius: 30rpx;
      background: var(--store-primary);
      color: var(--store-onprimary);
      font-size: 28rpx;
      font-weight: 650;
    }
  }
}
</style>
