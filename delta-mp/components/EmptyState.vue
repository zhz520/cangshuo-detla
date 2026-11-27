<template>
  <view class="empty-state">
    <image v-if="image" class="empty-image v3-icon" :src="resolvedIcon" mode="aspectFit" />
    <text class="empty-text">{{ text }}</text>
    <text v-if="desc" class="empty-desc">{{ desc }}</text>
    <view v-if="buttonText" class="empty-btn" role="button" @click="$emit('action')">
      {{ buttonText }}
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'
const props = defineProps({
  text: { type: String, default: '暂无数据' },
  desc: { type: String, default: '' },
  image: { type: String, default: '/static/icons/svc-empty.svg' },
  buttonText: { type: String, default: '' }
})
defineEmits(['action'])
const resolvedIcon = computed(() => {
  if (!props.image || /空空如也|暂无/.test(props.image)) return '/static/icons/svc-empty.svg'
  return props.image
})
</script>

<style lang="scss" scoped>
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 96rpx 36rpx;
  text-align: center;

  .empty-image {
    width: 72rpx;
    height: 72rpx;
    margin-bottom: 24rpx;
    opacity: 0.9;
  }

  .empty-text {
    font-size: 28rpx;
    font-weight: 600;
    color: var(--store-text);
  }

  .empty-desc {
    margin-top: 10rpx;
    font-size: 24rpx;
    color: var(--store-muted);
    line-height: 1.5;
  }

  .empty-btn {
    margin-top: 32rpx;
    padding: 18rpx 44rpx;
    font-size: 26rpx;
    font-weight: 650;
    color: var(--store-onprimary);
    background: var(--store-primary);
    border-radius: 30rpx;
  }
}
</style>
