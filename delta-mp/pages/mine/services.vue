<template>
  <view class="services-page">
    <ScreenHeader title="设置" back center />
    <scroll-view data-delta-content="page" scroll-y class="page-scroll" :show-scrollbar="false">
      <view class="page-content">
        <!-- #ifdef H5 -->
        <template v-if="siteStore.userThemeAllowed">
          <text class="group-heading">外观</text>
          <view class="theme-card">
            <view
              v-for="item in appearanceChoices"
              :key="item.id || 'follow'"
              class="theme-tile"
              :class="{ active: siteStore.userTheme === item.id }"
              role="button"
              :aria-pressed="siteStore.userTheme === item.id"
              @click="selectTheme(item.id)"
            >
              <image class="theme-tile-icon" :src="item.icon" mode="aspectFit" />
              <text class="theme-tile-label">{{ item.label }}</text>
            </view>
          </view>
        </template>
        <!-- #endif -->

        <text class="group-heading">账号与安全</text>
        <view class="group-card">
          <view class="menu-row" @click="goProtected('/pages/mine/security')">
            <image class="menu-icon" src="/static/icons/svc-shield-check.svg" mode="aspectFit" />
            <text class="menu-text">账号与安全</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goProtected('/pages/mine/identity')">
            <image class="menu-icon" src="/static/icons/svc-identity.svg" mode="aspectFit" />
            <text class="menu-text">实名认证</text>
            <text class="menu-state">{{ identityLabel }}</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goProtected('/pages/mine/privacy-center')">
            <image class="menu-icon" src="/static/icons/svc-lock.svg" mode="aspectFit" />
            <text class="menu-text">隐私与注销</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </view>

        <text class="group-heading">通知设置</text>
        <view class="group-card">
          <view class="menu-row" @click="goProtected('/pages/message/index')">
            <image class="menu-icon" src="/static/icons/header-bell.svg" mode="aspectFit" />
            <text class="menu-text">通知</text>
            <text v-if="systemUnread > 0" class="menu-badge">{{ systemUnread > 99 ? '99+' : systemUnread }}</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view v-if="officialWechat.isEnabled('user')" class="menu-row" @click="goProtected('/pages/wechat/binding')">
            <image class="menu-icon" src="/static/icons/svc-wechat.svg" mode="aspectFit" />
            <text class="menu-text">公众号通知</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </view>

        <text class="group-heading">权益与资产</text>
        <view class="group-card">
          <view class="menu-row" @click="goProtected('/pages/wallet/index')">
            <image class="menu-icon" src="/static/icons/svc-wallet.svg" mode="aspectFit" />
            <text class="menu-text">余额与流水</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goProtected('/pages/membership/index')">
            <image class="menu-icon" src="/static/icons/svc-crown.svg" mode="aspectFit" />
            <text class="menu-text">会员等级</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goProtected('/pages/coupons/index')">
            <image class="menu-icon" src="/static/icons/menu-coupon.svg" mode="aspectFit" />
            <text class="menu-text">优惠券</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="goProtected('/pages/invites/index')">
            <image class="menu-icon" src="/static/icons/svc-invite.svg" mode="aspectFit" />
            <text class="menu-text">邀请好友</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="go('/pages/display/index?tab=rank')">
            <image class="menu-icon" src="/static/icons/svc-rank.svg" mode="aspectFit" />
            <text class="menu-text">消费排行</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </view>

        <text class="group-heading">服务与记录</text>
        <view class="group-card">
          <view class="menu-row" @click="goProtected('/pages/mine/library')">
            <image class="menu-icon" src="/static/icons/menu-heart.svg" mode="aspectFit" />
            <text class="menu-text">收藏与关注</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="go('/pages/complaint/list')">
            <image class="menu-icon" src="/static/icons/svc-complaint.svg" mode="aspectFit" />
            <text class="menu-text">投诉记录</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view v-if="siteStore.guestCheckoutEnabled" class="menu-row" @click="go('/pages/order/lookup')">
            <image class="menu-icon" src="/static/icons/svc-doc.svg" mode="aspectFit" />
            <text class="menu-text">游客订单</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view v-if="userStore.isLoggedIn" class="menu-row" @click="goPlayer">
            <image class="menu-icon" src="/static/icons/svc-gamepad.svg" mode="aspectFit" />
            <text class="menu-text">入驻申请与进度</text>
            <text class="menu-state">{{ playerEntry.action }}</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view v-if="userStore.isLoggedIn" class="menu-row" @click="goProtected('/pages/workbench/index')">
            <image class="menu-icon" src="/static/icons/svc-clock.svg" mode="aspectFit" />
            <text class="menu-text">待办事项</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </view>

        <text class="group-heading">关于</text>
        <view class="group-card">
          <view class="menu-row" @click="go('/pages/agreement/user')">
            <image class="menu-icon" src="/static/icons/svc-doc.svg" mode="aspectFit" />
            <text class="menu-text">用户协议</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="go('/pages/agreement/privacy')">
            <image class="menu-icon" src="/static/icons/svc-shield-check.svg" mode="aspectFit" />
            <text class="menu-text">隐私政策</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="go('/pages/agreement/about')">
            <image class="menu-icon" src="/static/icons/svc-info.svg" mode="aspectFit" />
            <text class="menu-text">关于我们</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
          <view class="menu-row" @click="go('/pages-cs/login/index')">
            <image class="menu-icon" src="/static/icons/svc-user.svg" mode="aspectFit" />
            <text class="menu-text">工作人员入口</text>
            <image class="row-chevron v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </view>

        <view v-if="userStore.isLoggedIn" class="logout-card" role="button" @click="logout">
          <image class="logout-icon" src="/static/icons/svc-logout.svg" mode="aspectFit" />
          <text class="logout-text">退出登录</text>
        </view>
        <view v-else-if="userStore.isGuest" class="logout-card" role="button" @click="exitGuest">
          <image class="logout-icon" src="/static/icons/svc-logout.svg" mode="aspectFit" />
          <text class="logout-text">退出游客会话</text>
        </view>

        <TechSupportFooter />
      </view>
    </scroll-view>
  </view>
