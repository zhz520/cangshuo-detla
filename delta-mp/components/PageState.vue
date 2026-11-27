<template>
  <LoadFeedback v-if="loading && phase === 'initial'" :variant="variant" />
  <view v-else-if="error" class="page-state state-message" role="alert">
    <text class="state-title">暂时未能加载</text>
    <text class="state-caption">{{ error }}</text>
    <view class="state-retry" role="button" aria-label="重新加载" @click="$emit('retry')">重新加载</view>
  </view>
  <EmptyState v-else-if="empty && !loading" :text="emptyText" />
  <slot v-else />
  <LoadFeedback v-if="loading && phase !== 'initial'" :phase="phase" />
</template>
<script setup>
import LoadFeedback from './LoadFeedback.vue'
import EmptyState from './EmptyState.vue'
defineProps({
  loading: Boolean,
  phase: { type: String, default: 'initial' },
  variant: { type: String, default: 'list' },
  error: { type: String, default: '' },
  empty: Boolean,
  emptyText: { type: String, default: '暂无数据' }
})
defineEmits(['retry'])
</script>
<style scoped>
.page-state { padding: 24rpx; }
.state-caption { display: block; color: var(--store-regular); font-size: 25rpx; line-height: 1.6; text-align: center; }
.state-message {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 56rpx 36rpx;
  gap: 16rpx;
  border-radius: 36rpx;
  background: var(--store-surface);
}
.state-title { font-size: 30rpx; font-weight: 650; color: var(--store-text); }
.state-retry {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 76rpx;
  padding: 0 40rpx;
  font-size: 26rpx;
  font-weight: 650;
  border-radius: 30rpx;
  background: var(--store-primary);
  color: var(--store-onprimary);
  margin-top: 8rpx;
}
</style>
