<template>
  <view class="custom-tabbar" :class="{ 'tabbar-switching': switching }" :style="{ paddingBottom: safeBottom + 'px' }">
    <view class="tabbar-content">
      <view v-if="currentIndex >= 0" class="tabbar-pill"
        :class="{ 'is-flowing': pillOffset !== 0 }" :style="pillStyle" aria-hidden="true" />
      <view
        v-for="(tab, index) in currentTabs"
        :key="tab.pagePath"
        class="tabbar-item"
        :class="{ active: currentIndex === index }"
        @click="switchTab(tab, index)"
      >
        <view class="tabbar-icon">
          <AppImage class="icon-img" :src="currentIndex === index ? tab.iconActive : tab.icon" mode="aspectFit" :eager="true" />
          <view v-if="tabBadgeCount(tab) > 0" class="badge">
            {{ tabBadgeCount(tab) > 99 ? '99+' : tabBadgeCount(tab) }}
          </view>
          <view v-else-if="tabRedDot(tab)" class="red-dot" />
        </view>
        <text class="tabbar-text">{{ tab.text }}</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import AppImage from '@/components/AppImage.vue'
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { onShow, onHide } from '@dcloudio/uni-app'
import { useAppStore } from '@/store/app'
import { useRemindStore } from '@/store/remind'
import { useSiteStore } from '@/store/site'
import { ROLE_TABS } from '@/utils/role'
import { holdTabbarScrollLock, releaseTabbarScrollLock } from '@/utils/tabbar-scroll-lock'
import { rememberTabMotion, takeTabMotion } from '@/utils/tabbar-motion-state'
// #ifdef H5
import { navigateTabWithTransition } from '@/utils/page-motion.mjs'
// #endif

const props = defineProps({
  current: { type: Number, default: 0 }
})

const appStore = useAppStore()
const remindStore = useRemindStore()
const siteStore = useSiteStore()
const safeBottom = ref(0)
let navigating = false
let flowTimer
let flowFrame
let scrollLocked = false

const baseTabs = computed(() => ROLE_TABS[appStore.role] || ROLE_TABS.user)
const currentTabs = computed(() => {
  if (appStore.role === 'user') {
    return baseTabs.value.filter(tab =>
      (!siteStore.externalCustomerServiceEnabled || tab.pagePath !== '/pages/chat/list') &&
      (siteStore.playerDirectoryEnabled || tab.pagePath !== '/pages/players/index')
    )
  }
  return baseTabs.value
})
const currentIndex = computed(() => {
  const requestedPath = baseTabs.value[props.current]?.pagePath
  return currentTabs.value.findIndex(tab => tab.pagePath === requestedPath)
})
const pillOffset = ref(0)
const switching = ref(false)
const pillStyle = computed(() => {
  const count = Math.max(1, currentTabs.value.length)
  const index = Math.max(0, currentIndex.value)
  return {
    left: ((index * 100 + 10) / count) + '%',
    width: (80 / count) + '%',
    '--tab-pill-offset': pillOffset.value + '%'
  }
})

/** 我的 tab 是否有系统消息未读（显示小红点） */
const mineRedDot = computed(() => {
  const role = appStore.role
  return remindStore.systemUnread > 0 || (role !== 'cs' && remindStore.workbenchUnread > 0)
})

function badgeCount(tab) {
  const role = appStore.role
  if (tab.text === '消息') {
    return remindStore.messageUnread
  }
  if (role === 'cs' && tab.text === '投诉') return remindStore.complaintUnread
  return 0
}

function tabBadgeCount(tab) {
  return badgeCount(tab)
}

function tabRedDot(tab) {
  if (tab.text === '我的') return mineRedDot.value
  if (appStore.role === 'cs' && tab.text === '工作台') return remindStore.workbenchUnread > 0
  return false
}

onMounted(() => {
  const windowInfo = uni.getWindowInfo()
  safeBottom.value = windowInfo.safeAreaInsets?.bottom || 0
  acquireScrollLock()
  playTabMotion()
})

onShow(() => {
  acquireScrollLock()
  playTabMotion()
})

onHide(() => {
  releaseScrollLock()
  stopTabMotion()
})

onUnmounted(() => {
  releaseScrollLock()
  stopTabMotion()
})

