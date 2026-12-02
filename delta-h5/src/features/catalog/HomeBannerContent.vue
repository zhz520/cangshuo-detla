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
.art,.art :deep(.media){display:block;width:100%;height:100%;border-radius:inherit}
.art :deep(.media){aspect-ratio:auto}
.art :deep(img){object-fit:var(--banner-fit);object-position:center}
/* Let the browser resolve intrinsic size in SSR and CSR, not a mounted load handler.
   The configured ratio only reserves space until dimensions are known (or if the image fails). */
.art.original,.original :deep(.media){height:auto}
.original :deep(.media):not(:has(img)){aspect-ratio:var(--store-banner-ratio)}
.original :deep(img){height:auto;aspect-ratio:auto var(--store-banner-ratio);object-fit:contain}
</style>
