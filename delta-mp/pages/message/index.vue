<template>
  <view class="message-page">
    <ScreenHeader :title="announcements ? '平台公告' : '系统通知'" back center>
      <view v-if="!announcements" class="read-all" @click="markAllReadClick">全部已读</view>
    </ScreenHeader>
    <scroll-view data-delta-content="page" v-if="announcements" scroll-y class="list">
      <LoadFeedback v-if="loading && notices.length" phase="refresh" />
      <PageState v-if="(loading && !notices.length) || noticeError" :loading="loading" :error="noticeError" @retry="loadNotices" />
      <view v-else-if="!notices.length" class="empty-page">
        <image class="empty-page-icon" src="/static/icons/header-megaphone.svg" mode="aspectFit" />
        <text class="empty-page-title">暂无平台公告</text>
        <text class="empty-page-desc">平台公告发布后会显示在这里</text>
      </view>
      <view v-else>
        <view v-for="notice in notices" :key="notice.id" class="msg-item">
          <view class="msg-header" role="button" :aria-expanded="openNoticeId === notice.id" @click="openNoticeId = openNoticeId === notice.id ? null : notice.id">
            <text class="msg-title">{{ notice.title }}</text>
            <text class="notice-expand">{{ openNoticeId === notice.id ? '收起' : '展开' }}</text>
          </view>
          <text v-if="notice.createdAt || notice.createTime" class="msg-time">{{ notice.createdAt || notice.createTime }}</text>
          <rich-text v-if="openNoticeId === notice.id" class="msg-content" :nodes="productDescriptionHtml(notice.content || '')" />
        </view>
      </view>
    </scroll-view>
    <scroll-view data-delta-content="page" v-else scroll-y class="list" @scrolltolower="loadMore">
      <view v-for="m in messages" :key="m.id" class="msg-item" @click="onTap(m)">
        <view class="msg-header">
          <text class="msg-title text-ellipsis">{{ m.title }}</text>
          <text v-if="!m.isRead" class="dot"></text>
        </view>
        <text class="msg-content text-ellipsis-2">{{ m.content }}</text>
        <text class="msg-time">{{ m.createdAt }}</text>
      </view>
      <LoadFeedback v-if="loading" :phase="!messages.length ? 'initial' : pageNum > 1 ? 'more' : 'refresh'" />
      <view v-if="!loading && messages.length===0" class="empty-page">
        <image class="empty-page-icon" src="/static/icons/header-bell.svg" mode="aspectFit" />
        <text class="empty-page-title">暂无通知</text>
        <text class="empty-page-desc">订单和服务消息会显示在这里</text>
      </view>
    </scroll-view>
  </view>
