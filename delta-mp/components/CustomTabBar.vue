<template>
  <view class="custom-tabbar-shell" :style="{ paddingBottom: safeBottom + 'px' }">
    <view class="custom-tabbar" :class="{ 'tabbar-switching': switching }">
      <view class="tabbar-content">
        <view
          v-if="currentIndex >= 0"
          class="tabbar-pill"
          :class="{ 'is-flowing': pillOffset !== 0 }"
          :style="pillStyle"
          aria-hidden="true"
        />
        <view
          v-for="(tab, index) in currentTabs"
          :key="tab.pagePath"
          class="tabbar-item"
          :class="{ active: currentIndex === index }"
          role="tab"
          :aria-selected="currentIndex === index"
          :aria-label="tab.text"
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
  const cell = 100 / count
  return {
    left: (index * cell + cell * 0.04) + '%',
    width: (cell * 0.92) + '%',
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
  if (tab.text === '消息') return remindStore.messageUnread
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
    flowTimer = setTimeout(stopTabMotion, 260)
  }
  if (document.documentElement.dataset.deltaView === 'tab') {
    flowFrame = requestAnimationFrame(play)
  } else {
    const from = Math.min(currentTabs.value.length - 1, motion.from)
    pillOffset.value = (from - target) * 108.7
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
.custom-tabbar-shell {
  position: fixed;
  left: var(--app-content-left, 0px);
  right: var(--app-content-left, 0px);
  bottom: 0;
  z-index: 999;
  padding: 0 28rpx calc(18rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  pointer-events: none;
  box-sizing: border-box;
}

.custom-tabbar {
  position: relative;
  width: 100%;
  height: 118rpx;
  padding: 8rpx 10rpx;
  border-radius: 999rpx;
  background: var(--store-surface, #FFFFFF);
  box-shadow: 0 12rpx 36rpx rgba(0, 0, 0, 0.08), 0 2rpx 8rpx rgba(0, 0, 0, 0.04);
  pointer-events: auto;
  box-sizing: border-box;
}

html[data-theme='dark'] .custom-tabbar {
  background: var(--store-surface, #202022);
  box-shadow: 0 16rpx 40rpx rgba(0, 0, 0, 0.44), 0 0 0 1rpx rgba(255, 255, 255, 0.06);
}

.tabbar-content {
  position: relative;
  display: flex;
  align-items: center;
  width: 100%;
  height: 100%;
}

.tabbar-pill {
  position: absolute;
  top: 0;
  bottom: 0;
  border-radius: 999rpx;
  background: var(--store-primary, #171719);
  pointer-events: none;
  transform-origin: center;
  z-index: 0;
  &.is-flowing { animation: tab-pill-flow 220ms cubic-bezier(.22,.75,.2,1) both; }
}

html[data-theme='dark'] .tabbar-pill {
  background: var(--store-primary, #F7F7F8);
}

html[data-theme='neumorphism'] .tabbar-pill {
  background: var(--store-soft);
  box-shadow: inset 0 2rpx 5rpx rgba(255,255,255,.7), 0 2rpx 6rpx rgba(23,25,28,.08);
}

.tabbar-item {
  z-index: 1;
  flex: 1;
  height: 100%;
  min-height: 88rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4rpx;
  position: relative;
  border-radius: 999rpx;
  transition: transform 90ms cubic-bezier(.22,.75,.2,1);

  &:active {
    transform: scale(0.96);
    opacity: 1;
  }

  .tabbar-icon {
    position: relative;
    display: flex;
    align-items: center;
    justify-content: center;
    width: 44rpx;
    height: 44rpx;

    .icon-img {
      width: 42rpx;
      height: 42rpx;
      background-color: transparent !important;
      opacity: 1 !important;
    }

    .badge {
      position: absolute;
      top: -8rpx;
      right: -18rpx;
      min-width: 30rpx;
      height: 30rpx;
      line-height: 30rpx;
      padding: 0 7rpx;
      font-size: 18rpx;
      font-weight: 700;
      color: #fff;
      background: var(--store-danger, #AE3838);
      border-radius: 999rpx;
      text-align: center;
    }

    .red-dot {
      position: absolute;
      top: -2rpx;
      right: -4rpx;
      width: 14rpx;
      height: 14rpx;
      background: var(--store-danger, #AE3838);
      border-radius: 50%;
      border: 2rpx solid var(--store-surface, #FFFFFF);
    }
  }

  .tabbar-text {
    font-size: 20rpx;
    line-height: 1.15;
    color: var(--store-text, #171719);
    font-weight: 500;
    transition: color 180ms cubic-bezier(.22,.75,.2,1);
  }

  &.active {
    .tabbar-text {
      color: var(--store-onprimary, #FFFFFF);
      font-weight: 650;
    }
  }
}

html[data-theme='dark'] .tabbar-item .icon-img {
  filter: brightness(0) invert(0.97);
}
html[data-theme='dark'] .tabbar-item.active .icon-img {
  filter: brightness(0) !important;
}
html[data-theme='dark'] .tabbar-item.active .tabbar-text {
  color: var(--store-onprimary, #18181A) !important;
}

.tabbar-switching .tabbar-item.active {
  .tabbar-icon { animation: tab-icon-settle 200ms cubic-bezier(.22,.75,.2,1); }
}

@keyframes tab-icon-settle {
  from { transform: scale(.92); }
  to { transform: scale(1); }
}

@keyframes tab-pill-flow {
  from { transform: translateX(var(--tab-pill-offset)); }
  to { transform: translateX(0); }
}
</style>
