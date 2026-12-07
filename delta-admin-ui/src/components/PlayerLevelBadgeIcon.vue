<template>
  <img
    v-if="customSrc"
    :src="customSrc"
    alt=""
    aria-hidden="true"
    class="lvl-icon-img"
    :style="{ width: size + 'px', height: size + 'px' }"
  />
  <span
    v-else-if="meta"
    class="lvl-icon-wrap"
    :class="'lvl-motion-' + meta.motion"
    :style="{ width: size + 'px', height: size + 'px', '--lvl-glow': meta.glow }"
    aria-hidden="true"
  >
    <svg viewBox="0 0 24 24" class="lvl-icon-svg">
      <defs>
        <linearGradient :id="gradId" x1="12%" y1="6%" x2="88%" y2="94%">
          <stop offset="0%" :stop-color="meta.gradient[0]" />
          <stop offset="50%" :stop-color="meta.gradient[1]" />
          <stop offset="100%" :stop-color="meta.gradient[2]" />
        </linearGradient>
      </defs>
      <template v-if="meta.style === 'stroke'">
        <path
          :d="meta.path"
          fill="none"
          :stroke="`url(#${gradId})`"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
        <path
          v-if="meta.accent"
          :d="meta.accent"
          fill="none"
          :stroke="meta.gradient[1]"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
          class="lvl-icon-accent"
        />
      </template>
      <template v-else>
        <path :d="meta.path" :fill="`url(#${gradId})`" />
        <path v-if="meta.accent" :d="meta.accent" :fill="meta.gradient[0]" class="lvl-icon-accent" />
      </template>
    </svg>
  </span>
</template>

<script setup>
import { computed, useId } from 'vue'
import { getPlayerLevelIconPreset, normalizePlayerLevelIconUrl } from '@/utils/player-level-icons'

const props = defineProps({
  preset: { type: String, default: '' },
  url: { type: String, default: '' },
  size: { type: Number, default: 18 }
})

const gradId = 'adm-lvl-' + useId()
const meta = computed(() => getPlayerLevelIconPreset(props.preset))
const customSrc = computed(() => (props.preset ?? '').trim().toLowerCase() === 'custom' ? normalizePlayerLevelIconUrl(props.url) : '')
</script>

<style scoped>
.lvl-icon-img,
.lvl-icon-wrap {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  vertical-align: middle;
  flex: none;
  background: transparent;
}
.lvl-icon-img {
  object-fit: contain;
}
.lvl-icon-svg {
  width: 100%;
  height: 100%;
  overflow: visible;
}
.lvl-motion-gold {
  animation: lvl-gold-shimmer 3.2s ease-in-out infinite;
}
.lvl-motion-ember {
  animation: lvl-ember-pulse 2.6s ease-in-out infinite;
}
.lvl-motion-aura {
  animation: lvl-aura-float 3.4s ease-in-out infinite;
}
.lvl-motion-prism {
  animation: lvl-prism-glint 2.9s ease-in-out infinite;
}
.lvl-motion-gleam {
  animation: lvl-blade-gleam 3.1s ease-in-out infinite;
}
.lvl-icon-accent {
  transform-origin: center;
  animation: lvl-sparkle 2.4s ease-in-out infinite;
}
@keyframes lvl-gold-shimmer {
  0%, 100% { transform: translateY(0) scale(1); filter: drop-shadow(0 0 2px var(--lvl-glow)) brightness(1); }
  50% { transform: translateY(-1px) scale(1.06); filter: drop-shadow(0 0 6px var(--lvl-glow)) brightness(1.18); }
}
@keyframes lvl-ember-pulse {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 2px var(--lvl-glow)) saturate(1); }
  50% { transform: scale(1.08); filter: drop-shadow(0 0 7px var(--lvl-glow)) saturate(1.25) brightness(1.12); }
}
@keyframes lvl-aura-float {
  0%, 100% { transform: translateY(0) rotate(0deg); filter: drop-shadow(0 0 2px var(--lvl-glow)); }
  50% { transform: translateY(-1.5px) rotate(3deg); filter: drop-shadow(0 0 7px var(--lvl-glow)) brightness(1.14); }
}
@keyframes lvl-prism-glint {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 2px var(--lvl-glow)) brightness(1); }
  35% { transform: scale(1.07); filter: drop-shadow(0 0 6px var(--lvl-glow)) brightness(1.24); }
  65% { transform: scale(0.99); filter: drop-shadow(0 0 3px var(--lvl-glow)) brightness(1.05); }
}
@keyframes lvl-blade-gleam {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 1.5px var(--lvl-glow)) contrast(1); }
  50% { transform: scale(1.05); filter: drop-shadow(0 0 5px var(--lvl-glow)) brightness(1.16) contrast(1.08); }
}
@keyframes lvl-sparkle {
  0%, 100% { opacity: 0.72; transform: scale(0.92); }
  50% { opacity: 1; transform: scale(1.1); }
}
@media (prefers-reduced-motion: reduce) {
  .lvl-icon-wrap,
  .lvl-icon-accent {
    animation: none;
  }
}
</style>
