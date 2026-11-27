<template>
  <view ref="cardRef" class="showcase-card" @click="open">
    <view class="portrait">
      <AppImage :width="320" :src="player.avatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" />
      <view class="presence" :class="{ online: player.isOnline === 1 }">
        <view class="presence-dot" :class="{ online: player.isOnline === 1 }" />
        <text>{{ player.isOnline === 1 ? '在线' : '离线' }}</text>
      </view>
    </view>
    <view class="card-info">
      <text class="card-name">{{ player.nickname || '打手' }}</text>
      <text class="card-level">{{ player.levelName || `Lv.${player.level || 1}` }}</text>
      <text class="card-meta">{{ Number(player.avgRating) > 0 ? Number(player.avgRating).toFixed(1) : '暂无评分' }} · {{ player.orderCount || 0 }} 单</text>
    </view>
  </view>
</template>
<script setup>
import AppImage from '@/components/AppImage.vue'
import { navigateWithSharedMedia } from '@/utils/shared-transition.mjs'
import { ref } from 'vue'
const props = defineProps({ player: { type: Object, required: true } })
const cardRef = ref(null)
function open() {
  const root = cardRef.value?.$el || cardRef.value
  const source = typeof root?.querySelector === 'function' ? root.querySelector('.portrait .app-image') : null
  navigateWithSharedMedia({
    source,
    targetSelector: '[data-shared-target="player-avatar"]',
    navigate: () => new Promise(resolve => uni.navigateTo({ url: `/pages/players/detail?id=${props.player.id}`, complete: resolve }))
  })
}
</script>
<style lang="scss" scoped>
.showcase-card {
  min-width: 0;
  background: var(--store-surface);
  border: 0;
  border-radius: 34rpx;
  overflow: hidden;
  box-shadow: none;
}
.portrait {
  height: 256rpx;
  position: relative;
  background: var(--store-soft);
  .app-image { width: 100%; height: 100%; }
  .presence {
    position: absolute;
    left: 14rpx;
    bottom: 14rpx;
    display: inline-flex;
    align-items: center;
    gap: 8rpx;
    padding: 6rpx 14rpx;
    border-radius: 999rpx;
    font-size: 20rpx;
    color: #FFFFFF;
    background: rgba(23, 23, 25, 0.72);
    &.online { background: rgba(23, 23, 25, 0.88); }
  }
  .presence-dot {
    width: 10rpx;
    height: 10rpx;
    border-radius: 50%;
    border: 2rpx solid rgba(255, 255, 255, 0.85);
    &.online { background: #FFFFFF; border-color: #FFFFFF; }
  }
}
.card-info { padding: 18rpx 18rpx 20rpx; display: flex; flex-direction: column; gap: 6rpx; }
.card-name { font-size: 28rpx; font-weight: 650; color: var(--store-text); overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.card-level { font-size: 22rpx; color: var(--store-regular); overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.card-meta { font-size: 21rpx; color: var(--store-muted); font-variant-numeric: tabular-nums; }
</style>
