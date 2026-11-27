<template>
  <view class="invite-page">
    <view class="search-bar">
      <input v-model="keyword" placeholder="搜索接单员昵称" class="search-input" @confirm="searchTeammate" />
      <view class="search-btn" @click="searchTeammate">搜索</view>
    </view>
    <scroll-view scroll-y class="list" @scrolltolower="loadMore">
      <view v-for="p in players" :key="p.id" class="player-card">
        <AppImage :width="160" class="avatar" :src="p.avatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
        <view class="info">
          <text class="name">{{ p.nickname }}</text>
          <view class="tags">
            <text v-if="p.avgRating" class="tag">★ {{ Number(p.avgRating).toFixed(1) }}</text>
            <text class="tag">已完成{{ p.completedOrders || 0 }}单</text>
            <text class="tag" :class="{'tag-warn': p.activeOrders >= maxConcurrent}">进行中{{ p.activeOrders || 0 }}/{{ maxConcurrent }}</text>
          </view>
        </view>
        <button class="invite-btn" :disabled="sending || !!sentIds[p.id] || p.activeOrders >= maxConcurrent" @click="openInvite(p)">{{ sentIds[p.id] ? '已邀请' : '邀请' }}</button>
      </view>
      <PageState :phase="phase" :loading="loading && !players.length" :error="error" :empty="!players.length" empty-text="暂无可邀请的队友" @retry="retry" />
      <LoadFeedback v-if="players.length && loading" :phase="phase" />
      <view v-else-if="players.length && finished && !error" class="loading-tip">已显示全部队友</view>
    </scroll-view>
    <!-- 分成方式选择弹窗 -->
    <view v-if="showSplitModal" class="modal-mask" @click="closeInvite">
      <view class="modal-box" @click.stop>
        <text class="modal-title">{{ replacedTeammateId ? '更换队友' : '选择分成方式' }}</text>
        <text class="modal-sub">邀请 {{ inviteTarget?.nickname }}</text>
        <text v-if="replacedTeammateId" class="modal-sub">新队友接受后，原队友才退出本单及分成。</text>
        <view class="split-options">
          <view v-for="opt in splitOptions" :key="opt.value" class="split-opt" :class="{active: selectedSplit===opt.value}" @click="selectSplit(opt.value)">
            <text class="opt-label">{{ opt.label }}</text>
            <text class="opt-desc">{{ opt.desc }}</text>
          </view>
        </view>
        <view v-if="selectedSplit==='CUSTOM'" class="custom-input-row">
          <text class="custom-label">分成金额 (元)</text>
          <input v-model="customAmount" :disabled="sending" type="digit" placeholder="输入金额" class="custom-input" />
        </view>
        <text v-if="submitError" class="submit-error" role="alert">{{ submitError }}</text>
        <view class="modal-actions">
          <button class="modal-cancel secondary" :disabled="sending" @click="closeInvite">取消</button>
          <button class="modal-confirm" :disabled="sending" :loading="sending" @click="confirmInvite">{{ sending ? '发送中…' : replacedTeammateId ? '发送更换邀请' : '确认邀请' }}</button>
        </view>
      </view>
    </view>
  </view>
</template>
<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import AppImage from '@/components/AppImage.vue'
import { ref } from 'vue'
import { onLoad, onShow, onHide, onUnload } from '@dcloudio/uni-app'
import PageState from '@/components/PageState.vue'
import { getAvailableTeammates, inviteTeammate } from '@/api/player'
import { usePagedList } from '@/composables/usePagedList'

const orderId = ref('')
const replacedTeammateId = ref('')
const keyword = ref('')
const maxConcurrent = ref(5)
const sending = ref(false)
const submitError = ref('')
const sentIds = ref({})
let disposed = false
const { query, items: players, loading, phase, error, finished, refresh, loadMore, retry, setQuery, cancel, dispose } = usePagedList({
  pageSize: 20,
  async fetchPage({ pageNum, pageSize, query, isCurrent }) {
    if (!/^\d+$/.test(String(orderId.value))) throw new Error('缺少有效订单编号，请返回订单重新进入')
    const { data } = await getAvailableTeammates({ pageNum, pageSize, orderId: orderId.value, keyword: query }, { loading: false, silent: true })
    if (!Array.isArray(data?.players?.records)) throw new Error('队友数据异常，请重试')
    if (isCurrent() && Number(data.maxConcurrent) > 0) maxConcurrent.value = Number(data.maxConcurrent)
    return data.players
  }
})

