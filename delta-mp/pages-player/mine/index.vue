<template>
  <view class="player-mine tab-page">
    <scroll-view data-delta-content="tab" scroll-y class="mine-scroll tab-page-scroll" :show-scrollbar="false">
      <ScreenHeader title="工作台" />
      <view v-if="loadError" class="section-error-card">
        <text class="section-error-text">{{ loadError }}</text>
        <view class="section-retry-btn" @click="loadDashboard">重新加载</view>
      </view>
      <PageState v-else-if="loading && !loaded" :loading="true" />
      <PlayerOverview v-else :profile="playerStore.playerInfo" :data="homeData" @navigate="go" />
      <WorkbenchEntry />
      <!-- 在线状态 -->
      <view class="online-bar">
        <text class="online-label">接单状态</text>
        <view class="online-right">
          <text :class="['online-status-text', isOnline ? 'on' : 'off']">{{ toggling ? '正在切换…' : isOnline ? '• 在线接单中' : '○ 休息中' }}</text>
          <switch :checked="isOnline" :disabled="toggling" color="#171719" @change="onToggleOnline" />
        </view>
      </view>
      <!-- 菜单 -->
      <text class="group-heading">工作与管理</text>
      <view class="menu-list">
        <view v-if="officialWechat.isEnabled('player')" class="menu-item" @click="go('/pages/wechat/binding?role=player')">
          <image class="menu-icon v3-icon" src="/static/icons/svc-wechat.svg" mode="aspectFit" />
          <text class="menu-label">公众号消息通知</text>
          <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>
        <view class="menu-item" @click="go('/pages-player/profile/introduction')">
          <image class="menu-icon v3-icon" src="/static/icons/svc-user.svg" mode="aspectFit" />
          <text class="menu-label">我的主页管理</text>
          <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>
        <view class="menu-item" @click="go('/pages-player/withdraw/list')">
          <image class="menu-icon v3-icon" src="/static/icons/svc-doc.svg" mode="aspectFit" />
          <text class="menu-label">提现记录</text>
          <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>
        <view class="menu-item" @click="go('/pages-player/account/list')">
          <image class="menu-icon v3-icon" src="/static/icons/svc-bank.svg" mode="aspectFit" />
          <text class="menu-label">提现账户</text>
          <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>
        <view class="menu-item" @click="go('/pages-player/deposit/refund')">
          <image class="menu-icon v3-icon" src="/static/icons/svc-refund.svg" mode="aspectFit" />
          <text class="menu-label">押金退款</text>
          <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>
        <view class="menu-item" @click="go('/pages-player/invite/list')">
          <image class="menu-icon v3-icon" src="/static/icons/svc-users.svg" mode="aspectFit" />
          <text class="menu-label">邀请列表</text>
          <view v-if="remindStore.inviteCount > 0" class="badge">{{ remindStore.inviteCount > 99 ? '99+' : remindStore.inviteCount }}</view>
          <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>
        <view class="menu-item" @click="go('/pages/message/index')">
          <image class="menu-icon v3-icon" src="/static/icons/header-bell.svg" mode="aspectFit" />
          <text class="menu-label">系统通知</text>
          <view v-if="remindStore.systemUnread > 0" class="badge">{{ remindStore.systemUnread > 99 ? '99+' : remindStore.systemUnread }}</view>
          <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>
      </view>
      <!-- 待处理订单预览 -->
      <view class="section" v-if="recentOrders.length">
        <view class="section-header">
          <text class="section-title">待处理订单</text>
          <text class="more" @click="go('/pages-player/order/list')">查看全部</text>
        </view>
        <OrderCard v-for="o in recentOrders" :key="o.id" :order="o" detail-path="/pages-player/order/detail" />
      </view>
      <view class="switch-btn" @click="backToUser">返回用户端</view>
      <TechSupportFooter />
      <view class="tab-page-bottom-spacer" />
    </scroll-view>
    <CustomTabBar :current="3" />
  </view>
