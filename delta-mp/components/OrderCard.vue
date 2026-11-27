<template>
  <view class="order-card" :class="{ 'order-card--embed': embed }" @click="goDetail">
    <view class="card-top">
      <text class="product-name">{{ order.productName }}</text>
      <StatusTag :status="order.status" />
    </view>
    <view class="card-mid">
      <text v-if="order.specInfo" class="spec">{{ order.specInfo }}</text>
      <text class="order-no">{{ order.orderNo }}</text>
    </view>
    <view v-if="order.playerId && !isPlayerView" class="person-row">
      <AppImage :width="160" class="person-avatar" :src="order.playerAvatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
      <text class="person-name">{{ order.playerName || '接单员' + order.playerId }}</text>
      <text class="person-label">服务人员</text>
    </view>
    <view v-if="order.userNickname && isPlayerView" class="person-row">
      <AppImage :width="160" class="person-avatar" :src="order.userAvatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
      <text class="person-name">{{ order.userNickname }}</text>
      <text class="person-label">下单用户</text>
    </view>
    <view class="card-bottom">
      <view class="left">
        <text class="amount-label">¥</text>
        <text class="amount">{{ Number(order.amount || 0).toFixed(2) }}</text>
        <text class="time">{{ formatTime(order.createdAt) }}</text>
      </view>
      <view class="right">
        <view v-if="canReorder" class="btn-repeat" @click.stop="repeatOrder">再次下单</view>
        <view v-if="showChat" class="btn-chat" @click.stop="goChat">
          <image class="btn-chat-icon v3-icon" src="/static/icons/svc-chat.svg" mode="aspectFit" />
          <text>聊天</text>
        </view>
        <view v-if="actionText" class="action-hint" @click.stop="goDetail">{{ actionText }}</view>
      </view>
    </view>
    <view v-if="isPlayerView" class="income-row">
      <text class="income-label">预计到手</text>
      <text class="income-value">¥{{ playerIncomeAmount.toFixed(2) }}</text>
      <text class="income-hint">抽佣 {{ playerCommissionPercent }}%</text>
    </view>
  </view>
</template>

<script setup>
import AppImage from '@/components/AppImage.vue'
import { computed } from 'vue'
import StatusTag from './StatusTag.vue'

const props = defineProps({
  order: { type: Object, required: true },
  detailPath: { type: String, default: '/pages/order/detail' },
  ownerActions: { type: Boolean, default: true },
  embed: { type: Boolean, default: false }
})

const isPlayerView = computed(() => props.detailPath.includes('pages-player'))
const playerCommissionRateValue = computed(() => {
  const o = props.order
  if (o && (o.commissionRate === 0 || (o.commissionRate != null && o.commissionRate !== ''))) {
    return Number(o.commissionRate)
  }
  return 0
})
const playerCommissionPercent = computed(() => Math.round(playerCommissionRateValue.value * 100))
const playerIncomeAmount = computed(() => (Number(props.order?.amount) || 0) * (1 - playerCommissionRateValue.value))

const showChat = computed(() => {
  if (!props.ownerActions || !props.order.playerId) return false
  return ['ACCEPTED', 'WAITING_TEAMMATE', 'IN_PROGRESS', 'COMPLETED', 'CONFIRMED'].includes(props.order.status)
})

const canReorder = computed(() => !isPlayerView.value && props.ownerActions &&
  ['CANCELLED', 'REFUNDED', 'CONFIRMED', 'REVIEWED', 'ARBITRATED'].includes(props.order.status))

const actionText = computed(() => {
  if (isPlayerView.value) {
    return { ASSIGNED: '接单', ACCEPTED: '开始服务', IN_PROGRESS: '提交进度' }[props.order.status] || ''
  }
  if (!props.ownerActions) return ''
  return { PENDING_PAYMENT: '去支付', COMPLETED: '确认完成', CONFIRMED: '去评价' }[props.order.status] || ''
})

