<template>
  <view class="review-page">
    <view class="rating-area"><text>评分</text>
      <view class="stars"><text v-for="i in 5" :key="i" class="star" :class="{active:rating>=i}" @click="rating=i">★</text></view>
    </view>
    <textarea v-model="content" placeholder="请输入评价内容" :maxlength="500" />
    <ImageUploader v-model="images" :max="3" />
    <view class="btn" :class="{ submitting }" @click="submit">{{ submitting ? '提交中...' : '提交评价' }}</view>
  </view>
</template>
<script setup>
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import ImageUploader from '@/components/ImageUploader.vue'
import { addReview } from '@/api/review'
const orderId = ref(0)
const rating = ref(5)
const content = ref('')
const images = ref([])
const submitting = ref(false)
onLoad((opts) => { orderId.value = opts.orderId })
async function submit() {
  if (submitting.value) return
  if (!content.value.trim()) return uni.showToast({title:'请输入评价',icon:'none'})
  submitting.value = true
  try {
    await addReview({ orderId: orderId.value, rating: rating.value, content: content.value.trim(), images: images.value.join(',') })
    uni.showToast({title:'评价成功'})
    setTimeout(() => uni.navigateBack(), 1500)
  } catch (_) { submitting.value = false }
}
</script>
<style lang="scss" scoped>
.review-page {
  padding: 24rpx var(--store-gutter, 36rpx) 60rpx;
  background: var(--store-bg, #F5F5F6);
  min-height: var(--app-page-height, 100vh);
  box-sizing: border-box;
}
.rating-area {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20rpx;
  margin-bottom: 24rpx;
  background: var(--store-surface);
  padding: 28rpx 32rpx;
  border-radius: 36rpx;
  box-shadow: var(--store-shadow);
  color: var(--store-text);
  font-size: 29rpx;
  font-weight: 600;
}
.stars { display: flex; gap: 10rpx; }
.star { font-size: 46rpx; color: var(--store-soft); &.active { color: var(--store-text); } }
textarea {
  width: 100%;
  height: 240rpx;
  background: var(--store-surface);
  border-radius: 32rpx;
  padding: 26rpx 28rpx;
  box-sizing: border-box;
  font-size: 28rpx;
  margin-bottom: 24rpx;
  color: var(--store-text);
  box-shadow: var(--store-shadow);
}
.btn {
  height: 92rpx;
  line-height: 92rpx;
  text-align: center;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-weight: 600;
  font-size: 30rpx;
  border-radius: 30rpx;
  margin-top: 40rpx;
}
</style>