</template>
<script setup>
import ScreenHeader from '@/components/ScreenHeader.vue'
import WorkbenchEntry from '@/components/WorkbenchEntry.vue'
import PlayerOverview from '@/components/PlayerOverview.vue'
import PageState from '@/components/PageState.vue'
import { ref, computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import CustomTabBar from '@/components/CustomTabBar.vue'
import TechSupportFooter from '@/components/TechSupportFooter.vue'
import OrderCard from '@/components/OrderCard.vue'
import { usePlayerStore } from '@/store/player'
import { useAppStore } from '@/store/app'
import { useChatStore } from '@/store/chat'
import { useRemindStore } from '@/store/remind'
import { getPlayerHome, getMyWork, toggleOnlineStatus } from '@/api/player'
import { useOfficialWechatStore } from '@/store/official-wechat'

const playerStore = usePlayerStore()
const appStore = useAppStore()
const remindStore = useRemindStore()
const officialWechat = useOfficialWechatStore()
const homeData = ref({})
const recentOrders = ref([])
const loading = ref(false), loaded = ref(false), loadError = ref(''), toggling = ref(false)
let lastLoadedAt = 0
const DASHBOARD_TTL = 15000

const isOnline = computed(() => playerStore.playerInfo?.isOnline === 1)

onShow(() => {
  try { uni.hideHomeButton() } catch (_) {}
  officialWechat.load('player')
  remindStore.fetchPlayerRemind()
  if (!lastLoadedAt || Date.now() - lastLoadedAt > DASHBOARD_TTL) loadDashboard()
})
async function loadDashboard() {
  if (loading.value) return
  loading.value = true; loadError.value = ''
  const [home, work] = await Promise.allSettled([
    getPlayerHome({ loading: false }),
    getMyWork({ pageNum: 1, pageSize: 3, status: 'ASSIGNED' }, { loading: false }),
    playerStore.fetchProfile({ loading: false })
  ])
  if (home.status === 'fulfilled') { homeData.value = home.value.data || {}; loaded.value = true }
  else loadError.value = '工作台数据暂未获取，请检查网络后重试。'
  if (work.status === 'fulfilled') recentOrders.value = work.value.data?.records || []
  loading.value = false
  lastLoadedAt = Date.now()
}

async function onToggleOnline(e) {
  const newVal = e.detail.value
  if (toggling.value) return
  toggling.value = true
  try {
    await toggleOnlineStatus(newVal)
    if (playerStore.playerInfo) playerStore.playerInfo.isOnline = newVal ? 1 : 0
    uni.showToast({ title: newVal ? '已上线' : '已下线', icon: 'none' })
  } catch (err) {
    await playerStore.fetchProfile({ loading: false, force: true })
  } finally { toggling.value = false }
}

function go(url) {
  if (['/pages-player/hall/index', '/pages-player/order/list'].includes(url)) uni.redirectTo({ url })
  else uni.navigateTo({ url })
}
function backToUser() {
  useChatStore().disconnect()
  appStore.switchToUser()
}
</script>
<style lang="scss" scoped>
.player-mine { background: var(--store-bg, #F5F5F6); position: relative; }
.section-error-card {
  margin: 16rpx var(--store-gutter, 36rpx) 0;
  padding: 28rpx 32rpx;
  border-radius: 36rpx;
  background: var(--store-surface);
  box-shadow: var(--store-shadow);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
}
.section-error-text { flex: 1; font-size: 25rpx; color: var(--store-regular); line-height: 1.5; }
.section-retry-btn {
  flex-shrink: 0;
  padding: 12rpx 26rpx;
  border-radius: 999rpx;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-size: 24rpx;
  font-weight: 600;
}
.online-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 24rpx 32rpx;
  margin: 24rpx var(--store-gutter, 36rpx) 0;
  background: var(--store-surface);
  border-radius: 36rpx;
  box-shadow: var(--store-shadow);
}
.online-label { font-size: 29rpx; color: var(--store-text); font-weight: 600; }
.online-right { display: flex; align-items: center; gap: 16rpx; }
.online-status-text { font-size: 24rpx; color: var(--store-muted); }
.online-status-text.on { color: var(--store-text); font-weight: 600; }
.group-heading {
  display: block;
  margin: 36rpx calc(var(--store-gutter, 36rpx) + 8rpx) 16rpx;
  color: var(--store-muted);
  font-size: 24rpx;
  font-weight: 600;
}
.menu-list {
  margin: 0 var(--store-gutter, 36rpx);
  padding: 10rpx 32rpx;
  background: var(--store-surface);
  border-radius: 36rpx;
  box-shadow: var(--store-shadow);
}
.menu-item {
  display: flex;
  align-items: center;
  min-height: 98rpx;
  gap: 22rpx;
}
.menu-icon { width: 38rpx; height: 38rpx; flex-shrink: 0; }
.menu-label { flex: 1; font-size: 29rpx; font-weight: 500; color: var(--store-text); }
.arrow-icon { width: 28rpx; height: 28rpx; opacity: 0.45; flex-shrink: 0; }
.badge {
  min-width: 34rpx;
  height: 34rpx;
  line-height: 34rpx;
  padding: 0 10rpx;
  font-size: 20rpx;
  font-weight: 600;
  color: #FFFFFF;
  background: var(--store-danger, #AE3838);
  border-radius: 999rpx;
  text-align: center;
}
.section { padding: 32rpx var(--store-gutter, 36rpx) 0; }
.section-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 18rpx; padding: 0 4rpx; }
.section-title { font-size: 31rpx; font-weight: 600; color: var(--store-text); }
.more { font-size: 24rpx; color: var(--store-muted); }
.switch-btn {
  margin: 32rpx var(--store-gutter, 36rpx) 0;
  height: 92rpx;
  line-height: 92rpx;
  text-align: center;
  background: var(--store-surface);
  color: var(--store-text);
  font-size: 29rpx;
  font-weight: 600;
  border-radius: 30rpx;
  box-shadow: var(--store-shadow);
}
</style>