</template>

<script setup>
import { ref, computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import ScreenHeader from '@/components/ScreenHeader.vue'
import TechSupportFooter from '@/components/TechSupportFooter.vue'
import { useUserStore } from '@/store/user'
import { useSiteStore } from '@/store/site'
import { useAppStore } from '@/store/app'
import { useChatStore } from '@/store/chat'
import { useRemindStore } from '@/store/remind'
import { useOfficialWechatStore } from '@/store/official-wechat'
import { setPlayerToken } from '@/utils/auth'
import { switchToPlayerToken } from '@/api/auth'
import { getPlayerApplicationStatus } from '@/api/player'
import { getIdentityStatus } from '@/api/user'

const userStore = useUserStore()
const siteStore = useSiteStore()
const appStore = useAppStore()
const chatStore = useChatStore()
const remindStore = useRemindStore()
const officialWechat = useOfficialWechatStore()
const identityStatus = ref('')
const playerStatus = ref('')

const systemUnread = computed(() => remindStore.systemUnread)
const identityLabel = computed(() => ({ APPROVED: '已认证', PENDING: '审核中', REJECTED: '未通过', DRAFT: '待提交', NOT_SUBMITTED: '未认证' }[identityStatus.value] || '未认证'))
const appearanceChoices = computed(() => {
  const map = {
    default: { id: 'default', label: '浅色', icon: '/static/icons/svc-sun.svg' },
    dark: { id: 'dark', label: '深色', icon: '/static/icons/svc-moon.svg' }
  }
  const items = siteStore.userThemeOptions.filter(id => map[id]).map(id => map[id])
  items.push({ id: '', label: '跟随站点', icon: '/static/icons/svc-eye.svg' })
  return items
})

const playerEntry = computed(() => {
  if (!userStore.isLoggedIn) return { action: '登录' }
  if (playerStatus.value === 'ACTIVE') return { action: '已开通' }
  if (playerStatus.value === 'PENDING') return { action: '审核中' }
  if (playerStatus.value === 'FROZEN') return { action: '已冻结' }
  if (playerStatus.value === 'REJECTED') return { action: '重新申请' }
  return { action: '去申请' }
})

function selectTheme(id) { siteStore.setUserTheme(id) }

onShow(() => {
  userStore.syncSessionFromStorage()
  if (userStore.isLoggedIn) officialWechat.load('user')
  if (!userStore.token) return
  getIdentityStatus({ loading: false }).then(res => {
    identityStatus.value = res.data?.status || ''
  }).catch(() => { identityStatus.value = '' })
  loadPlayerEntry()
})

async function loadPlayerEntry() {
  try {
    const { data } = await getPlayerApplicationStatus()
    playerStatus.value = data?.status || ''
  } catch (e) {
    if (e?.data?.code === 1002 || e?.code === 1002) playerStatus.value = ''
  }
}

function go(url) {
  const tabPages = ['/pages/index/index', '/pages/category/index', '/pages/players/index', '/pages/chat/list', '/pages/mine/index']
  if (tabPages.includes(url)) uni.switchTab({ url })
  else uni.navigateTo({ url })
}
function goProtected(url) {
  if (!userStore.checkLogin()) return
  go(url)
}
function logout() { userStore.logout() }
function exitGuest() { userStore.exitGuest() }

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
    if (e?.data?.code === 1002) uni.navigateTo({ url: '/pages-player/apply/index' })
  }
}
</script>

