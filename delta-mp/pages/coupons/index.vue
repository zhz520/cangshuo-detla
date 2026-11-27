<template>
  <view class="coupon-page">
    <view class="tabs">
      <view class="tab" :class="{ active: tab === 'available' }" @click="tab = 'available'">可领取</view>
      <view class="tab" :class="{ active: tab === 'mine' }" @click="tab = 'mine'">我的优惠券</view>
    </view>
    <PageState v-if="loading || error" :loading="loading" :phase="loaded ? 'refresh' : 'initial'" :error="error" @retry="load" />
    <view v-if="loaded && !items.length" class="empty">{{ tab === 'available' ? '暂无可领取优惠券' : '暂无优惠券' }}</view>
    <view v-else-if="loaded" class="list">
      <view v-for="item in items" :key="item.id" class="coupon-card">
        <view class="value">
          <text v-if="item.type === 'DISCOUNT'">{{ (Number(item.coupon_value || item.value) * 10).toFixed(1).replace('.0','') }}折</text>
          <text v-else>¥{{ Number(item.coupon_value || item.value || 0).toFixed(2) }}</text>
        </view>
        <view class="info">
          <text class="name">{{ item.name }}</text>
          <text class="meta">满 {{ Number(item.min_spend || 0).toFixed(2) }} 可用</text>
          <text v-if="item.status" class="status">{{ statusText(item.status) }}</text>
        </view>
        <button v-if="tab === 'available'" class="claim" :disabled="claiming === item.id" @click="claim(item)">{{ claiming === item.id ? '领取中' : '领取' }}</button>
      </view>
    </view>
  </view>
</template>

<script setup>
import PageState from '@/components/PageState.vue'
import { computed, onMounted, ref } from 'vue'
import { claimCoupon, getAvailableCoupons, getMyCoupons } from '@/api/coupon'

const tab = ref('available')
const available = ref([])
const mine = ref([])
const loading = ref(true)
const loaded = ref(false)
const error = ref('')
const claiming = ref('')
const items = computed(() => tab.value === 'available' ? available.value : mine.value)

function statusText(status) {
  return ({ AVAILABLE: '可使用', LOCKED: '待支付', USED: '已使用', EXPIRED: '已过期' })[status] || status
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [a, m] = await Promise.all([getAvailableCoupons(), getMyCoupons()])
    available.value = Array.isArray(a.data) ? a.data : []
    mine.value = Array.isArray(m.data) ? m.data : []
    loaded.value = true
  } catch (e) {
    error.value = e?.msg || e?.message || '暂时无法加载，请重试'
  } finally {
    loading.value = false
  }
}

async function claim(item) {
  if (claiming.value) return
  claiming.value = item.id
  try {
    await claimCoupon(item.id)
    uni.showToast({ title: '领取成功', icon: 'none' })
    await load()
  } catch (_) {
  } finally {
    claiming.value = ''
  }
}

onMounted(load)
</script>

<style lang="scss" scoped>
.coupon-page {
  min-height: var(--app-page-height, 100vh);
  padding: 24rpx var(--store-gutter, 36rpx) 60rpx;
  background: var(--store-bg, #F5F5F6);
  box-sizing: border-box;
}
.tabs {
  display: flex;
  padding: 8rpx;
  border-radius: 24rpx;
  background: var(--store-surface-2, #EBECEF);
  margin-bottom: 24rpx;
}
.tab { flex: 1; padding: 18rpx; text-align: center; border-radius: 18rpx; color: var(--store-regular); font-size: 27rpx; font-weight: 500; }
.tab.active { background: var(--store-surface); color: var(--store-text); font-weight: 600; box-shadow: 0 2rpx 8rpx rgba(18, 18, 22, 0.06); }
.list { display: grid; gap: 20rpx; }
.coupon-card {
  display: flex;
  align-items: center;
  gap: 20rpx;
  padding: 28rpx;
  border-radius: 36rpx;
  background: var(--store-surface);
  box-shadow: var(--store-shadow);
}
.value { width: 148rpx; text-align: center; font-size: 36rpx; font-weight: 700; color: var(--store-text); font-variant-numeric: tabular-nums; }
.info { flex: 1; min-width: 0; display: grid; gap: 6rpx; }
.name { font-size: 28rpx; color: var(--store-text); font-weight: 600; }
.meta, .status { font-size: 23rpx; color: var(--store-muted); }
.claim {
  width: 124rpx;
  margin: 0;
  padding: 0;
  height: 64rpx;
  line-height: 64rpx;
  border-radius: 999rpx;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-size: 24rpx;
  font-weight: 600;
  border: 0;
  &::after { border: 0; }
}
.empty { padding: 150rpx 0; text-align: center; color: var(--store-muted); font-size: 26rpx; }
</style>
