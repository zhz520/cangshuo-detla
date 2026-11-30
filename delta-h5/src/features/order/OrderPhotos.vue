<script setup lang="ts">
import { computed,ref } from 'vue'
import { imageList } from '../../shared/publicImage'
import MediaImage from '../../shared/MediaImage.vue'
import GalleryPreview from '../../shared/GalleryPreview.vue'
const props=defineProps<{images?:string;label:string}>()
const urls=computed(()=>imageList(props.images)), gallery=ref<InstanceType<typeof GalleryPreview>>()
</script>
<template>
  <div v-if="urls.length" class="photos">
    <button v-for="(url,i) in urls" :key="i" type="button" class="photo" aria-haspopup="dialog" :aria-label="'预览'+label+' '+(i+1)" @click="gallery?.open(i,$event.currentTarget)">
      <MediaImage :src="url" :alt="label"/>
    </button>
    <GalleryPreview ref="gallery" :urls="urls" :label="label"/>
  </div>
</template>
<style scoped>
.photos{display:grid;gap:var(--ui-space-2);grid-template-columns:repeat(auto-fill,minmax(min(100%,4rem),1fr))}
.photo{width:100%;max-width:6.5rem;aspect-ratio:1;background:var(--surface);border:1px solid var(--line);border-radius:var(--ui-radius-md);padding:0;overflow:hidden}
.photo :deep(.media){display:block;height:100%;aspect-ratio:1}
.photo :deep(img){width:100%;height:100%;object-fit:cover}
</style>