<style lang="scss" scoped>
.services-page {
  height: var(--app-page-height, 100vh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--store-bg);
}
.page-scroll { flex: 1; height: 0; min-height: 0; width: 100%; }
.page-content {
  padding: 6rpx var(--store-gutter, 36rpx) calc(64rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  box-sizing: border-box;
}
.group-heading {
  display: block;
  padding: 32rpx 4rpx 16rpx;
  color: var(--store-text);
  font-size: 31rpx;
  font-weight: 700;
  &:first-child { padding-top: 10rpx; }
}
.theme-card {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12rpx;
  padding: 14rpx;
  border-radius: 38rpx;
  background: var(--store-surface);
}
.theme-tile {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14rpx;
  min-height: 152rpx;
  border-radius: 28rpx;
  background: transparent;
  color: var(--store-text);
  transition: background-color 180ms cubic-bezier(.22,.75,.2,1), color 180ms cubic-bezier(.22,.75,.2,1), transform 90ms ease;
  &:active { transform: scale(0.97); }
  &.active {
    background: var(--store-primary);
    color: var(--store-onprimary);
    .theme-tile-icon { filter: brightness(0) invert(1); }
    .theme-tile-label { color: var(--store-onprimary); font-weight: 650; }
  }
}
.theme-tile-icon { width: 42rpx; height: 42rpx; }
.theme-tile-label { font-size: 25rpx; font-weight: 500; color: var(--store-text); }

.group-card {
  padding: 10rpx 28rpx;
  border-radius: 38rpx;
  background: var(--store-surface);
}
.menu-row {
  display: flex;
  align-items: center;
  gap: 22rpx;
  min-height: 98rpx;
  border: 0;
}
.menu-icon { width: 42rpx; height: 42rpx; flex-shrink: 0; }
.menu-text { flex: 1; min-width: 0; color: var(--store-text); font-size: 28rpx; font-weight: 550; }
.menu-state { flex-shrink: 0; color: var(--store-muted); font-size: 24rpx; }
.menu-badge {
  flex-shrink: 0;
  min-width: 34rpx;
  height: 34rpx;
  padding: 0 10rpx;
  border-radius: 999rpx;
  background: var(--store-danger);
  color: #FFFFFF;
  font-size: 20rpx;
  font-weight: 650;
  line-height: 34rpx;
  text-align: center;
}
.row-chevron { flex-shrink: 0; width: 28rpx; height: 28rpx; opacity: 0.45; }

.logout-card {
  margin-top: 32rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 14rpx;
  height: 104rpx;
  border-radius: 38rpx;
  background: var(--store-surface);
  &:active { opacity: 0.78; transform: scale(0.99); }
}
.logout-icon {
  width: 36rpx;
  height: 36rpx;
  filter: brightness(0) saturate(100%) invert(26%) sepia(47%) saturate(2021%) hue-rotate(334deg) brightness(86%) contrast(86%);
}
.logout-text { color: var(--store-danger); font-size: 28rpx; font-weight: 650; }
:deep(.tech-support) { margin-top: 30rpx; }
</style>
