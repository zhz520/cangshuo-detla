<template>
  <div v-if="images.length" class="review-images">
    <div v-for="(url, index) in compact ? images.slice(0, 1) : images" :key="url" class="image-actions">
      <button type="button" class="image-button" :aria-label="compact ? `查看 ${images.length} 张评价图片` : `查看第 ${index + 1} 张评价图片`"
        aria-haspopup="dialog" @click="previewIndex = index">
        <img :src="thumbnailUrl(url, 160)" loading="lazy" alt="" />
        <span v-if="compact && images.length > 1" class="image-count">+{{ images.length - 1 }}</span>
      </button>
      <el-button v-if="editable" text type="danger" :disabled="disabled" :aria-label="`移除第 ${index + 1} 张评价图片`"
        @click="$emit('remove', index)">移除</el-button>
    </div>
    <el-image-viewer v-if="previewIndex !== null" :url-list="images" :initial-index="previewIndex" teleported
      @close="previewIndex = null" />
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { thumbnailUrl } from '@/utils/image'

defineProps({ images: { type: Array, required: true }, editable: Boolean, disabled: Boolean, compact: Boolean })
defineEmits(['remove'])
const previewIndex = ref(null)
</script>

<style scoped>
.review-images { display: flex; flex-wrap: wrap; align-items: start; gap: 8px; }
.image-actions { display: grid; justify-items: center; }
.image-button { position: relative; display: grid; place-items: center; padding: 0; width: 52px; height: 52px; border: 1px solid var(--el-border-color); border-radius: 8px; overflow: hidden; cursor: pointer; background: var(--el-fill-color-light); }
.image-button:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.image-button img { width: 100%; height: 100%; object-fit: cover; }
.image-count { position: absolute; inset: auto 0 0; background: var(--el-overlay-color); color: var(--el-color-white); line-height: 1.35; }
@media (max-width: 768px) { .image-actions :deep(.el-button) { min-height: 44px; } }
</style>