</template>
<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import { clientStorage } from '@/utils/client-storage'
import { ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import ScreenHeader from '@/components/ScreenHeader.vue'
import PageState from '@/components/PageState.vue'
import { getMessageList, markRead, markAllRead } from '@/api/message'
import { getActiveNotices } from '@/api/notice'
import { productDescriptionHtml } from '@/utils/product-content'
import { useRemindStore } from '@/store/remind'
import { getCurrentRole } from '@/utils/auth'

const messages = ref([])
const pageNum = ref(1)
const loading = ref(false)
const finished = ref(false)
const announcements = ref(false)
const notices = ref([])
const noticeError = ref('')
const listError = ref('')
const marking = new Set()
const markingAll = ref(false)
const remind = useRemindStore()
const openNoticeId = ref(null)

onLoad((options) => {
  announcements.value = options?.section === 'announcements'
  if (announcements.value) loadNotices()
  else loadData()
})
onShow(() => { if (!announcements.value) useRemindStore().refresh() })
async function loadNotices() {
  loading.value = true
  noticeError.value = ''
  try {
    const res = await getActiveNotices({ loading: false, silent: true })
    const list = res.data?.records || res.data
    notices.value = Array.isArray(list) ? list : []
  } catch {
    noticeError.value = '平台公告加载失败，请重试。'
  } finally { loading.value = false }
}
async function loadData() {
  loading.value = true
  const params = { pageNum: pageNum.value, pageSize: 20 }
  try {
    const res = await getMessageList(params)
    const list = res.data?.records || []
    if (list.length < 20) finished.value = true
    messages.value = pageNum.value === 1 ? list : [...messages.value, ...list]
  } catch {
    if (pageNum.value > 1) pageNum.value--
  } finally { loading.value = false }
}
function loadMore() { if (!loading.value && !finished.value) { pageNum.value++; loadData() } }
async function onTap(m) {
  if (markingAll.value || marking.has(m.id)) return
  if (Number(m.isRead) !== 1) {
    marking.add(m.id)
    try {
      await markRead(m.id)
      m.isRead = 1
      remind.readConfirmed('systemUnread', Math.max(0, remind.systemUnread - 1))
    } catch (_) { return }
    finally { marking.delete(m.id) }
  }
  const role = getCurrentRole()
  const type = m.bizType
  const relatedId = encodeURIComponent(m.relatedId || '')
  let url = ''
  if (type === 'PRIVACY_REQUEST' && role === 'user') url = '/pages/mine/privacy-center'
  if (type === 'IDENTITY_REVIEWED' && role === 'user') url = '/pages/mine/identity'
  if (type === 'MATERIAL_REVIEWED' && role === 'player') url = '/pages-player/profile/introduction'
  if (['WITHDRAW_COMPLETED', 'WITHDRAW_REJECTED'].includes(type) && role === 'player') url = '/pages-player/withdraw/list'
  if (type === 'TEAMMATE_INVITED' && role === 'player') url = '/pages-player/invite/list?orderId=' + relatedId
  if (relatedId && type?.startsWith('ORDER_')) {
    const prefix = { user: '/pages', player: '/pages-player' }[role]
    if (prefix) url = prefix + '/order/detail?id=' + relatedId
  }
  if (url) uni.navigateTo({ url })
}

async function markAllReadClick() {
  if (marking.size || markingAll.value) return
  markingAll.value = true
  try {
    const role = clientStorage.get('app_role') || 'user'
    const userType = role === 'cs' ? 'CS' : role === 'player' ? 'PLAYER' : 'USER'
    await markAllRead(userType)
    uni.showToast({ title: '已全部标为已读', icon: 'none' })
    messages.value.forEach(m => { m.isRead = 1 })
    remind.readConfirmed('systemUnread', 0)
  } catch (e) {
    // request.js already reports the failed write.
  } finally { markingAll.value = false }
}
</script>
<style lang="scss" scoped>
.message-page { display: flex; flex-direction: column; height: var(--app-page-height, 100vh); min-height: 0; background: var(--store-bg); overflow: hidden; }
.read-all { padding: 10rpx 8rpx; color: var(--store-regular); font-size: 25rpx; font-weight: 600; }
.list { flex: 1; height: 0; min-height: 0; padding: 8rpx var(--store-gutter, 36rpx) calc(40rpx + var(--app-safe-bottom, env(safe-area-inset-bottom))); box-sizing: border-box; }
.msg-item { padding: 28rpx 30rpx; margin-top: 18rpx; background: var(--store-surface); border: 0; border-radius: 36rpx; }
.msg-header { display: flex; align-items: center; gap: 12rpx;
  .msg-title { font-size: 29rpx; font-weight: 650; color: var(--store-text); flex: 1; }
  .dot { width: 14rpx; height: 14rpx; background: var(--store-text); border-radius: 50%; flex-shrink: 0; }
}
.msg-content { font-size: 25rpx; color: var(--store-regular); line-height: 1.65; margin-top: 12rpx; display: block; }
.notice-expand { color: var(--store-text); font-size: 23rpx; font-weight: 600; flex-shrink: 0; }
.msg-time { font-size: 22rpx; color: var(--store-muted); margin-top: 10rpx; display: block; font-variant-numeric: tabular-nums; }
.empty-page { display: flex; flex-direction: column; align-items: center; padding: 96rpx 28rpx; margin-top: 18rpx; border-radius: 38rpx; background: var(--store-surface); }
.empty-page-icon { width: 72rpx; height: 72rpx; opacity: 0.9; }
.empty-page-title { margin-top: 20rpx; color: var(--store-text); font-size: 29rpx; font-weight: 650; }
.empty-page-desc { margin-top: 8rpx; color: var(--store-muted); font-size: 24rpx; }
</style>
