<template>
  <view class="mine-page tab-page">
    <ScreenHeader title="我的">
      <view class="screen-icon-btn" role="button" aria-label="设置" @click="goSettings">
        <image src="/static/icons/header-settings.svg" mode="aspectFit" />
      </view>
    </ScreenHeader>

    <scroll-view data-delta-content="tab" scroll-y class="mine-scroll" :show-scrollbar="false">
      <view class="mine-content">
        <view class="profile-row" @click="userStore.isLoggedIn ? go('/pages/mine/profile') : goLogin()">
          <AppImage :width="240" class="avatar" :src="userStore.avatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
          <view class="profile-info">
            <text class="profile-name">{{ profileName }}</text>
            <view class="profile-meta-row">
              <text class="profile-meta">{{ profileMeta }}</text>
              <view v-if="uid" class="copy-uid" role="button" aria-label="复制UID" @click.stop="copyUid">
                <image src="/static/icons/svc-copy.svg" mode="aspectFit" />
                <text>复制</text>
              </view>
            </view>
            <text v-if="playerStatus === 'ACTIVE'" class="profile-role">打手身份</text>
          </view>
          <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>

        <view class="balance-card" @click="goWallet">
          <view class="balance-left">
            <text class="balance-label">账户余额</text>
            <text class="balance-amount">{{ displayBalance }}</text>
            <text class="balance-hint">余额与流水</text>
          </view>
          <view class="recharge-btn" role="button" @click.stop="goRecharge">{{ userStore.isLoggedIn ? '充值' : '登录' }}</view>
        </view>

        <view class="section-head">
          <text class="section-title">我的订单</text>
          <text class="section-link" @click="goOrders">全部订单</text>
        </view>
        <view class="panel orders-panel">
          <view class="order-grid">
            <view class="order-shortcut" @click="goOrderTab('pending')">
              <view class="shortcut-icon"><image src="/static/icons/order-pending.svg" mode="aspectFit" /></view>
              <text>待支付</text>
            </view>
            <view class="order-shortcut" @click="goOrderTab('active')">
              <view class="shortcut-icon"><image src="/static/icons/order-progress.svg" mode="aspectFit" /></view>
              <text>进行中</text>
            </view>
            <view class="order-shortcut" @click="goOrderTab('completed')">
              <view class="shortcut-icon"><image src="/static/icons/order-done.svg" mode="aspectFit" /></view>
              <text>已完成</text>
            </view>
            <view class="order-shortcut" @click="goOrderTab('aftersale')">
              <view class="shortcut-icon"><image src="/static/icons/order-after.svg" mode="aspectFit" /></view>
              <text>售后</text>
            </view>
          </view>
        </view>

        <view v-if="userStore.isLoggedIn" class="panel workbench-panel" @click="goPlayer">
          <view class="menu-row">
            <image class="menu-icon" src="/static/icons/svc-gamepad.svg" mode="aspectFit" />
            <view class="menu-copy">
              <text class="menu-text">{{ playerEntry.title }}</text>
              <text class="menu-desc">{{ playerEntry.desc }}</text>
            </view>
            <text class="menu-state">{{ playerEntry.action }}</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </view>

        <view class="section-head">
          <text class="section-title">我的服务</text>
        </view>
        <view class="panel menu-panel">
          <view class="menu-row" @click="goAccount('/pages/mine/library')">
            <image class="menu-icon" src="/static/icons/menu-heart.svg" mode="aspectFit" />
            <text class="menu-text">收藏与关注</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goAccount('/pages/coupons/index')">
            <image class="menu-icon" src="/static/icons/menu-coupon.svg" mode="aspectFit" />
            <text class="menu-text">优惠券</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goAccount('/pages/membership/index')">
            <image class="menu-icon" src="/static/icons/svc-crown.svg" mode="aspectFit" />
            <text class="menu-text">会员等级</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goCustomerService">
            <image class="menu-icon" src="/static/icons/menu-service.svg" mode="aspectFit" />
            <text class="menu-text">客服中心</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goHelp">
            <image class="menu-icon" src="/static/icons/menu-help.svg" mode="aspectFit" />
            <text class="menu-text">帮助与反馈</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </view>

        <TechSupportFooter />
        <view class="tab-page-bottom-spacer" />
      </view>
    </scroll-view>
    <CustomTabBar :current="4" />
  </view>
</template>

<script setup>
import AppImage from '@/components/AppImage.vue'
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { useUserStore } from '@/store/user'
import { useSiteStore } from '@/store/site'
import { useChatStore } from '@/store/chat'
import { useAppStore } from '@/store/app'
import { getUserToken, setPlayerToken } from '@/utils/auth'
import { getWallet } from '@/api/user'
import { getPlayerApplicationStatus } from '@/api/player'
import { switchToPlayerToken } from '@/api/auth'
import { openCustomerService } from '@/utils/customer-service'
import CustomTabBar from '@/components/CustomTabBar.vue'
import ScreenHeader from '@/components/ScreenHeader.vue'
import TechSupportFooter from '@/components/TechSupportFooter.vue'

