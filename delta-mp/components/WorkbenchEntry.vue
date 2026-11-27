<template>
  <view class="workbench-entry" @click="open">
    <view class="workbench-copy">
      <text class="workbench-title">{{ title }}</text>
      <text class="workbench-caption">{{ caption }}</text>
    </view>
    <text v-if="pending" class="workbench-count">{{ pending > 99 ? '99+' : pending }}</text>
    <text v-if="unread" class="workbench-dot" aria-label="有未读待办" />
    <text class="workbench-arrow">›</text>
  </view>
</template>
<script setup>
import { computed } from 'vue'
import { useRemindStore } from '@/store/remind'
defineProps({ title: { type: String, default: '待办中心' } })
const store = useRemindStore()
const pending = computed(() => store.summary?.pending || 0)
const unread = computed(() => store.workbenchUnread)
const caption = computed(() => {
  if (!store.summary) return '查看需要处理的事项'
  if (!pending.value) return '暂无待处理事项'
  return store.summary.urgent ? store.summary.urgent + ' 项需要优先处理' : '查看需要处理的事项'
})
function open() { uni.navigateTo({ url: '/pages/workbench/index' }) }
</script>
<style scoped>
.workbench-entry { margin: 20rpx var(--store-gutter, 36rpx); padding: 26rpx 30rpx; border-radius: 36rpx; background: var(--store-surface); box-shadow: var(--store-shadow); display: flex; align-items: center; gap: 14rpx; }
.workbench-copy { flex: 1; min-width: 0; }
.workbench-title, .workbench-caption { display: block; }
.workbench-title { font-size: 29rpx; font-weight: 600; color: var(--store-text); }
.workbench-caption { font-size: 23rpx; color: var(--store-muted); margin-top: 6rpx; }
.workbench-count { padding: 4rpx 14rpx; border-radius: 999rpx; background: var(--store-soft); color: var(--store-text); font-size: 23rpx; font-weight: 600; }
.workbench-dot { width: 14rpx; height: 14rpx; background: var(--store-danger, #AE3838); border-radius: 50%; }
.workbench-arrow { font-size: 32rpx; color: var(--store-muted); }
</style>
