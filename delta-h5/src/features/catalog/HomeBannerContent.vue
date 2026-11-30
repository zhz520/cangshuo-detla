<script setup lang="ts">
import MediaImage from '../../shared/MediaImage.vue'
defineProps<{item:{imageUrl?:string;title?:string};eager:boolean}>()
</script>
<template>
  <span class="art">
    <MediaImage :src="item.imageUrl" :eager="eager" :alt="item.title || '活动图片'"/>
  </span>
</template>
<style scoped>
.art{display:block;height:100%;overflow-wrap:anywhere}
.art :deep(.media){height:100%;aspect-ratio:var(--store-banner-ratio);border-radius:inherit}
.art :deep(img){object-fit:cover;object-position:center}
.art :deep(img.portrait){object-position:center top}
</style>
