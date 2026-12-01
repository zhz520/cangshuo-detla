<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { safeImage } from './media'
const props = defineProps<{ src?: string; alt?: string; eager?: boolean; fallbacks?: readonly (string | undefined)[] }>()
const rejected = ref(new Set<string>())
const candidates = computed(() => [...new Set([props.src,...(props.fallbacks ?? [])].map(safeImage).filter(Boolean))])
watch(candidates, next => {
  // A late logo or another changed fallback must not retry the same broken URL.
  for (const candidate of rejected.value) if (!next.includes(candidate)) rejected.value.delete(candidate)
}, { flush:'sync' })
const url = computed(() => candidates.value.find(candidate => !rejected.value.has(candidate)) ?? '')
const image=ref<HTMLImageElement>(), loaded=ref(false), reveal=ref(false), portrait=ref(false)
let started=performance.now()
watch(url,()=>{started=performance.now();loaded.value=false;reveal.value=false;portrait.value=false},{flush:'sync'})
function settle(el:EventTarget|null|undefined){
  if(!(el instanceof HTMLImageElement)||el!==image.value||el.getAttribute('src')!==url.value||!el.complete)return
  if(!el.naturalWidth){
    rejected.value.add(url.value)
    return
  }
  portrait.value=el.naturalHeight>el.naturalWidth*1.15
  reveal.value=performance.now()-started>=240
  loaded.value=true
}
onMounted(()=>settle(image.value))
</script>
<template>
  <span class="media" :data-media-state="!url ? 'unavailable' : loaded ? 'ready' : 'loading'">
    <img v-if="url" :key="url" ref="image" :src="url" :alt="alt ?? ''" :loading="eager ? 'eager' : 'lazy'"
      :class="{ loaded,reveal,portrait }" decoding="async" @load="settle($event.currentTarget)" @error="settle($event.currentTarget)">
    <span v-else-if="alt" class="media-label">{{ alt }}</span>
  </span>
</template>
<style scoped>
.media { position: relative; }
img { height: 100%; width: 100%; object-fit: cover; display: block; opacity: 0; }
@media (prefers-reduced-motion: no-preference) {
  img.reveal { transition: opacity var(--ui-motion-normal) ease; }
}
img.loaded, :global([data-ssr-showing] .media img) { opacity: 1; }
.media-label { position: absolute; inset: 12%; display: grid; align-content: center; text-align: center; overflow: hidden; font-size: var(--ui-font-caption); color: var(--muted); }
@media (prefers-reduced-motion: no-preference) {
  [data-media-state="loading"]::before { content: ""; position: absolute; inset: 0; pointer-events: none; background: var(--surface); opacity: 0;
    animation: media-wait 1.3s ease-in-out .24s 3 alternate; }
}
@keyframes media-wait { to { opacity: .5; } }
</style>