const userStore = useUserStore()
const siteStore = useSiteStore()
const chatStore = useChatStore()
const appStore = useAppStore()
const balance = ref(null)
const playerStatus = ref('')
const uid = computed(() => userStore.isLoggedIn && userStore.userInfo?.id ? String(userStore.userInfo.id) : '')
const profileName = computed(() => userStore.isLoggedIn ? userStore.nickname : (userStore.isGuest ? (userStore.guestInfo?.nickname || '游客') : '点击登录'))
const profileMeta = computed(() => {
  if (userStore.isLoggedIn) return uid.value ? 'UID · ' + uid.value : '完善资料，方便接收服务通知'
  if (userStore.isGuest) return (userStore.guestInfo?.maskedPhone || '游客会话') + ' · 点击登录正式账号'
  return '登录后查看订单和钱包'
})
const displayBalance = computed(() => {
  if (!userStore.isLoggedIn) return '¥—'
  if (balance.value === null) return '¥0.00'
  return '¥' + Number(balance.value || 0).toFixed(2)
})
const playerEntry = computed(() => {
  if (playerStatus.value === 'ACTIVE') return { title: '打手工作台', desc: '切换至打手端', action: '已开通' }
  if (playerStatus.value === 'PENDING') return { title: '打手入驻申请', desc: '审核通过后即可进入打手端', action: '审核中' }
  if (playerStatus.value === 'FROZEN') return { title: '打手账号已冻结', desc: '请联系客服处理后再接单', action: '查看' }
  if (playerStatus.value === 'REJECTED') return { title: '重新申请入驻', desc: '补充资料后可重新提交申请', action: '申请' }
  return { title: '入驻打手端', desc: '通过审核后可接单、查看收益和提现', action: '申请' }
})

let lastDashboardAt = 0
const MINE_TTL = 15000
onShow(() => {
  userStore.syncSessionFromStorage()
  const savedToken = getUserToken()
  if (savedToken && !userStore.token) userStore.token = savedToken
  if (userStore.token) {
    chatStore.fetchMessageUnreadCount()
    if (!lastDashboardAt || Date.now() - lastDashboardAt > MINE_TTL) {
      lastDashboardAt = Date.now()
      userStore.fetchProfile(true)
      getPlayerApplicationStatus().then(res => { playerStatus.value = res.data?.status || '' }).catch(() => {})
      getWallet({ loading: false }).then(res => { balance.value = Number(res.data?.balance || 0).toFixed(2) }).catch(() => {})
    }
  }
})

const TAB_PAGES = ['/pages/index/index', '/pages/category/index', '/pages/players/index', '/pages/chat/list', '/pages/mine/index']
function go(url) {
  if (TAB_PAGES.includes(url)) uni.switchTab({ url })
  else uni.navigateTo({ url })
}
function goOrders() {
  if (userStore.isLoggedIn || userStore.isGuest) return go('/pages/order/list')
  if (siteStore.guestCheckoutEnabled) return go('/pages/order/lookup')
  uni.showToast({ title: '请先登录后查看订单', icon: 'none' })
}
function goLogin() { uni.navigateTo({ url: '/pages/login/index' }) }
function goAccount(url) { if (!userStore.checkLogin()) return; go(url) }
function goSettings() { go('/pages/mine/services') }
function goWallet() { if (!userStore.isLoggedIn) return goLogin(); go('/pages/wallet/index') }
function goRecharge() { if (!userStore.isLoggedIn) return goLogin(); go('/pages/wallet/recharge') }
function goOrderTab(tab) {
  if (!userStore.isLoggedIn && !userStore.isGuest) return goOrders()
  uni.navigateTo({ url: '/pages/order/list?tab=' + encodeURIComponent(tab) })
}
function goHelp() { go('/pages/complaint/list') }
async function goPlayer() {
  if (!userStore.checkLogin()) return
  try {
    const { data } = await getPlayerApplicationStatus()
    if (!data?.registered) uni.navigateTo({ url: '/pages-player/apply/index' })
    else if (data.status === 'PENDING') uni.showToast({ title: '审核中，请耐心等待', icon: 'none' })
    else if (data.status === 'ACTIVE') {
      const res = await switchToPlayerToken()
      if (res?.data?.token) {
        setPlayerToken(res.data.token)
        chatStore.disconnect()
        appStore.switchToPlayer()
      }
    } else if (data.status === 'FROZEN') uni.showToast({ title: '接单账号已冻结，请联系客服', icon: 'none' })
    else if (data.status === 'REJECTED') uni.navigateTo({ url: '/pages-player/apply/index' })
    else uni.showToast({ title: '接单账号状态异常，请联系客服', icon: 'none' })
  } catch (e) {
    const msg = e?.data?.msg || e?.message
    if (msg) uni.showToast({ title: msg, icon: 'none' })
  }
}
function copyUid() {
  if (!uid.value) return
  uni.setClipboardData({ data: uid.value, success: () => uni.showToast({ title: 'UID已复制', icon: 'none' }) })
}
async function goCustomerService() {
  try { await openCustomerService() }
  catch (e) { uni.showToast({ title: e?.msg || '连接客服失败', icon: 'none' }) }
}
</script>

