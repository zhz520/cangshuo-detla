<template>
  <view class="chat-list tab-page">
    <ScreenHeader title="消息">
      <view class="screen-icon-btn" role="button" aria-label="在线客服" @click="goCustomerService">
        <image src="/static/icons/header-headset.svg" mode="aspectFit" />
      </view>
      <view class="screen-icon-btn" role="button" aria-label="系统通知" @click="goNotifications()">
        <image src="/static/icons/header-bell.svg" mode="aspectFit" />
        <view v-if="systemUnread > 0" class="screen-dot" />
      </view>
    </ScreenHeader>

    <scroll-view data-delta-content="tab" scroll-y class="session-scroll tab-page-scroll" :show-scrollbar="false">
      <view class="session-content">
        <view class="message-shortcuts">
          <view class="notice-card" @click="goNotifications()">
            <view class="notice-icon">
              <image src="/static/icons/header-bell.svg" mode="aspectFit" />
              <text v-if="systemUnread > 0" class="notice-dot" />
            </view>
            <view class="notice-copy">
              <text class="notice-title">系统通知</text>
              <text class="notice-desc">{{ systemUnread > 0 ? systemUnread + ' 条未读提醒' : '订单与账户' }}</text>
            </view>
          </view>
          <view class="notice-card" @click="goNotifications('announcements')">
            <view class="notice-icon">
              <image src="/static/icons/header-megaphone.svg" mode="aspectFit" />
            </view>
            <view class="notice-copy">
              <text class="notice-title">平台公告</text>
              <text class="notice-desc">{{ latestNotice?.title || '平台动态与规则' }}</text>
            </view>
          </view>
        </view>

        <view class="section-row">
          <text class="section-title">会话</text>
          <view class="section-actions">
            <text class="section-action" :class="{ active: unreadOnly }" @click="unreadOnly = !unreadOnly">
              {{ unreadOnly ? '显示全部' : '只看未读' }}
            </text>
            <text v-if="hasUnreadSessions" class="section-action" @click="markAllSessionsRead">全部已读</text>
          </view>
        </view>

        <PageState v-if="!sessions.length && (loading || error)" :loading="loading" :error="error" @retry="fetchList" />
        <view v-else-if="!filteredSessions.length" class="empty-session">
          <image class="empty-icon v3-icon" src="/static/icons/svc-chat.svg" mode="aspectFit" />
          <text class="empty-title">{{ unreadOnly ? '暂无未读会话' : '暂无会话' }}</text>
          <text class="empty-desc">{{ unreadOnly ? '全部消息都已阅读' : '下单后可在这里与客服或打手沟通' }}</text>
        </view>
        <view v-else class="session-list">
          <view v-for="s in filteredSessions" :key="s.id" class="session-item" @click="goRoom(s)">
            <AppImage :width="160" class="avatar" :src="s.avatar" fallback="/static/images/delta-default-avatar.png" mode="aspectFill" />
            <view class="session-info">
              <view class="top-row">
                <text class="name text-ellipsis">{{ s.targetName || s.nickname || '会话 #' + s.id }}</text>
                <text v-if="s.status === 'CLOSED' && !s.rating" class="rating-tag">待评价</text>
                <text class="time">{{ sessionTime(s.lastMessageAt) }}</text>
              </view>
              <view class="bottom-row">
                <text class="last-msg text-ellipsis">{{ s.lastMessage || '暂无消息' }}</text>
                <view v-if="s.unreadCount > 0" class="badge">{{ s.unreadCount > 99 ? '99+' : s.unreadCount }}</view>
              </view>
            </view>
            <image class="session-arrow v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
          </view>
        </view>
      </view>
    </scroll-view>
    <CustomTabBar :current="3" />
  </view>
</template>

<script setup>
import AppImage from '@/components/AppImage.vue'
import { computed, ref, watch } from 'vue'
import { onShow, onHide } from '@dcloudio/uni-app'
import PageState from '@/components/PageState.vue'
import CustomTabBar from '@/components/CustomTabBar.vue'
import ScreenHeader from '@/components/ScreenHeader.vue'
import { getSessionList, markMessageRead } from '@/api/chat'
import { getActiveNotices } from '@/api/notice'
import { openCustomerService } from '@/utils/customer-service'
import { useChatStore } from '@/store/chat'
import { useRemindStore } from '@/store/remind'

