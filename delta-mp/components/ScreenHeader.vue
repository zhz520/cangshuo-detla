<template>
  <view class="screen-header" :class="{ 'with-border': border, centered: center }">
    <view class="screen-header__left">
      <view v-if="back" class="screen-back" role="button" aria-label="返回" @click="goBack">
        <image class="back-icon" src="/static/icons/header-back.svg" mode="aspectFit" />
      </view>
      <view class="screen-heading">
        <text class="screen-title">{{ title }}</text>
        <text v-if="subtitle" class="screen-subtitle">{{ subtitle }}</text>
      </view>
    </view>
    <view class="screen-actions">
      <slot />
    </view>
  </view>
</template>

<script setup>
defineProps({
  title: { type: String, default: '' },
  subtitle: { type: String, default: '' },
  back: { type: Boolean, default: false },
  border: { type: Boolean, default: false },
  center: { type: Boolean, default: false }
})

function goBack() {
  const pages = getCurrentPages()
  if (pages.length > 1) uni.navigateBack()
  else uni.switchTab({ url: '/pages/index/index' })
}
</script>

<style lang="scss" scoped>
.screen-header {
  position: relative;
  z-index: 8;
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  min-height: calc(96rpx + env(safe-area-inset-top));
  padding: calc(14rpx + env(safe-area-inset-top)) var(--store-gutter, 36rpx) 12rpx;
  box-sizing: border-box;
  background: transparent;
}
.screen-header.centered {
  min-height: calc(92rpx + env(safe-area-inset-top));
  padding: calc(10rpx + env(safe-area-inset-top)) 20rpx 10rpx;
}
.screen-header.with-border {
  border-bottom: 1rpx solid var(--store-line);
  background: var(--store-surface);
}
.screen-header__left {
  display: flex;
  align-items: center;
  min-width: 0;
  gap: 8rpx;
}
.screen-heading {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.screen-title {
  display: block;
  color: var(--store-text);
  font-size: 46rpx;
  font-weight: 700;
  line-height: 1.18;
  letter-spacing: -0.02em;
}
.screen-header.centered .screen-heading {
  position: absolute;
  left: 50%;
  top: calc(50% + env(safe-area-inset-top) / 2);
  transform: translate(-50%, -50%);
  align-items: center;
  text-align: center;
  max-width: 62%;
}
.screen-header.centered .screen-title {
  font-size: 32rpx;
  font-weight: 650;
  letter-spacing: -0.01em;
}
.screen-header.centered .screen-header__left {
  min-width: max(44px, 76rpx);
}
.screen-header.centered .screen-actions {
  margin-left: auto;
}
.screen-subtitle {
  display: block;
  margin-top: 4rpx;
  color: var(--store-muted);
  font-size: 22rpx;
  line-height: 1.3;
}
.screen-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4rpx;
  flex-shrink: 0;
}
.screen-back {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: max(44px, 76rpx);
  height: max(44px, 76rpx);
  border-radius: 50%;
  color: var(--store-text);
  background: transparent;
  transition: transform 90ms cubic-bezier(.22,.75,.2,1), background-color 120ms ease;
  &:active {
    background: var(--store-soft);
    transform: scale(0.95);
  }
}
.screen-back .back-icon {
  display: block;
  width: 40rpx;
  height: 40rpx;
}
</style>
