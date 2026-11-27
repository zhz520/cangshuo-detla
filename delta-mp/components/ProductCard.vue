<template>
  <view ref="cardRef" class="product-card" :class="{ dense }" @click="goDetail">
    <view class="cover-box" :style="coverBoxStyle">
      <AppImage
        class="cover"
        :src="product.coverImage"
        :mode="coverMode"
        fallback="/static/icons/图片.svg"
      />
    </view>
    <view class="info">
      <text class="name text-ellipsis-2">{{ product.name }}</text>
      <view v-if="product.subtitle" class="subtitle-wrap">
        <text class="subtitle text-ellipsis">{{ product.subtitle }}</text>
      </view>
      <view class="bottom">
        <text class="price">¥{{ displayPrice }}</text>
        <view class="go-arrow" aria-hidden="true">
          <image src="/static/icons/arrow-right.svg" mode="aspectFit" />
        </view>
      </view>
    </view>
  </view>
</template>

<script setup>
import AppImage from '@/components/AppImage.vue'
import { computed, ref } from 'vue'
import { navigateWithSharedMedia } from '@/utils/shared-transition.mjs'

const props = defineProps({
  product: { type: Object, required: true },
  coverHeight: { type: Number, default: 220 },
  coverMode: { type: String, default: 'aspectFill' },
  dense: { type: Boolean, default: false },
  designatedPlayerId: { type: [String, Number], default: '' }
})
const cardRef = ref(null)

const displayPrice = computed(() => Number(props.product.price || 0).toFixed(2))
const coverBoxStyle = computed(() => props.coverHeight && props.coverHeight !== 220 ? { aspectRatio: '16 / 9' } : { aspectRatio: '16 / 9' })

function goDetail() {
  const suffix = props.designatedPlayerId ? '&playerId=' + props.designatedPlayerId : ''
  const root = cardRef.value?.$el || cardRef.value
  const source = typeof root?.querySelector === 'function' ? (root.querySelector('.cover-box') || root.querySelector('.cover')) : null
  navigateWithSharedMedia({
    source,
    targetSelector: '[data-shared-target="product"]',
    navigate: () => new Promise(resolve => uni.navigateTo({ url: '/pages/product/detail?id=' + props.product.id + suffix, complete: resolve }))
  })
}
</script>

<style lang="scss" scoped>
.product-card {
  min-width: 0;
  overflow: hidden;
  border: 0;
  border-radius: 36rpx;
  background: var(--store-surface);
  box-shadow: none;

  .cover-box {
    width: 100%;
    aspect-ratio: 16 / 9;
    overflow: hidden;
    background: var(--store-soft);
  }

  .cover {
    display: block;
    width: 100%;
    height: 100%;
    background: var(--store-soft);
  }

  .info {
    padding: 20rpx 20rpx 22rpx;
    overflow: hidden;
    min-width: 0;

    .name {
      display: -webkit-box;
      overflow: hidden;
      color: var(--store-text);
      font-size: 28rpx;
      font-weight: 650;
      line-height: 1.35;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: 2;
    }

    .subtitle-wrap {
      min-width: 0;
      overflow: hidden;
      margin-top: 6rpx;
    }
    .subtitle {
      display: block;
      color: var(--store-regular);
      font-size: 22rpx;
      line-height: 1.4;
    }

    .bottom {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10rpx;
      margin-top: 14rpx;
    }
    .price {
      color: var(--store-text);
      font-size: 32rpx;
      font-weight: 750;
      line-height: 1;
      font-variant-numeric: tabular-nums;
    }
    .go-arrow {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 30rpx;
      height: 30rpx;
      flex-shrink: 0;
      background: transparent;
      image { width: 26rpx; height: 26rpx; }
    }
  }
}

.product-card.dense .info { padding: 14rpx 16rpx 16rpx; }
</style>