const chatStore = useChatStore()
const remindStore = useRemindStore()
const systemUnread = computed(() => remindStore.systemUnread)
const sessions = ref([])
const unreadOnly = ref(false)
const loading = ref(false), error = ref('')
const notices = ref([])
const latestNotice = computed(() => notices.value[0] || null)
const hasUnreadSessions = computed(() => sessions.value.some(item => Number(item.unreadCount || 0) > 0))
const filteredSessions = computed(() => unreadOnly.value ? sessions.value.filter(item => Number(item.unreadCount || 0) > 0) : sessions.value)

let visible = true
let lastListAt = 0
let lastNoticesAt = 0
const CHAT_LIST_TTL = 10000
onHide(() => { visible = false })

const USER_CHAT_OPTS = { chatRole: 'USER' }

async function fetchList() {
  if (loading.value || !visible) return
  loading.value = true; error.value = ''
  try {
    const res = await getSessionList({ ...USER_CHAT_OPTS, loading: false })
    sessions.value = res.data || []
    lastListAt = Date.now()
  } catch (e) { error.value = '会话加载失败，请重新加载。' }
  finally { loading.value = false }
}

onShow(async () => {
  visible = true
  chatStore.connect(USER_CHAT_OPTS)
  remindStore.refreshBadges()
  if (!lastNoticesAt || Date.now() - lastNoticesAt > CHAT_LIST_TTL) { loadNotices(); lastNoticesAt = Date.now() }
  if (!lastListAt || Date.now() - lastListAt > CHAT_LIST_TTL) await fetchList()
})

async function loadNotices() {
  try {
    const res = await getActiveNotices({ loading: false, silent: true })
    const list = res.data?.records || res.data
    notices.value = Array.isArray(list) ? list : []
  } catch (_) {
    notices.value = []
  }
}

let markingSessions = false
async function markAllSessionsRead() {
  if (markingSessions) return
  const unread = sessions.value.filter(item => Number(item.unreadCount || 0) > 0)
  if (!unread.length) {
    uni.showToast({ title: '暂无未读消息', icon: 'none' })
    return
  }
  markingSessions = true
  try {
    const results = await Promise.allSettled(unread.map(async item => {
      const count = Number(item.unreadCount) || 0
      await markMessageRead(item.id, { ...USER_CHAT_OPTS, silent: true, loading: false })
      item.unreadCount = 0
      return count
    }))
    const read = results.reduce((total, result) => total + (result.status === 'fulfilled' ? result.value : 0), 0)
    remindStore.readConfirmed('chatUnread', Math.max(0, remindStore.messageUnread - read))
    uni.showToast({ title: results.every(result => result.status === 'fulfilled') ? '已全部标为已读' : '部分会话未标记，请重试', icon: 'none' })
  } finally { markingSessions = false }
}

watch(() => chatStore.newMessage, () => {
  if (chatStore.newMessage) fetchList()
})

function sessionTime(value) {
  if (!value) return ''
  const date = new Date(String(value).replace(' ', 'T'))
  if (Number.isNaN(date.getTime())) return ''
  const now = new Date()
  const sameDay = date.getFullYear() === now.getFullYear() && date.getMonth() === now.getMonth() && date.getDate() === now.getDate()
  if (sameDay) return String(date.getHours()).padStart(2, '0') + ':' + String(date.getMinutes()).padStart(2, '0')
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1)
  if (date.getFullYear() === yesterday.getFullYear() && date.getMonth() === yesterday.getMonth() && date.getDate() === yesterday.getDate()) return '昨天'
  return String(date.getMonth() + 1).padStart(2, '0') + '-' + String(date.getDate()).padStart(2, '0')
}

function goRoom(s) { uni.navigateTo({ url: '/pages/chat/room?sessionId=' + s.id + '&name=' + encodeURIComponent(s.targetName || s.nickname || '') }) }
function goNotifications(section) { uni.navigateTo({ url: '/pages/message/index' + (section === 'announcements' ? '?section=announcements' : '') }) }
async function goCustomerService() {
  try { await openCustomerService() }
  catch (e) { uni.showToast({ title: e?.msg || '连接客服失败', icon: 'none' }) }
}
</script>