// 分成方式相关
const showSplitModal = ref(false)
const inviteTarget = ref(null)
const selectedSplit = ref('FIFTY_FIFTY')
const customAmount = ref('')
const splitOptions = [
  { value: 'FIFTY_FIFTY', label: '五五开', desc: '平分接单员收入' },
  { value: 'FORTY_SIXTY', label: '四六开', desc: '队友40% 你拿60%' },
  { value: 'THIRTY_SEVENTY', label: '三七开', desc: '队友30% 你拿70%' },
  { value: 'CUSTOM', label: '自定义金额', desc: '指定队友分成金额' },
]

onLoad((opts) => {
  orderId.value = opts?.orderId || ''
  replacedTeammateId.value = /^\d+$/.test(String(opts?.replacedTeammateId || '')) ? String(opts.replacedTeammateId) : ''
  if (replacedTeammateId.value) uni.setNavigationBarTitle({ title: '更换队友' })
})
onShow(() => refresh())
onHide(cancel)
onUnload(() => { disposed = true; dispose() })

function searchTeammate() {
  const value = keyword.value.trim()
  return value === query.value ? refresh() : setQuery(value)
}
function closeInvite() { if (!sending.value) showSplitModal.value = false }
function selectSplit(value) { if (!sending.value) { selectedSplit.value = value; submitError.value = '' } }
function openInvite(player) {
  if (disposed || sending.value || sentIds.value[player.id]) return
  inviteTarget.value = player
  selectedSplit.value = 'FIFTY_FIFTY'
  customAmount.value = ''
  submitError.value = ''
  showSplitModal.value = true
}
async function confirmInvite() {
  if (disposed || sending.value || !inviteTarget.value || sentIds.value[inviteTarget.value.id]) return
  const targetId = inviteTarget.value.id
  const data = { inviteePlayerId: inviteTarget.value.id, splitType: selectedSplit.value }
  if (replacedTeammateId.value) data.replacedTeammateId = replacedTeammateId.value
  if (selectedSplit.value === 'CUSTOM') {
    if (!/^\d+(\.\d{1,2})?$/.test(String(customAmount.value)) || !Number.isFinite(Number(customAmount.value)) || Number(customAmount.value) <= 0) {
      return uni.showToast({ title: '请输入有效金额', icon: 'none' })
    }
    data.customAmount = Number(customAmount.value)
  }
  sending.value = true
  submitError.value = ''
  try {
    await inviteTeammate(orderId.value, data)
    if (disposed) return
    sentIds.value[targetId] = true
    showSplitModal.value = false
    if (replacedTeammateId.value) {
      uni.navigateBack({ fail: () => uni.redirectTo({ url: '/pages-player/order/detail?id=' + orderId.value }) })
      uni.showToast({ title: '已发送更换邀请', icon: 'none' })
    } else {
      uni.showToast({ title: '已发送邀请' })
      await refresh({ force: true })
    }
  } catch (e) {
    if (!disposed) submitError.value = e?.msg || e?.message || '邀请发送失败，请重试'
  } finally {
    sending.value = false
  }
}
</script>
<style lang="scss" scoped>
.invite-page { background: var(--store-bg, #F5F5F6); min-height: var(--app-page-height, 100vh); }
.search-bar {
  display: flex;
  gap: 14rpx;
  padding: 20rpx var(--store-gutter, 36rpx) 12rpx;
  .search-input { flex: 1; height: 78rpx; background: var(--store-surface); color: var(--store-text); padding: 0 28rpx; border-radius: 999rpx; font-size: 27rpx; box-shadow: var(--store-shadow); }
  .search-btn { padding: 0 32rpx; height: 78rpx; line-height: 78rpx; background: var(--store-primary); color: var(--store-onprimary); font-weight: 600; border-radius: 999rpx; font-size: 26rpx; }
}
.list {
  height: calc(var(--app-page-height, 100vh) - 120rpx);
  box-sizing: border-box;
  padding: 16rpx var(--store-gutter, 36rpx) calc(32rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
}
.player-card {
  display: flex;
  align-items: center;
  gap: 18rpx;
  padding: 26rpx 28rpx;
  background: var(--store-surface);
  border-radius: 32rpx;
  box-shadow: var(--store-shadow);
  margin-bottom: 20rpx;
  .avatar { width: 80rpx; height: 80rpx; border-radius: 50%; flex-shrink: 0; }
  .info {
    flex: 1;
    min-width: 0;
    .name { font-size: 29rpx; font-weight: 600; color: var(--store-text); display: block; }
    .tags { display: flex; gap: 10rpx; margin-top: 8rpx; flex-wrap: wrap; }
    .tag { font-size: 22rpx; color: var(--store-regular); background: var(--store-soft); padding: 4rpx 14rpx; border-radius: 999rpx; &.tag-warn { color: var(--store-danger, #AE3838); } }
  }
  .invite-btn {
    margin: 0;
    line-height: 1.6;
    padding: 10rpx 28rpx;
    background: var(--store-primary);
    color: var(--store-onprimary);
    font-weight: 600;
    font-size: 25rpx;
    border-radius: 999rpx;
    border: 0;
    flex-shrink: 0;
    &::after { border: 0; }
    &[disabled] { opacity: 0.5; }
  }
}
.loading-tip { text-align: center; padding: 32rpx; font-size: 23rpx; color: var(--store-muted); }
.modal-mask { position: fixed; inset: 0; background: rgba(0, 0, 0, 0.45); display: flex; align-items: flex-end; justify-content: center; z-index: 999; }
.modal-box {
  width: 100%;
  max-height: 85vh;
  overflow-y: auto;
  box-sizing: border-box;
  background: var(--store-surface);
  border-radius: 52rpx 52rpx 0 0;
  padding: 36rpx 36rpx calc(36rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
}
.modal-title { font-size: 34rpx; font-weight: 700; display: block; text-align: center; color: var(--store-text); }
.modal-sub { font-size: 24rpx; color: var(--store-muted); display: block; text-align: center; margin-top: 8rpx; }
.split-options { margin-top: 24rpx; }
.split-opt {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 22rpx 26rpx;
  margin-bottom: 14rpx;
  background: var(--store-soft);
  border-radius: 24rpx;
  &.active { box-shadow: inset 0 0 0 3rpx var(--store-primary); }
  .opt-label { font-size: 28rpx; font-weight: 600; color: var(--store-text); }
  .opt-desc { font-size: 22rpx; color: var(--store-muted); }
}
.custom-input-row {
  display: flex;
  align-items: center;
  gap: 16rpx;
  margin-top: 16rpx;
  .custom-label { font-size: 26rpx; color: var(--store-regular); white-space: nowrap; }
  .custom-input { flex: 1; background: var(--store-soft); color: var(--store-text); padding: 18rpx 24rpx; border-radius: 22rpx; font-size: 28rpx; }
}
.modal-actions { display: flex; gap: 18rpx; margin-top: 28rpx; }
.modal-actions button { margin: 0; border: 0; &::after { border: 0; } &[disabled] { opacity: 0.5; } }
.submit-error { display: block; color: var(--store-danger, #AE3838); font-size: 24rpx; line-height: 1.6; margin-top: 18rpx; }
.modal-cancel { flex: 1; text-align: center; height: 84rpx; line-height: 84rpx; background: var(--store-soft); border-radius: 28rpx; font-size: 28rpx; font-weight: 600; color: var(--store-text); }
.modal-confirm { flex: 1; text-align: center; height: 84rpx; line-height: 84rpx; background: var(--store-primary); border-radius: 28rpx; font-size: 28rpx; color: var(--store-onprimary); font-weight: 600; }
</style>
