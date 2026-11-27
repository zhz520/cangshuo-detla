<template>
  <view class="status-tag" :class="toneClass">
    {{ statusText }}
  </view>
</template>

<script setup>
import { computed } from 'vue'
import { ORDER_STATUS_TEXT, ORDER_STATUS_COLOR } from '@/utils/constants'

const props = defineProps({
  status: { type: String, default: '' },
  textMap: { type: Object, default: () => ORDER_STATUS_TEXT },
  colorMap: { type: Object, default: () => ORDER_STATUS_COLOR }
})

const statusText = computed(() => props.textMap[props.status] || props.status)
const toneClass = computed(() => {
  const s = String(props.status || '').toUpperCase()
  if (['REFUNDING', 'REFUNDED', 'DISPUTE', 'REJECTED', 'FAILED', 'FROZEN', 'ARBITRATED'].includes(s)) return 'tone-danger'
  if (['CANCELLED', 'CLOSED', 'EXPIRED', 'OFFLINE'].includes(s)) return 'tone-muted'
  if (['PENDING_PAYMENT', 'PENDING', 'IN_PROGRESS', 'ASSIGNED', 'ACCEPTED', 'WAITING_TEAMMATE'].includes(s)) return 'tone-active'
  return 'tone-neutral'
})
</script>

<style lang="scss" scoped>
.status-tag {
  display: inline-flex;
  align-items: center;
  font-size: 22rpx;
  font-weight: 600;
  padding: 6rpx 16rpx;
  border-radius: 999rpx;
  white-space: nowrap;
  background: var(--store-soft, #F0F0F2);
  color: var(--store-text, #171719);
}
.tone-active {
  background: var(--store-primary, #171719);
  color: var(--store-onprimary, #FFFFFF);
}
.tone-muted {
  background: var(--store-soft, #F0F0F2);
  color: var(--store-muted, #929398);
}
.tone-danger {
  background: rgba(174, 56, 56, 0.1);
  color: var(--store-danger, #AE3838);
}
</style>