<style lang="scss" scoped>
.chat-list {
  height: var(--app-page-height, 100vh);
  min-height: var(--app-page-height, 100vh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--store-bg);
}
.session-scroll { flex: 1; height: 0; min-height: 0; width: 100%; }
.session-content {
  padding: 6rpx var(--store-gutter, 36rpx) calc(168rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  box-sizing: border-box;
}
.message-shortcuts {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20rpx;
  margin-bottom: 32rpx;
}
.notice-card {
  display: flex;
  align-items: center;
  gap: 18rpx;
  min-width: 0;
  padding: 28rpx 24rpx;
  border-radius: 36rpx;
  background: var(--store-surface);
  box-sizing: border-box;
}
.notice-icon {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 44rpx;
  height: 44rpx;
  flex-shrink: 0;
  background: transparent;
  image { width: 42rpx; height: 42rpx; }
}
.notice-dot {
  position: absolute;
  top: -2rpx;
  right: -2rpx;
  width: 14rpx;
  height: 14rpx;
  border: 2rpx solid var(--store-surface);
  border-radius: 50%;
  background: var(--store-danger);
  box-sizing: content-box;
}
.notice-copy {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6rpx;
}
.notice-title {
  color: var(--store-text);
  font-size: 28rpx;
  font-weight: 650;
  line-height: 1.3;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.notice-desc {
  color: var(--store-muted);
  font-size: 22rpx;
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.section-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  padding: 0 4rpx 18rpx;
}
.section-title { color: var(--store-text); font-size: 31rpx; font-weight: 700; }
.section-actions { display: flex; align-items: center; gap: 24rpx; flex-shrink: 0; }
.section-action {
  color: var(--store-regular);
  font-size: 24rpx;
  font-weight: 500;
  &.active { color: var(--store-text); font-weight: 650; }
}

.session-list {
  display: flex;
  flex-direction: column;
  padding: 10rpx 24rpx;
  border-radius: 36rpx;
  background: var(--store-surface);
}
.session-item {
  display: flex;
  align-items: center;
  gap: 20rpx;
  min-height: 112rpx;
  padding: 18rpx 0;
  background: transparent;
  box-sizing: border-box;
}
.avatar {
  width: 84rpx;
  height: 84rpx;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--store-soft);
}
.session-info { flex: 1; min-width: 0; overflow: hidden; }
.top-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
  .name { flex: 1; min-width: 0; color: var(--store-text); font-size: 28rpx; font-weight: 650; }
  .time { flex-shrink: 0; color: var(--store-muted); font-size: 22rpx; font-variant-numeric: tabular-nums; }
}
.rating-tag {
  flex-shrink: 0;
  padding: 4rpx 12rpx;
  border-radius: 999rpx;
  background: var(--store-soft);
  color: var(--store-text);
  font-size: 20rpx;
  font-weight: 550;
}
.bottom-row {
  display: flex;
  align-items: center;
  gap: 12rpx;
  margin-top: 8rpx;
  .last-msg { flex: 1; min-width: 0; color: var(--store-muted); font-size: 24rpx; line-height: 1.4; }
}
.badge {
  min-width: 34rpx;
  height: 34rpx;
  padding: 0 10rpx;
  border-radius: 999rpx;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-size: 20rpx;
  font-weight: 650;
  line-height: 34rpx;
  text-align: center;
  flex-shrink: 0;
}
.session-arrow { flex-shrink: 0; width: 28rpx; height: 28rpx; opacity: 0.5; }
.empty-session {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 84rpx 28rpx;
  border-radius: 36rpx;
  background: var(--store-surface);
}
.empty-icon { width: 68rpx; height: 68rpx; }
.empty-title { margin-top: 20rpx; color: var(--store-text); font-size: 29rpx; font-weight: 650; }
.empty-desc { margin-top: 8rpx; color: var(--store-muted); font-size: 24rpx; }
</style>
