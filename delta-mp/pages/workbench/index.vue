<template>
  <view class="workbench-page">
    <view class="toolbar">
      <text class="title">待办事项</text>
      <button size="mini" :disabled="saving || !store.workbenchUnread" @click="allRead">全部已读</button>
    </view>
    <view class="tabs">
      <button v-for="choice in filters" :key="choice.value" size="mini" :class="{ active: choice.value === filter }" @click="choose(choice.value)">{{ choice.label }}</button>
    </view>
    <text class="hint">已读只清除提醒，业务办结后才会从待办移除。</text>
    <LoadFeedback v-if="loading" :phase="items.length ? 'refresh' : 'initial'" />
    <view v-if="error" class="hint" @click="load">{{ error }} · 点此重试</view>
    <text v-else-if="!loading && !items.length" class="hint">暂无待办</text>
    <view v-for="item in items" :key="item.kind + ':' + item.id" class="task">
      <view class="task-copy">
        <text v-if="item.unread" class="dot" aria-label="未读" />
        <text class="task-title">{{ item.title }}</text>
        <text v-if="item.urgent" class="urgent">紧急</text>
        <text class="hint">{{ item.reference || '编号 ' + item.id }}</text>
        <text v-if="!destination(item)" class="hint">请在网页管理后台处理</text>
      </view>
      <button v-if="item.unread" size="mini" :disabled="saving" @click="seen(item)">已读</button>
      <button v-if="destination(item)" size="mini" class="active" :disabled="saving" @click="openTask(item)">去处理</button>
    </view>
    <view v-if="page > 1 || more" class="tabs">
      <button size="mini" :disabled="page <= 1 || loading" @click="page--; load()">上一页</button>
      <button size="mini" :disabled="!more || loading" @click="page++; load()">下一页</button>
    </view>
  </view>
</template>

<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import { ref, watch } from 'vue'
import { onHide, onLoad, onShow } from '@dcloudio/uni-app'
import { getTasks, readTask, acknowledgeTask, readAllTasks } from '@/api/workbench'
import { useRemindStore } from '@/store/remind'
import { getCurrentRole, getTokenByRole } from '@/utils/auth'
import { useSiteStore } from '@/store/site'
import { staffHomeUrl } from '@/utils/staff-entry'

const filters = [{ label: '全部', value: 'ALL' }, { label: '紧急', value: 'URGENT' }, { label: '未读', value: 'UNREAD' }]
const filter = ref('ALL')
const items = ref([])
const page = ref(1)
const more = ref(false)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const kind = ref('')
const store = useRemindStore()
const siteStore = useSiteStore()
let generation = 0
let visible = false
const links = {
  PAY: '/pages/order/detail?id=', CONFIRM: '/pages/order/detail?id=',
  ACCEPT: '/pages-player/order/detail?id=', START: '/pages-player/order/detail?id=',
  COMPLAINT: '/pages-cs/complaint/handle?id=', WITHDRAW: '/pages-cs/withdraw/handle?id=',
  ENROLLMENT: '/pages-cs/player/audit?id=', CHAT: '/pages-cs/chat/room?sessionId='
}
function destination(task) {
  if (task.kind === 'ASSIGN') return '/pages-cs/order/detail?id=' + encodeURIComponent(task.id)
  if (task.kind === 'REFUND') return '/pages-cs/refund/list' + (task.reference ? '?orderNo=' + encodeURIComponent(task.reference) : '')
  if (task.kind === 'RELAY' || task.kind === 'REPLACE') {
    return '/pages-cs/fulfillment/list?type=' + task.kind.toLowerCase() + '&taskId=' + encodeURIComponent(task.id)
  }
  if (task.kind === 'DEPOSIT') return '/pages-player/withdraw/index'
  if (task.kind === 'INVITE') return '/pages-player/invite/list?orderId=' + encodeURIComponent(task.reference || '')
  return links[task.kind] ? links[task.kind] + encodeURIComponent(task.id) : ''
}
async function load() {
  if (!getTokenByRole(getCurrentRole())) return
  const id = ++generation
  loading.value = true
  error.value = ''
  try {
    const { data } = await getTasks({ filter: filter.value, page: page.value, kind: kind.value })
    if (id !== generation) return
    items.value = data.tasks || []
    more.value = data.hasMore
    if (!items.value.length && page.value > 1) { page.value--; return load() }
  } catch {
    if (id === generation) error.value = '暂时无法加载'
  } finally {
    if (id === generation) loading.value = false
  }
}
onLoad(async options => {
  if (getCurrentRole() === 'cs') {
    await siteStore.fetchSiteConfig()
    const target = staffHomeUrl(siteStore.staffWebUrl)
    // #ifdef H5
    if (target) window.location.replace(target)
    // #endif
    return
  }
  const requested = String(options?.kind || '').toUpperCase()
  if (['ENROLLMENT', 'MATERIAL', 'IDENTITY', 'PRIVACY', 'RELAY', 'REPLACE', 'REFUND'].includes(requested)) {
    kind.value = requested
  }
})
function choose(value) { filter.value = value; page.value = 1; items.value = []; more.value = false; load() }
function reference({ kind, id, version }) { return { kind, id, version } }
async function mutate(fn) {
  if (saving.value) return
  saving.value = true
  try { await fn(); store.changed(); await load() }
  catch { uni.showToast({ title: '操作失败，请重试', icon: 'none' }) }
  finally { saving.value = false }
}
const seen = item => mutate(() => readTask(reference(item)))
const allRead = () => mutate(readAllTasks)
async function openTask(item) {
  const url = destination(item)
  if (!url || saving.value) return
  saving.value = true
  try { await acknowledgeTask(reference(item)); store.changed() }
  catch { /* The destination still checks access. */ }
  finally { saving.value = false }
  uni.navigateTo({ url })
}
watch(() => store.summary, () => { if (visible && !loading.value && !saving.value) load() })
onShow(() => { visible = true; store.refresh(); load() })
onHide(() => { visible = false; generation++ })
</script>

<style scoped>
.workbench-page {
  min-height: var(--app-page-height, 100vh);
  padding: 24rpx var(--store-gutter, 36rpx) 60rpx;
  background: var(--store-bg, #F5F5F6);
  box-sizing: border-box;
}
.toolbar, .tabs, .task { display: flex; align-items: center; gap: 14rpx; }
.toolbar { justify-content: space-between; margin-bottom: 12rpx; }
.toolbar button, .tabs button, .task button {
  margin: 0;
  border-radius: 999rpx;
  background: var(--store-surface);
  color: var(--store-text);
  border: 0;
  font-size: 24rpx;
  font-weight: 500;
}
.toolbar button::after, .tabs button::after, .task button::after { border: 0; }
.tabs { flex-wrap: wrap; margin: 18rpx 0; }
.title { font-size: 36rpx; font-weight: 700; color: var(--store-text); }
.task-title { font-weight: 600; color: var(--store-text); font-size: 29rpx; }
.hint { display: block; color: var(--store-muted); font-size: 24rpx; margin: 10rpx 0; }
.task {
  border-radius: 32rpx;
  background: var(--store-surface);
  box-shadow: var(--store-shadow);
  margin: 18rpx 0;
  padding: 26rpx 24rpx;
}
.task-copy { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.urgent { font-size: 22rpx; margin-left: 8rpx; color: var(--store-danger, #AE3838); font-weight: 600; }
.dot { display: inline-block; width: 12rpx; height: 12rpx; margin-right: 10rpx; background: var(--store-danger, #AE3838); border-radius: 50%; }
button.active { color: var(--store-onprimary); background: var(--store-primary); font-weight: 600; }
</style>
