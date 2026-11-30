<script setup lang="ts">
import { ref } from 'vue'
import MediaImage from '../../shared/MediaImage.vue'
import GalleryPreview from '../../shared/GalleryPreview.vue'

defineProps<{urls:string[];flat?:boolean}>()
const gallery=ref<InstanceType<typeof GalleryPreview>>()
</script>
<template>
  <section v-if="urls.length" class="stack album-section" :class="{flat}">
    <header class="album-head"><h3>相册</h3><span class="muted">{{urls.length}} 张</span></header>
    <div class="album-grid"><button v-for="(url,i) in urls" :key="i" type="button" aria-haspopup="dialog"
      :aria-label="'预览打手相册第 '+(i+1)+' 张'" @click="gallery?.open(i,$event.currentTarget)">
      <MediaImage :src="url" alt="打手相册照片"/>
    </button></div>
    <GalleryPreview ref="gallery" :urls="urls" label="打手相册"/>
  </section>
</template>
<style scoped>
.album-section.flat{padding:0;background:transparent;box-shadow:none;border-radius:0}
.album-section.flat:not(:first-child){padding-block-start:var(--ui-space-5);border-top:1px solid var(--line)}
.album-head{display:flex;align-items:center;justify-content:space-between;gap:var(--ui-space-2)}
.album-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:var(--ui-space-2)}
.album-grid button{border:0;padding:0;background:none}.album-grid .media{aspect-ratio:1;border-radius:var(--ui-radius-sm)}
</style>
