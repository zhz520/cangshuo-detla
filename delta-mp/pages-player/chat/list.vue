<template>
  <view class="chat-list tab-page">
    <scroll-view data-delta-content="tab" scroll-y class="session-scroll tab-page-scroll" :show-scrollbar="false">
      <ScreenHeader title="消息" />
      <view v-if="sessions.length" class="session-group">
        <view v-for="s in sessions" :key="s.id" class="session-item" @click="goRoom(s)">
          <AppImage :width="160" v-if="s.avatar" class="avatar" :src="s.avatar" mode="aspectFill" />
          <view v-else class="avatar avatar-placeholder">{{ firstChar(s.targetName || s.nickname || '') }}</view>
          <view class="session-info">
            <view class="top-row">
              <text class="name text-ellipsis">{{ s.targetName || s.nickname || '会话 #' + s.id }}</text>
              <text class="time">{{ formatRelativeTime(s.lastMessageAt) }}</text>
            </view>
            <view class="bottom-row">
              <text class="last-msg text-ellipsis">{{ s.lastMessage || '暂无消息' }}</text>
              <view v-if="s.unreadCount > 0" class="badge">{{ s.unreadCount > 99 ? '99+' : s.unreadCount }}</view>
            </view>
          </view>
        </view>
      </view>
      <PageState :loading="loading && !sessions.length" :error="error" :empty="!loading && !error && !sessions.length" empty-text="暂无会话" @retry="fetchList" />
      <view class="tab-page-bottom-spacer" />
    </scroll-view>
    <CustomTabBar :current="2" />
  </view>
</template>
<script setup>
import ScreenHeader from '@/components/ScreenHeader.vue'
import AppImage from '@/components/AppImage.vue'
import { ref, watch } from 'vue'
import { onShow, onHide } from '@dcloudio/uni-app'
import PageState from '@/components/PageState.vue'
import CustomTabBar from '@/components/CustomTabBar.vue'
import { getSessionList } from '@/api/chat'
import { useChatStore } from '@/store/chat'
import { useRemindStore } from '@/store/remind'
import { formatRelativeTime } from '@/utils/format'

const chatStore = useChatStore()
const remindStore = useRemindStore()
const sessions = ref([])
const loading = ref(false), error = ref('')
let visible = true
onHide(() => { visible = false })

async function fetchList() {
  if (loading.value || !visible) return
  loading.value = true; error.value = ''
  try {
    const res = await getSessionList({ ...PLAYER_CHAT_OPTS, loading: false })
    sessions.value = res.data || []
  } catch (e) { error.value = '会话加载失败，请重新加载。' }
  finally { loading.value = false }
}

const PLAYER_CHAT_OPTS = { chatRole: 'PLAYER' }

onShow(async () => {
  visible = true
  try { uni.hideHomeButton() } catch (_) {}
  chatStore.connect(PLAYER_CHAT_OPTS)
  chatStore.resetUnread()
  chatStore.fetchMessageUnreadCount()
  remindStore.fetchPlayerRemind()
  await fetchList()
})

watch(() => chatStore.newMessage, () => {
  if (chatStore.newMessage) fetchList()
})
function firstChar(str) { const s = (str && String(str).trim()) || ''; return s.length ? s[0] : '?' }
function goRoom(s) {
  uni.navigateTo({ url: '/pages-player/chat/room?sessionId=' + s.id + '&name=' + encodeURIComponent(s.targetName || s.nickname || '') })
}
</script>
<style lang="scss" scoped>
.chat-list {
  background: var(--store-bg, #F5F5F6);
  height: var(--app-page-height, 100vh);
  position: relative;
  overflow: hidden;
}
.session-scroll {
  height: 100%;
  position: relative;
  z-index: 1;
  box-sizing: border-box;
}
.session-group {
  margin: 12rpx var(--store-gutter, 36rpx) 0;
  padding: 10rpx 30rpx;
  background: var(--store-surface);
  border-radius: 36rpx;
  box-shadow: var(--store-shadow);
}
.session-item {
  display: flex;
  align-items: center;
  padding: 22rpx 0;
  box-sizing: border-box;
}
.avatar {
  width: 88rpx;
  height: 88rpx;
  border-radius: 50%;
  margin-right: 22rpx;
  flex-shrink: 0;
  background: var(--store-soft);
}
.avatar-placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-size: 32rpx;
  font-weight: 600;
}
.session-info { flex: 1; min-width: 0; overflow: hidden; }
.top-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  .name { font-size: 29rpx; color: var(--store-text); font-weight: 600; flex: 1; }
  .time { font-size: 22rpx; color: var(--store-muted); flex-shrink: 0; margin-left: 16rpx; }
}
.bottom-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8rpx;
  .last-msg { font-size: 24rpx; color: var(--store-muted); flex: 1; }
}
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
  flex-shrink: 0;
  margin-left: 16rpx;
}
</style>
