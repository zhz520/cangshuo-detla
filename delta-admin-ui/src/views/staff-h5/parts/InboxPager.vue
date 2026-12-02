<template>
  <nav v-if="page > 1 || hasMore" class="inbox-pager" aria-label="列表翻页">
    <button type="button" :disabled="busy || page <= 1" @click="$emit('change', page - 1)">上一页</button>
    <span>第 {{ page }} 页</span>
    <button type="button" :disabled="busy || !hasMore" @click="$emit('change', page + 1)">下一页</button>
  </nav>
</template>
<script setup>
defineProps({ page: Number, hasMore: Boolean, busy: Boolean })
defineEmits(['change'])
</script>