function playTabMotion() {
  // #ifdef H5
  const target = currentIndex.value
  const destination = currentTabs.value[target]?.pagePath
  if (!destination) return
  const motion = takeTabMotion(destination)
  if (!motion || motion.from === target || window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return
  stopTabMotion()
  const play = () => {
    flowFrame = null
    switching.value = true
    flowTimer = setTimeout(stopTabMotion, 430)
  }
  if (document.documentElement.dataset.deltaView === 'tab') {
    // Snapshots move the pill. Only start the selected icon/label feedback live.
    flowFrame = requestAnimationFrame(play)
  } else {
    const from = Math.min(currentTabs.value.length - 1, motion.from)
    // The pill covers 80% of a cell. Animate transform from the previous
    // cell without changing its layout or waiting another frame to paint it.
    pillOffset.value = (from - target) * 125
    play()
  }
  // #endif
}

function stopTabMotion() {
  // #ifdef H5
  if (flowFrame != null) cancelAnimationFrame(flowFrame)
  flowFrame = null
  clearTimeout(flowTimer)
  // #endif
  switching.value = false
  pillOffset.value = 0
}

function acquireScrollLock() {
  if (scrollLocked) return
  scrollLocked = true
  // #ifdef H5
  holdTabbarScrollLock()
  // #endif
}

function releaseScrollLock() {
  if (!scrollLocked) return
  scrollLocked = false
  // #ifdef H5
  releaseTabbarScrollLock()
  // #endif
}

const TAB_BAR_PAGES = [
  '/pages/index/index',
  '/pages/category/index',
  '/pages/players/index',
  '/pages/chat/list',
  '/pages/mine/index'
]

function switchTab(tab, index) {
  if (currentIndex.value === index || navigating) return
  navigating = true
  const complete = () => { navigating = false }
  const direction = index > currentIndex.value ? 'forward' : 'back'
  // #ifdef H5
  rememberTabMotion(currentIndex.value, tab.pagePath)
  // #endif
  if (TAB_BAR_PAGES.includes(tab.pagePath)) {
    // #ifdef H5
    const transition = navigateTabWithTransition(() => new Promise(resolve => {
      uni.switchTab({
        url: tab.pagePath,
        complete: () => {
          complete()
          resolve()
        }
      })
    }), document, window, { direction })
    transition.settled.catch(() => {}).finally(complete)
    // #endif
    // #ifndef H5
    uni.switchTab({ url: tab.pagePath, complete })
    // #endif
  } else {
    uni.redirectTo({ url: tab.pagePath, complete })
  }
}

</script>

<style lang="scss" scoped>
.custom-tabbar {
  position: fixed;
  bottom: 0;
  left: 0;
  right: 0;
  height: 110rpx;
  box-sizing: content-box;
  background: var(--store-surface);
  border-top: 1rpx solid var(--store-line);
  box-shadow: none;
  z-index: 999;
}

.tabbar-content {
  position: relative;
  display: flex;
  align-items: center;
  height: 110rpx;
}

.tabbar-pill {
  position: absolute;
  bottom: 10rpx;
  height: 84rpx;
  border-radius: 28rpx;
  background: rgba(23, 25, 28, .075);
  pointer-events: none;
  transform-origin: center;
  z-index: 0;
  &.is-flowing { animation: tab-pill-flow 420ms var(--delta-motion-ease) both; }
}
@supports (background: color-mix(in srgb, white 10%, transparent)) {
  .tabbar-pill { background: color-mix(in srgb, var(--store-text) 10%, transparent); }
}
html[data-theme='dark'] .tabbar-pill { background: rgba(255,255,255,.12); }
html[data-theme='neumorphism'] .tabbar-pill { background: var(--store-soft); box-shadow: inset 0 2rpx 5rpx rgba(255,255,255,.7), 0 2rpx 6rpx rgba(23,25,28,.08); }

.tabbar-item {
  z-index: 1;
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  position: relative;

  .tabbar-icon {
    position: relative;

    .icon-img {
      width: 48rpx;
      height: 48rpx;
      background-color: transparent !important;
    }

    .badge {
      position: absolute;
      top: -10rpx;
      right: -20rpx;
      min-width: 32rpx;
      height: 32rpx;
      line-height: 32rpx;
      padding: 0 8rpx;
      font-size: 20rpx;
      color: #fff;
      background: #d44955;
      border-radius: 32rpx;
      text-align: center;
    }
    .red-dot {
      position: absolute;
      top: -4rpx;
      right: -4rpx;
      width: 16rpx;
      height: 16rpx;
      background: #d44955;
      border-radius: 50%;
      border: 2rpx solid #fff;
    }
  }

  .tabbar-text {
    font-size: 20rpx;
    color: var(--store-muted);
    margin-top: 4rpx;
    transition: color 320ms cubic-bezier(.2,.7,.2,1);
  }

  &.active {
    .tabbar-icon {
      color: var(--store-text);
    }
    .tabbar-text {
      color: var(--store-text);
      font-weight: bold;
    }
  }
}

.tabbar-switching .tabbar-item.active {
  .tabbar-icon { animation: tab-icon-settle 280ms var(--delta-motion-ease); }
  .tabbar-text { animation: tab-text-activate 320ms cubic-bezier(.2,.7,.2,1); }
}

@keyframes tab-text-activate {
  from { color: var(--store-muted); }
  to { color: var(--store-text); }
}
@keyframes tab-icon-settle { from { transform: scale(.92); } to { transform: scale(1); } }
@keyframes tab-pill-flow {
  from { transform: translateX(var(--tab-pill-offset)); }
  to { transform: translateX(0); }
}
</style>