function formatTime(t) { return t ? String(t).replace('T', ' ').slice(0, 16) : '' }
function goDetail() { uni.navigateTo({ url: `${props.detailPath}?id=${props.order.id}` }) }
function goChat() {
  const chatPath = isPlayerView.value ? '/pages-player/chat/room' : '/pages/chat/room'
  uni.navigateTo({ url: `${chatPath}?orderId=${props.order.id}` })
}
function repeatOrder() { uni.navigateTo({ url: `/pages/order/create?repeatOrderId=${props.order.id}` }) }
</script>

<style lang="scss" scoped>
.order-card {
  background: var(--store-surface);
  border: 0;
  border-radius: 36rpx;
  padding: 30rpx 28rpx 26rpx;
  margin-bottom: 20rpx;
  &.order-card--embed {
    background: transparent;
    border-radius: 0;
    margin-bottom: 0;
    padding: 24rpx 28rpx 16rpx;
  }
}
.card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16rpx;
  .product-name {
    flex: 1;
    font-size: 30rpx;
    font-weight: 650;
    color: var(--store-text);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
.card-mid {
  margin-top: 10rpx;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10rpx;
  .spec {
    font-size: 22rpx;
    color: var(--store-regular);
    background: var(--store-soft);
    padding: 4rpx 14rpx;
    border-radius: 999rpx;
  }
  .order-no { font-size: 22rpx; color: var(--store-muted); font-variant-numeric: tabular-nums; }
}
.person-row {
  display: flex;
  align-items: center;
  margin-top: 18rpx;
  padding: 14rpx 18rpx;
  background: var(--store-soft);
  border-radius: 22rpx;
  .person-avatar { width: 48rpx; height: 48rpx; border-radius: 50%; margin-right: 14rpx; flex-shrink: 0; }
  .person-name { font-size: 26rpx; color: var(--store-text); font-weight: 600; flex: 1; }
  .person-label { font-size: 21rpx; color: var(--store-muted); flex-shrink: 0; }
}
.card-bottom {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 14rpx;
  margin-top: 22rpx;
  .left {
    display: flex;
    align-items: baseline;
    flex-wrap: wrap;
    min-width: 0;
    gap: 4rpx;
    .amount-label { font-size: 24rpx; color: var(--store-text); font-weight: 700; }
    .amount { font-size: 34rpx; color: var(--store-text); font-weight: 750; font-variant-numeric: tabular-nums; }
    .time { font-size: 21rpx; color: var(--store-muted); margin-left: 12rpx; }
  }
  .right {
    display: flex;
    align-items: center;
    justify-content: flex-end;
    flex-wrap: wrap;
    gap: 12rpx;
    .btn-chat {
      display: inline-flex;
      align-items: center;
      gap: 8rpx;
      white-space: nowrap;
      flex-shrink: 0;
      font-size: 24rpx;
      color: var(--store-text);
      padding: 10rpx 22rpx;
      background: var(--store-soft);
      border-radius: 999rpx;
      font-weight: 550;
    }
    .btn-chat-icon { width: 28rpx; height: 28rpx; }
    .btn-repeat {
      white-space: nowrap;
      flex-shrink: 0;
      font-size: 24rpx;
      color: var(--store-text);
      padding: 10rpx 22rpx;
      background: var(--store-soft);
      border-radius: 999rpx;
      font-weight: 550;
    }
    .action-hint {
      white-space: nowrap;
      flex-shrink: 0;
      font-size: 24rpx;
      color: var(--store-onprimary);
      font-weight: 650;
      padding: 10rpx 26rpx;
      background: var(--store-primary);
      border-radius: 999rpx;
    }
  }
}
.income-row {
  display: flex;
  align-items: center;
  gap: 12rpx;
  margin-top: 18rpx;
  padding: 14rpx 18rpx;
  border-radius: 20rpx;
  background: var(--store-soft);
  .income-label { font-size: 22rpx; color: var(--store-regular); }
  .income-value { font-size: 26rpx; color: var(--store-text); font-weight: 700; font-variant-numeric: tabular-nums; }
  .income-hint { font-size: 21rpx; color: var(--store-muted); margin-left: auto; }
}
</style>
