<template>
  <view class="load-feedback" :class="['load-' + phase, 'variant-' + variant]" role="status" aria-live="polite" :aria-busy="true" :aria-label="phase === 'more' ? '正在加载更多' : phase === 'refresh' ? '正在刷新' : '正在加载'">
    <view v-if="phase === 'initial' && variant === 'detail'" aria-hidden="true" class="skeleton-detail">
      <view class="skeleton-hero" />
      <view class="skeleton-detail-head">
        <view class="line" style="width: 24%; height: 22rpx" />
        <view class="line" style="width: 62%; height: 38rpx" />
        <view class="line" style="width: 44%; height: 24rpx" />
        <view class="line" style="width: 30%; height: 42rpx; margin-top: 8rpx" />
      </view>
      <view class="skeleton-detail-card">
        <view class="line" style="width: 30%; height: 28rpx" />
        <view class="line" style="width: 100%; height: 24rpx" />
        <view class="line" style="width: 88%; height: 24rpx" />
        <view class="line" style="width: 72%; height: 24rpx" />
      </view>
    </view>
    <view v-else-if="phase === 'initial'" aria-hidden="true" class="skeleton">
      <view v-for="index in count" :key="index" class="skeleton-card">
        <view class="skeleton-media" />
        <view class="skeleton-copy">
          <view class="line" style="width: 66%" />
          <view class="line" style="width: 88%; height: 20rpx" />
          <view class="line" style="width: 36%; height: 26rpx" />
        </view>
      </view>
    </view>
    <view v-else class="load-inline"><view class="load-dot" /><text>{{ phase === 'more' ? '加载更多' : '刷新中' }}</text></view>
  </view>
</template>
<script setup>
defineProps({
  phase: { type: String, default: 'initial', validator: v => ['initial', 'refresh', 'more'].includes(v) },
  variant: { type: String, default: 'list', validator: v => ['list', 'detail'].includes(v) },
  count: { type: Number, default: 3 }
})
</script>
<style scoped>
.load-feedback { padding: 16rpx 0; color: var(--store-regular); text-align: center; font-size: 24rpx; line-height: 1.5; }
.load-initial { padding: 8rpx 0 24rpx; }
.skeleton { display: flex; flex-direction: column; gap: 20rpx; }
.skeleton-card {
  display: flex;
  align-items: center;
  gap: 22rpx;
  padding: 20rpx;
  border-radius: 34rpx;
  background: var(--store-surface, #FFFFFF);
}
.skeleton-media, .skeleton-hero, .line {
  background: var(--store-soft, #F0F0F2);
}
.skeleton-media {
  width: 204rpx;
  aspect-ratio: 16 / 9;
  height: 115rpx;
  flex-shrink: 0;
  border-radius: 20rpx;
}
.skeleton-copy { flex: 1; min-width: 0; display: flex; flex-direction: column; justify-content: center; gap: 14rpx; }
.line { height: 24rpx; border-radius: 10rpx; }
.skeleton-detail { display: flex; flex-direction: column; gap: 24rpx; }
.skeleton-hero { width: 100%; aspect-ratio: 16 / 9; border-radius: 42rpx; }
.skeleton-detail-head { display: flex; flex-direction: column; gap: 14rpx; padding: 8rpx 4rpx; }
.skeleton-detail-card { display: flex; flex-direction: column; gap: 22rpx; padding: 30rpx; border-radius: 36rpx; background: var(--store-surface, #FFFFFF); }
.load-inline { display: inline-flex; align-items: center; gap: 10rpx; padding: 10rpx 22rpx; border-radius: 999rpx; background: var(--store-soft, #F0F0F2); color: var(--store-regular); }
.load-dot { width: 10rpx; height: 10rpx; border-radius: 50%; background: currentColor; opacity: .55; }
@media (prefers-reduced-motion: no-preference) {
  .skeleton-media, .skeleton-hero, .line { animation: v3-skeleton-pulse 1.4s ease-in-out infinite alternate; }
  .load-dot { animation: load-dot 900ms ease-in-out infinite alternate; }
}
@keyframes v3-skeleton-pulse { from { opacity: 1; } to { opacity: 0.48; } }
@keyframes load-dot { to { opacity: .2; transform: scale(.7); } }
</style>
