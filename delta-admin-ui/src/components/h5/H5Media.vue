<script setup>
import { ref, watch } from 'vue'
import H5Icon from './H5Icon.vue'

const props = defineProps({
  src: { type: String, default: '' }, alt: { type: String, default: '' },
  ratio: { type: [String, Number], default: 1 }, fit: { type: String, default: 'cover' }, lazy: { type: Boolean, default: true }
})
const state = ref('loading')
watch(() => props.src, () => { state.value = 'loading' }, { flush: 'sync' })
// Ignore events from an image replaced while a virtual list row was being reused.
const img = ref(null)
function settle(event, next) { if (event.target === img.value) state.value = next }
</script>

<template>
  <span class="h5-media" :style="{ aspectRatio: String(ratio) }">
    <img v-if="src && state !== 'error'" :key="src" ref="img" :src="src" :alt="alt" :style="{ objectFit: fit }"
      :loading="lazy ? 'lazy' : 'eager'" decoding="async" :class="{ ready: state === 'ready' }"
      @load="settle($event, 'ready')" @error="settle($event, 'error')" />
    <span v-if="!src || state === 'error'" class="h5-media-fallback" :role="alt ? 'img' : undefined" :aria-label="alt || undefined">
      <slot name="fallback"><H5Icon name="image" /></slot>
    </span>
  </span>
</template>

<style scoped>
.h5-media { display: block; position: relative; min-width: 0; overflow: hidden; border-radius: var(--h5-control-radius); background: var(--h5-soft); }
img,.h5-media-fallback { position: absolute; inset: 0; width: 100%; height: 100%; }
img { display: block; opacity: 0; }
img.ready { opacity: 1; }
.h5-media-fallback { display: grid; place-items: center; color: var(--h5-muted); }
@media (prefers-reduced-motion: no-preference) { img { transition: opacity 220ms ease-out; } }
</style>
