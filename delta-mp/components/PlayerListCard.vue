<template>
  <view ref="cardRef" class="player-list-card" :class="{ compact }" @click="open">
    <view class="avatar-wrap">
      <AppImage :width="320" :src="player.avatar || '/static/images/delta-default-avatar.png'" class="avatar" mode="aspectFill" />
    </view>
    <view class="content">
      <view class="title-row">
        <text class="name">{{ player.nickname || '打手' }}</text>
        <text v-if="player.levelName" class="level">{{ player.levelName }}</text>
      </view>
      <view class="metrics">
        <text class="rating">{{ ratingLabel }}</text>
        <text>·</text>
        <text>{{ Number(player.orderCount || 0) }} 单</text>
        <text v-if="player.gameLevel">· {{ player.gameLevel }}</text>
      </view>
      <view v-if="tags.length" class="tags">
        <text class="tags-line">{{ tags.join(' · ') }}</text>
      </view>
    </view>
    <view class="action-col">
      <view class="online-badge" :class="{ online }" :aria-label="online ? '在线接单' : '暂时离线'">
        <view class="online-dot" :class="{ online }" />
        <text class="online-text">{{ online ? '在线' : '离线' }}</text>
      </view>
      <view
        v-if="siteStore.orderPurchaseEnabled"
        class="book-btn"
        :class="{ disabled: !online }"
        role="button"
        :aria-label="online ? '预约' : '离线不可预约'"
        @click.stop="placeOrder"
      >
        {{ online ? '预约' : '离线' }}
      </view>
      <view
        v-else-if="siteStore.orderContactPurchaseEnabled"
        class="book-btn contact"
        role="button"
        aria-label="联系客服购买"
        @click.stop="contactForPurchase"
      >咨询</view>
    </view>
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import AppImage from '@/components/AppImage.vue'
import { useSiteStore } from '@/store/site'
import { openCustomerService } from '@/utils/customer-service'
import { navigateWithSharedMedia } from '@/utils/shared-transition.mjs'

const siteStore = useSiteStore()
const props = defineProps({
  player: { type: Object, required: true },
  compact: { type: Boolean, default: false }
})
const cardRef = ref(null)
const online = computed(() => props.player.isOnline === 1)
const ratingLabel = computed(() => {
  const n = Number(props.player.avgRating)
  return Number.isFinite(n) && n > 0 ? n.toFixed(1) : '暂无评分'
})
const tags = computed(() => {
  const values = [props.player.skillTags, props.player.serviceTypes]
    .filter(Boolean)
    .flatMap(value => String(value).split(/[,，、|]/))
    .map(value => value.trim())
    .filter(Boolean)
  if (props.player.voiceUrl) values.push('语音介绍')
  return [...new Set(values)].slice(0, props.compact ? 2 : 3)
})

function open() {
  const root = cardRef.value?.$el || cardRef.value
  const source = typeof root?.querySelector === 'function' ? root.querySelector('.avatar') : null
  navigateWithSharedMedia({
    source,
    targetSelector: '[data-shared-target="player-avatar"]',
    navigate: () => new Promise(resolve => uni.navigateTo({ url: '/pages/players/detail?id=' + props.player.id, complete: resolve }))
  })
}
function placeOrder() {
  if (!siteStore.orderPurchaseEnabled) return uni.showToast({ title: '购买功能已暂停', icon: 'none' })
  if (!online.value) return uni.showToast({ title: '该打手当前离线', icon: 'none' })
  uni.navigateTo({ url: '/pages/product/list?playerId=' + props.player.id })
}
async function contactForPurchase() {
  try { await openCustomerService() }
  catch (e) { uni.showToast({ title: e?.msg || '连接客服失败', icon: 'none' }) }
}
</script>

<style lang="scss" scoped>
.player-list-card {
  display: flex;
  align-items: center;
  gap: 22rpx;
  padding: 26rpx 24rpx;
  border: 0;
  border-radius: 34rpx;
  background: var(--store-surface);
  box-shadow: none;
  box-sizing: border-box;
}
.avatar-wrap {
  position: relative;
  width: 96rpx;
  height: 96rpx;
  flex-shrink: 0;
}
.avatar {
  width: 96rpx;
  height: 96rpx;
  border-radius: 50%;
  background: var(--store-soft);
}
.content {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6rpx;
}
.title-row {
  display: flex;
  align-items: center;
  gap: 10rpx;
  min-width: 0;
}
.name {
  min-width: 0;
  overflow: hidden;
  color: var(--store-text);
  font-size: 28rpx;
  font-weight: 650;
  line-height: 1.3;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.level {
  flex-shrink: 0;
  padding: 4rpx 12rpx;
  border-radius: 999rpx;
  background: var(--store-soft);
  color: var(--store-regular);
  font-size: 20rpx;
  font-weight: 500;
  line-height: 1.3;
}
.metrics {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8rpx;
  color: var(--store-regular);
  font-size: 22rpx;
  line-height: 1.4;
}
.rating { color: var(--store-text); font-weight: 600; font-variant-numeric: tabular-nums; }
.tags {
  min-width: 0;
  .tags-line {
    display: block;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    color: var(--store-muted);
    font-size: 21rpx;
    line-height: 1.35;
  }
}
.action-col {
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 12rpx;
}
.online-badge {
  display: inline-flex;
  align-items: center;
  gap: 8rpx;
}
.online-dot {
  width: 12rpx;
  height: 12rpx;
  border-radius: 50%;
  border: 2rpx solid var(--store-muted);
  background: transparent;
  box-sizing: border-box;
  &.online {
    border-color: var(--store-text);
    background: var(--store-text);
  }
}
.online-text {
  color: var(--store-muted);
  font-size: 21rpx;
  line-height: 1;
}
.online-badge.online .online-text {
  color: var(--store-text);
  font-weight: 500;
}
.book-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 112rpx;
  height: 58rpx;
  padding: 0 24rpx;
  border-radius: 999rpx;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-size: 24rpx;
  font-weight: 650;
  &.disabled {
    background: var(--store-soft);
    color: var(--store-muted);
  }
  &.contact {
    background: var(--store-soft);
    color: var(--store-text);
  }
}
.compact {
  gap: 18rpx;
  padding: 20rpx;
  border-radius: 28rpx;
}
.compact .avatar-wrap,
.compact .avatar { width: 84rpx; height: 84rpx; }
.compact .tags { display: none; }
</style>
