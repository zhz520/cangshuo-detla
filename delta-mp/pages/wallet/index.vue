<template>
  <view class="wallet-page">
    <view class="balance-card">
      <view class="balance-main">
        <text class="label">账户余额（元）</text>
        <text class="amount">{{balance}}</text>
      </view>
      <view class="recharge-btn" @click="goRecharge">充值</view>
    </view>
    <view class="section-title">交易记录</view>
    <scroll-view scroll-y class="list" @scrolltolower="loadMore">
      <view v-if="transactions.length" class="tx-group">
        <view v-for="t in transactions" :key="t.id" class="tx-item">
          <view class="tx-left">
            <text class="tx-type">{{typeText(t.type)}}</text>
            <text v-if="remarkText(t.remark)" class="tx-remark">{{remarkText(t.remark)}}</text>
          </view>
          <view class="tx-right">
            <text class="tx-amount" :class="{income:t.amount>0}">{{t.amount>0?'+':''}}{{t.amount}}</text>
            <text class="tx-time">{{formatTime(t.createdAt)}}</text>
          </view>
        </view>
      </view>
      <EmptyState v-else text="暂无交易记录" image="/static/icons/svc-empty.svg" />
    </scroll-view>
  </view>
</template>
<script setup>
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import EmptyState from '@/components/EmptyState.vue'
import { getWallet } from '@/api/user'
import { getTransactions } from '@/api/pay'
const TX_TYPE_MAP = { REWARD_PAY:'打赏支出', REWARD_INCOME:'打赏收入', REWARD_REFUND:'打赏退款', REWARD_REVERSAL:'打赏冲正', PAY: '支付', REFUND: '退款', WITHDRAW: '提现', INCOME: '收入', RECHARGE: '充值', BALANCE_PAY: '余额支付' }
function typeText(type) { return TX_TYPE_MAP[type] || '交易' }
function remarkText(remark) {
  if (!remark) return ''
  return /[A-Za-z]/.test(remark) ? '交易' : remark
}
function formatTime(str) {
  if (!str) return ''
  const s = String(str).replace('T', ' ').trim()
  const m = s.match(/^(\d{4})-(\d{1,2})-(\d{1,2})(?:\s+(\d{1,2}):(\d{1,2})(?::(\d{1,2}))?)?/)
  if (!m) return s.replace(/[A-Za-z]/g, '') || ''
  const [, y, mo, d, h, mi, sec] = m
  const part = `${y}年${Number(mo)}月${Number(d)}日`
  if (h !== undefined && mi !== undefined) return part + ` ${Number(h)}:${String(Number(mi)).padStart(2,'0')}`
  return part
}
const balance = ref('0.00')
const transactions = ref([])
const pageNum = ref(1)
const loading = ref(false)
const finished = ref(false)
function goRecharge() { uni.navigateTo({ url: '/pages/wallet/recharge' }) }
onShow(async () => {
  const w = await getWallet(); balance.value = Number(w.data?.balance||0).toFixed(2)
  pageNum.value = 1
  finished.value = false
  loadData()
})
async function loadData() {
  loading.value = true
  const res = await getTransactions({ pageNum:pageNum.value, pageSize:20 })
  const list = res.data?.records || []
  if (list.length < 20) finished.value = true
  transactions.value = pageNum.value === 1 ? list : [...transactions.value, ...list]
  loading.value = false
}
function loadMore() { if (!loading.value && !finished.value) { pageNum.value++; loadData() } }
</script>
<style lang="scss" scoped>
.wallet-page {
  background: var(--store-bg, #F5F5F6);
  min-height: var(--app-page-height, 100vh);
  padding: 24rpx var(--store-gutter, 36rpx) 40rpx;
  box-sizing: border-box;
}
.balance-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24rpx;
  background: var(--store-hero-bg, #18181A);
  color: #FFFFFF;
  padding: 36rpx;
  border-radius: 36rpx;
  box-shadow: var(--store-shadow, 0 8rpx 28rpx rgba(18, 18, 22, 0.08));
}
.balance-main { display: flex; flex-direction: column; gap: 10rpx; min-width: 0; }
.label { font-size: 24rpx; color: rgba(255, 255, 255, 0.68); }
.amount { font-size: 54rpx; font-weight: 700; letter-spacing: -0.02em; font-variant-numeric: tabular-nums; color: #FFFFFF; }
.recharge-btn {
  flex-shrink: 0;
  padding: 16rpx 30rpx;
  background: #FFFFFF;
  color: #171719;
  border-radius: 999rpx;
  font-size: 26rpx;
  font-weight: 600;
}
.section-title { padding: 36rpx 8rpx 18rpx; font-size: 31rpx; font-weight: 600; color: var(--store-text); }
.list { height: calc(var(--app-page-height, 100vh) - 340rpx); }
.tx-group {
  background: var(--store-surface);
  border-radius: 36rpx;
  padding: 12rpx 32rpx;
  box-shadow: var(--store-shadow);
}
.tx-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
  padding: 24rpx 0;
}
.tx-left { display: flex; flex-direction: column; gap: 6rpx; min-width: 0; }
.tx-right { display: flex; flex-direction: column; align-items: flex-end; gap: 6rpx; flex-shrink: 0; }
.tx-type { font-size: 29rpx; font-weight: 500; color: var(--store-text); }
.tx-remark { font-size: 23rpx; color: var(--store-muted); }
.tx-amount {
  font-size: 29rpx;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  color: var(--store-regular);
  &.income { color: var(--store-text); }
}
.tx-time { font-size: 22rpx; color: var(--store-muted); }
</style>
