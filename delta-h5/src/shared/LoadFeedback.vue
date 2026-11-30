<script setup lang="ts">
import UiIcon from './UiIcon.vue'
import PendingSkeleton from './PendingSkeleton.vue'
defineProps<{ pending?: boolean; error?: string; empty?: boolean }>()
defineEmits<{ retry: [] }>()
</script>
<template>
  <div v-if="error" class="card stack feedback-error" role="alert">
    <p>{{ error }}</p>
    <button class="button" type="button" @click="$emit('retry')">重试</button>
  </div>
  <PendingSkeleton v-else-if="pending" label="加载中"/>
  <p v-else-if="empty" class="empty feedback-empty" role="status"><UiIcon name="ui-tray" :size="24"/><span>暂无内容</span></p>
</template>

<style scoped>.feedback-empty{display:grid;justify-items:center;align-content:center;gap:var(--ui-space-2);padding-block:var(--ui-space-6);color:var(--muted)}</style>
