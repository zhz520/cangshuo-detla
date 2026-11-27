<template>
  <view class="player-overview">
    <view class="overview-income" @click="$emit('navigate', '/pages-player/earnings/index')">
      <view class="income-top">
        <view class="income-left">
          <text class="income-label">累计收入</text>
          <text class="income-number">¥{{ money(data.wallet?.totalIncome) }}</text>
          <text class="income-sub">可提现 ¥{{ money(data.wallet?.balance) }}</text>
        </view>
        <view class="income-pill" @click.stop="$emit('navigate', '/pages-player/earnings/detail')">收益明细</view>
      </view>
    </view>

    <view class="stats-card">
      <view class="stat-cell">
        <text class="stat-value">{{ statInt(data.todayCompleted) }}</text>
        <text class="stat-caption">今日完成</text>
      </view>
      <view class="stat-cell">
        <text class="stat-value">¥{{ money(data.todayIncome) }}</text>
        <text class="stat-caption">今日收入</text>
      </view>
      <view class="stat-cell">
        <text class="stat-value">¥{{ money(data.wallet?.pendingIncome) }}</text>
        <text class="stat-caption">待结算</text>
      </view>
    </view>

    <view class="overview-shortcuts">
      <view v-for="item in shortcuts" :key="item.path" class="action" @click="$emit('navigate', item.path)">
        <view class="shortcut-icon"><image :src="item.icon" mode="aspectFit" /></view>
        <text>{{ item.label }}</text>
      </view>
    </view>
  </view>
</template>
<script setup>
defineProps({
  profile: Object,
  data: { type: Object, default: () => ({}) },
  failed: { type: Boolean, default: false }
})
defineEmits(['navigate'])
const shortcuts = [
  { path: '/pages-player/hall/index', icon: '/static/icons/svc-gamepad.svg', label: '接单大厅' },
  { path: '/pages-player/order/list', icon: '/static/icons/svc-doc.svg', label: '我的接单' },
  { path: '/pages/workbench/index', icon: '/static/icons/svc-clock.svg', label: '待办事项' },
  { path: '/pages-player/withdraw/index', icon: '/static/icons/svc-wallet.svg', label: '押金提现' }
]
function money(value) {
  if (value === null || value === undefined || value === '') return '—'
  const number = Number(value)
  return Number.isFinite(number) ? number.toFixed(2) : '—'
}
function statInt(value) {
  if (value === null || value === undefined || value === '') return '—'
  const number = Number(value)
  return Number.isFinite(number) ? String(Math.trunc(number)) : '—'
}
</script>
<style lang="scss" scoped>
.player-overview { padding: 0 var(--store-gutter, 36rpx); display: flex; flex-direction: column; gap: 24rpx; }
.overview-income {
  background: #171719;
  color: #FFFFFF;
  border-radius: 40rpx;
  padding: 36rpx 34rpx;
}
.income-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
}
.income-left { display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
.income-label { font-size: 24rpx; color: rgba(255, 255, 255, 0.72); }
.income-number { font-size: 56rpx; font-weight: 750; line-height: 1.1; font-variant-numeric: tabular-nums; color: #FFFFFF; }
.income-sub { font-size: 22rpx; color: rgba(255, 255, 255, 0.62); font-variant-numeric: tabular-nums; }
.income-pill {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 68rpx;
  padding: 0 28rpx;
  border-radius: 999rpx;
  background: #FFFFFF;
  color: #171719;
  font-size: 25rpx;
  font-weight: 650;
}
.stats-card {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12rpx;
  padding: 30rpx 16rpx;
  border-radius: 36rpx;
  background: var(--store-surface);
}
.stat-cell { display: flex; flex-direction: column; align-items: center; gap: 8rpx; }
.stat-value { font-size: 32rpx; font-weight: 700; color: var(--store-text); font-variant-numeric: tabular-nums; }
.stat-caption { font-size: 22rpx; color: var(--store-muted); }
.overview-shortcuts {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12rpx;
  background: var(--store-surface);
  border-radius: 36rpx;
  padding: 28rpx 12rpx;
}
.action {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12rpx;
  font-size: 23rpx;
  color: var(--store-text);
  padding: 6rpx 0;
}
.shortcut-icon {
  width: 44rpx;
  height: 44rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  background: transparent;
}
.shortcut-icon image { width: 42rpx; height: 42rpx; }
</style>
