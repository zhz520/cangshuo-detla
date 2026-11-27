<template>
  <view class="earnings-page">
    <PageState :loading="loading && !summary" :error="error" @retry="load" />
    <view v-if="loading && summary" class="refresh-tip">正在更新收益…</view>
    <template v-if="summary">
    <!-- 收益概览 -->
    <view class="summary-card">
      <text class="card-label">累计收益（元）</text>
      <text class="total-amount">¥{{ summary.totalIncome || '0.00' }}</text>
      <view class="wallet-split"><text>可提现 ¥{{ Number(summary.balance || 0).toFixed(2) }}</text><text>待结算 ¥{{ Number(summary.pendingIncome || 0).toFixed(2) }}</text></view>
      <text v-if="Number(summary.pendingRefundRecovery)>0" class="reward-total">退款待追回 ¥{{Number(summary.pendingRefundRecovery).toFixed(2)}}，后续订单收益优先抵扣</text>
      <text class="reward-total">其中打赏收入 ¥{{ Number(summary.rewardIncome || 0).toFixed(2) }}</text>
      <view class="row">
        <view class="col"><text class="num">¥{{ summary.monthIncome || '0.00' }}</text><text class="desc">本月收益</text></view>
        <view class="divider" />
        <view class="col"><text class="num">¥{{ summary.weekIncome || '0.00' }}</text><text class="desc">本周收益</text></view>
        <view class="divider" />
        <view class="col"><text class="num">¥{{ summary.todayIncome || '0.00' }}</text><text class="desc">今日收益</text></view>
      </view>
    </view>
    <!-- 统计卡片 -->
    <view class="stat-grid">
      <view class="stat-item">
        <text class="stat-num">{{ summary.totalOrders || 0 }}</text>
        <text class="stat-label">累计订单</text>
      </view>
      <view class="stat-item">
        <text class="stat-num">{{ summary.monthOrders || 0 }}</text>
        <text class="stat-label">本月订单</text>
      </view>
      <view class="stat-item">
        <text class="stat-num">¥{{ summary.avgOrderAmount || '0.00' }}</text>
        <text class="stat-label">单均收益</text>
      </view>
      <view class="stat-item">
        <text class="stat-num">{{ summary.completionRate || '0' }}%</text>
        <text class="stat-label">完成率</text>
      </view>
    </view>
    </template>
    <!-- 操作入口 -->
    <view class="action-list">
      <view class="action-row" @click="goDetail">
        <image class="row-icon v3-icon" src="/static/icons/svc-doc.svg" mode="aspectFit" />
        <text class="row-label">收益明细</text>
        <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
      </view>
      <view class="action-row" @click="goWithdraw">
        <image class="row-icon v3-icon" src="/static/icons/svc-bank.svg" mode="aspectFit" />
        <text class="row-label">去提现</text>
        <image class="arrow-icon v3-icon" src="/static/icons/arrow-right.svg" mode="aspectFit" />
      </view>
    </view>
  </view>
</template>
<script setup>
import { ref } from 'vue'
import { onShow, onUnload } from '@dcloudio/uni-app'
import { getEarningsSummary } from '@/api/player'
import PageState from '@/components/PageState.vue'

const summary = ref(null)
const loading = ref(true)
const error = ref('')
let active, version = 0, disposed = false

onShow(() => load())
onUnload(() => { disposed = true; version++ })
function load() {
  if (disposed) return Promise.resolve()
  if (active) return active
  const current = ++version
  loading.value = true
  error.value = ''
  active = (async () => {
    try {
      const { data } = await getEarningsSummary({ loading: false, silent: true })
      if (!data || typeof data !== 'object' || Array.isArray(data) || data.totalIncome == null) throw new Error('收益数据异常，请重试')
      if (!disposed && current === version) summary.value = data
    } catch (e) {
      if (!disposed && current === version) error.value = e?.msg || e?.message || '收益加载失败，请重试'
    } finally {
      if (!disposed && current === version) { loading.value = false; active = null }
    }
  })()
  return active
}

function goDetail() { uni.navigateTo({ url: '/pages-player/earnings/detail' }) }
function goWithdraw() { uni.navigateTo({ url: '/pages-player/withdraw/index' }) }
</script>
<style lang="scss" scoped>
.earnings-page {
  background: var(--store-bg, #F5F5F6);
  min-height: var(--app-page-height, 100vh);
  padding: 24rpx var(--store-gutter, 36rpx) calc(40rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  box-sizing: border-box;
}
.refresh-tip { color: var(--store-muted); font-size: 23rpx; text-align: center; padding: 12rpx 0 18rpx; }
.reward-total { display: block; font-size: 23rpx; color: rgba(255, 255, 255, 0.72); margin: -12rpx 0 24rpx; }
.summary-card {
  background: var(--store-hero-bg, #18181A);
  color: #FFFFFF;
  border-radius: 36rpx;
  padding: 36rpx;
  box-shadow: var(--store-shadow);
  .card-label { font-size: 24rpx; color: rgba(255, 255, 255, 0.68); display: block; }
  .total-amount { font-size: 54rpx; font-weight: 700; display: block; margin: 14rpx 0 28rpx; font-variant-numeric: tabular-nums; color: #FFFFFF; }
  .wallet-split { display: flex; justify-content: space-between; gap: 16rpx; font-size: 24rpx; color: rgba(255, 255, 255, 0.84); margin: -14rpx 0 26rpx; font-variant-numeric: tabular-nums; }
  .row { display: flex; align-items: center; padding-top: 12rpx; }
  .col {
    flex: 1;
    text-align: center;
    .num { font-size: 30rpx; font-weight: 700; display: block; color: #FFFFFF; font-variant-numeric: tabular-nums; }
    .desc { font-size: 22rpx; color: rgba(255, 255, 255, 0.65); display: block; margin-top: 6rpx; }
  }
  .divider { width: 0; }
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 20rpx;
  margin: 28rpx 0;
  .stat-item {
    background: var(--store-surface);
    padding: 28rpx 24rpx;
    border-radius: 32rpx;
    text-align: center;
    box-shadow: var(--store-shadow);
    .stat-num { font-size: 34rpx; font-weight: 700; color: var(--store-text); display: block; font-variant-numeric: tabular-nums; }
    .stat-label { font-size: 23rpx; color: var(--store-muted); display: block; margin-top: 8rpx; }
  }
}
.action-list {
  background: var(--store-surface);
  border-radius: 36rpx;
  padding: 10rpx 32rpx;
  box-shadow: var(--store-shadow);
}
.action-row {
  display: flex;
  align-items: center;
  gap: 22rpx;
  min-height: 98rpx;
}
.row-icon { width: 38rpx; height: 38rpx; flex-shrink: 0; }
.row-label { flex: 1; font-size: 29rpx; font-weight: 500; color: var(--store-text); }
.arrow-icon { width: 28rpx; height: 28rpx; opacity: 0.45; flex-shrink: 0; }
</style>
