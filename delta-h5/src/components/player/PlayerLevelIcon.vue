<script setup lang="ts">
import { computed } from 'vue'
import { safeImage } from '../../shared/media'

const props = withDefaults(defineProps<{
  preset?: string | null
  url?: string | null
  size?: number
}>(), {
  size: 16
})

const PRESETS: Record<string, { color: string; path: string }> = {
  crown: { color: '#d99316', path: 'M3 18h18l-1.6-9.8-4 3.6L12 5.2 8.6 11.8l-4-3.6L3 18Zm1.5 2.5h15a1 1 0 0 1 0 2h-15a1 1 0 0 1 0-2Z' },
  diamond: { color: '#0284c7', path: 'M6.2 3h11.6l3.7 6-9.5 12L2.5 9 6.2 3Zm1.4 2L5.3 8.6h4.2L7.6 5Zm4.4 0-1.6 3.6h3.2L12 5Zm4.4 0-1.9 3.6h4.2L16.4 5ZM6 10.6l4.6 6.2-1.8-6.2H6Zm4.8 0 1.2 6.8 1.2-6.8h-2.4Zm4.4 0-1.8 6.2 4.6-6.2h-2.8Z' },
  shield: { color: '#2563eb', path: 'M12 2.5 4.5 5.6v5.8c0 4.9 3.2 9.2 7.5 10.6 4.3-1.4 7.5-5.7 7.5-10.6V5.6L12 2.5Zm0 3.2 4.2 1.7v4c0 3.1-1.9 5.9-4.2 7.1V5.7Z' },
  sword: { color: '#dc2626', path: 'M19.8 3.2c.6.6.6 1.5.2 2.1l-6.6 8.3 2.1 2.1-1.4 1.4-2.1-2.1-3.1 3.1 1 1-1.4 1.4-3.5-3.5 1.4-1.4 1 1 3.1-3.1-2.1-2.1 1.4-1.4 2.1 2.1 8.3-6.6c.6-.4 1.5-.4 2.1.2Z' },
  flame: { color: '#ea580c', path: 'M13.2 2.5c.4 3.4-1.7 5.2-2.9 6.8-.9 1.2-1.2 2.6-.7 3.9.6-1 1.8-1.5 2.7-2.2 1.2-.9 2-2.2 2.2-3.7 2.8 2 4.5 5 4.5 8.1 0 3.7-3.1 6.6-7 6.6s-7-2.9-7-6.6c0-4.6 3.5-8.9 8.2-12.9Z' },
  lightning: { color: '#eab308', path: 'M13.6 2 5 13.2h6l-1.4 8.8L19 10.6h-6L13.6 2Z' },
  star: { color: '#f59e0b', path: 'M12 2.4 14.9 8.3l6.5.9-4.7 4.6 1.1 6.5L12 17.2l-5.8 3.1 1.1-6.5-4.7-4.6 6.5-.9L12 2.4Z' },
  wings: { color: '#7c3aed', path: 'M2.5 7.5c3.2.2 6.2 1.8 8.2 4.4l1.3 1.7 1.3-1.7c2-2.6 5-4.2 8.2-4.4-.7 3.4-2.6 6.4-5.5 8.2l1.8 1.5c-2.2.7-4.3.4-5.8-.7-1.5 1.1-3.6 1.4-5.8.7l1.8-1.5C5.1 13.9 3.2 10.9 2.5 7.5Z' },
  lotus: { color: '#db2777', path: 'M12 3.5c2 2.5 3 5.2 3 7.8 0 2.1-.8 3.9-3 5.2-2.2-1.3-3-3.1-3-5.2 0-2.6 1-5.3 3-7.8Zm-6.6 4c2.3.9 3.9 2.6 4.4 5.1-1.9 1.6-4.2 2.2-6.5 1.8.4-2.6 1-4.8 2.1-6.9Zm13.2 0c1.1 2.1 1.7 4.3 2.1 6.9-2.3.4-4.6-.2-6.5-1.8.5-2.5 2.1-4.2 4.4-5.1ZM5 17.5c2.2 1.4 4.6 2 7 2s4.8-.6 7-2c-1.8 2.2-4.2 3.5-7 3.5s-5.2-1.3-7-3.5Z' },
  dragon: { color: '#059669', path: 'M16.8 3.2c1.8 1 3.2 2.9 3.2 5.3 0 2.6-1.6 4.6-4 5.4l2.2 3.6-2.8 1.3-2.5-3.9c-.8.1-1.6.1-2.4-.1l-2.7 4.2-2.6-1.5 2.5-3.9C5.5 12.5 4 10.4 4 7.9c0-2.2 1.3-4.1 3.2-4.9l1.2 2.3C7.2 5.9 6.5 7 6.5 8.2c0 2.1 1.9 3.8 5.5 3.8 3.2 0 5.3-1.4 5.3-3.5 0-1.3-.7-2.4-1.8-3.1l1.3-2.2Z' },
  phoenix: { color: '#e11d48', path: 'M12 3c2.4 1.6 4 4.2 4 7 0 1.4-.4 2.8-1.1 4 2.4-.9 4.5-2.7 5.6-5.2.5 3.6-1.2 7.3-4.6 9.3-1.3.8-2.6 1.3-3.9 2.9-1.3-1.6-2.6-2.1-3.9-2.9-3.4-2-5.1-5.7-4.6-9.3 1.1 2.5 3.2 4.3 5.6 5.2-.7-1.2-1.1-2.6-1.1-4 0-2.8 1.6-5.4 4-7Z' },
  trident: { color: '#0891b2', path: 'M12 2.5 14.5 6h-1.5v5.2l3.5-1.5V6.8L15.2 6l2.5-2.6L20.2 6l-1.3.8v4.3l-5.9 2.6V21h-2v-7.3L5.1 11.1V6.8L3.8 6l2.5-2.6L8.8 6l-1.3.8v2.9L11 11.2V6H9.5L12 2.5Z' },
  gem: { color: '#9333ea', path: 'M12 2 4.5 9.5 12 22l7.5-12.5L12 2Zm0 3.6 3.9 3.9L12 16.4 8.1 9.5 12 5.6Z' },
  medal: { color: '#b45309', path: 'M7 2.5h10l-2.2 5.6a6 6 0 1 1-5.6 0L7 2.5Zm5 8.5a3.5 3.5 0 1 0 0 7 3.5 3.5 0 0 0 0-7Z' },
  trophy: { color: '#ca8a04', path: 'M6 3h12v3h3v2.5c0 2.6-1.9 4.7-4.5 5a5.5 5.5 0 0 1-3.5 2.4V18h3v2.5H8V18h3v-2.1a5.5 5.5 0 0 1-3.5-2.4C4.9 13.2 3 11.1 3 8.5V6h3V3Zm-1 5v.5c0 1.4.9 2.6 2.2 2.9-.1-.7-.2-1.4-.2-2.2V8H5Zm14 0h-2v1.2c0 .8-.1 1.5-.2 2.2 1.3-.3 2.2-1.5 2.2-2.9V8Z' },
  spark: { color: '#4f46e5', path: 'M12 2 14.3 9.7 22 12l-7.7 2.3L12 22l-2.3-7.7L2 12l7.7-2.3L12 2Z' }
}

const customSrc = computed(() => props.preset === 'custom' ? safeImage(props.url ?? undefined) : '')
const builtin = computed(() => {
  const key = String(props.preset || '').trim().toLowerCase()
  return key && key !== 'custom' ? PRESETS[key] ?? null : null
})
</script>

<template>
  <img
    v-if="customSrc"
    :src="customSrc"
    alt=""
    aria-hidden="true"
    class="player-level-icon-img"
    :style="{ width: size + 'px', height: size + 'px' }"
  />
  <svg
    v-else-if="builtin"
    viewBox="0 0 24 24"
    aria-hidden="true"
    class="player-level-icon-svg"
    :style="{ width: size + 'px', height: size + 'px', color: builtin.color }"
  >
    <path :d="builtin.path" fill="currentColor" />
  </svg>
</template>

<style scoped>
.player-level-icon-img,
.player-level-icon-svg {
  display: inline-block;
  vertical-align: middle;
  flex: none;
  object-fit: contain;
  background: transparent;
}
</style>