<style lang="scss" scoped>
.mine-page {
  height: var(--app-page-height, 100vh);
  min-height: var(--app-page-height, 100vh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--store-bg);
}
.mine-scroll { flex: 1; height: 0; min-height: 0; width: 100%; }
.mine-content {
  padding: 6rpx var(--store-gutter, 36rpx) calc(176rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  box-sizing: border-box;
}
.profile-row {
  display: flex;
  align-items: center;
  gap: 24rpx;
  padding: 12rpx 4rpx 30rpx;
}
.avatar {
  width: 112rpx;
  height: 112rpx;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--store-soft);
}
.profile-info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6rpx; }
.profile-name { color: var(--store-text); font-size: 36rpx; font-weight: 700; line-height: 1.25; }
.profile-meta-row { display: flex; align-items: center; gap: 12rpx; min-width: 0; }
.profile-meta { overflow: hidden; color: var(--store-muted); font-size: 24rpx; line-height: 1.4; text-overflow: ellipsis; white-space: nowrap; }
.profile-role { color: var(--store-regular); font-size: 22rpx; line-height: 1.3; }
.copy-uid { display: inline-flex; align-items: center; gap: 4rpx; flex-shrink: 0; color: var(--store-regular); font-size: 21rpx; }
.copy-uid image { width: 26rpx; height: 26rpx; }

.balance-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
  padding: 34rpx 32rpx;
  border-radius: 40rpx;
  background: #171719;
  color: #FFFFFF;
  box-sizing: border-box;
}
.balance-left { display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
.balance-label { font-size: 24rpx; color: rgba(255, 255, 255, 0.72); font-weight: 500; }
.balance-amount { font-size: 54rpx; font-weight: 750; line-height: 1.1; font-variant-numeric: tabular-nums; color: #FFFFFF; }
.balance-hint { color: rgba(255, 255, 255, 0.56); font-size: 22rpx; }
.recharge-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  min-width: 132rpx;
  height: 68rpx;
  padding: 0 28rpx;
  border-radius: 999rpx;
  background: #FFFFFF;
  color: #171719;
  font-size: 26rpx;
  font-weight: 650;
  flex-shrink: 0;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 36rpx 4rpx 16rpx;
}
.section-title { color: var(--store-text); font-size: 31rpx; font-weight: 700; }
.section-link { color: var(--store-muted); font-size: 24rpx; font-weight: 500; }

.panel {
  border: 0;
  border-radius: 38rpx;
  background: var(--store-surface);
  box-shadow: none;
}
.orders-panel { padding: 28rpx 8rpx; }
.order-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); }
.order-shortcut {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12rpx;
  padding: 6rpx 0;
  color: var(--store-text);
  font-size: 23rpx;
  font-weight: 500;
}
.shortcut-icon { display: flex; align-items: center; justify-content: center; width: 44rpx; height: 44rpx; background: transparent; }
.shortcut-icon image { width: 42rpx; height: 42rpx; }

.workbench-panel { margin-top: 24rpx; padding: 10rpx 28rpx; }
.menu-panel { padding: 10rpx 28rpx; }
.menu-row {
  display: flex;
  align-items: center;
  gap: 22rpx;
  min-height: 98rpx;
  border: 0;
}
.menu-icon { width: 42rpx; height: 42rpx; flex-shrink: 0; }
.menu-text { flex: 1; min-width: 0; color: var(--store-text); font-size: 28rpx; font-weight: 550; }
.menu-copy { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
.menu-desc { overflow: hidden; color: var(--store-muted); font-size: 22rpx; text-overflow: ellipsis; white-space: nowrap; }
.menu-state { flex-shrink: 0; color: var(--store-muted); font-size: 24rpx; }
.row-chevron { flex-shrink: 0; width: 28rpx; height: 28rpx; opacity: 0.45; }
:deep(.tech-support) { margin-top: 30rpx; }
</style>
