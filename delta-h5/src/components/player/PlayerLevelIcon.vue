<script setup lang="ts">
import { computed, useId } from 'vue'
import { normalizePlayerLevelIconUrl } from './playerLevelIconUrl'

const props = withDefaults(defineProps<{
  preset?: string | null
  url?: string | null
  size?: number
}>(), {
  size: 16
})

type PresetDef = {
  style?: 'fill' | 'stroke'
  gradient: [string, string, string]
  glow: string
  motion: 'gold' | 'ember' | 'aura' | 'prism' | 'gleam'
  path: string
  accent?: string
}

const PRESETS: Record<string, PresetDef> = {
  crest_shield: {
    style: 'stroke',
    gradient: ['#94a3b8', '#475569', '#1e293b'],
    glow: 'rgba(100, 116, 139, 0.48)',
    motion: 'gleam',
    path: 'M12 2.8 20 6v5.4c0 4.2-3 7.7-8 9.8-5-2.1-8-5.6-8-9.8V6z',
    accent: 'm9 11.7 2 2 4-4'
  },
  crest_medal: {
    style: 'stroke',
    gradient: ['#60a5fa', '#2563eb', '#1e3a8a'],
    glow: 'rgba(59, 130, 246, 0.48)',
    motion: 'aura',
    path: 'M12 2.9a6.1 6.1 0 1 0 0 12.2 6.1 6.1 0 1 0 0-12.2ZM8 14l-2 7 4-2 2 1.5 2-1.5 4 2-2-7',
    accent: 'M10 9l2-2 2 2-2 2z'
  },
  crest_star: {
    style: 'stroke',
    gradient: ['#fbbf24', '#d97706', '#92400e'],
    glow: 'rgba(217, 119, 6, 0.52)',
    motion: 'gold',
    path: 'm12 2.8 2.8 5.8 6.4.9-4.6 4.5 1.1 6.3-5.7-3-5.7 3 1.1-6.3-4.6-4.5 6.4-.9z',
    accent: 'M12 10.4v3.1m-1.55-1.55h3.1'
  },
  crest_diamond: {
    style: 'stroke',
    gradient: ['#38bdf8', '#0284c7', '#0369a1'],
    glow: 'rgba(14, 165, 233, 0.52)',
    motion: 'prism',
    path: 'm7 4-4 5 9 11 9-11-4-5zM3 9h18',
    accent: 'M10 4 8.5 9 12 20l3.5-11L14 4'
  },
  crest_trophy: {
    style: 'stroke',
    gradient: ['#c084fc', '#9333ea', '#6b21a8'],
    glow: 'rgba(147, 51, 234, 0.52)',
    motion: 'aura',
    path: 'M7 4h10v6a5 5 0 0 1-10 0zm0 2H3v2a4 4 0 0 0 4 4m10-6h4v2a4 4 0 0 1-4 4m-5 3v5m-4 0h8',
    accent: 'M12 7.5v3m-1.5-1.5h3'
  },
  crest_laurel: {
    style: 'stroke',
    gradient: ['#34d399', '#059669', '#065f46'],
    glow: 'rgba(16, 185, 129, 0.52)',
    motion: 'aura',
    path: 'M12 19c-5.5 0-9-3.9-9-9.8m9 9.8c5.5 0 9-3.9 9-9.8M3 9.2l4 2-2 3m16-5-4 2 2 3M7 16l2-2m8 2-2-2',
    accent: 'm12 3 1.3 2.7 3 .5-2.1 2.1.5 3-2.7-1.4-2.7 1.4.5-3-2.1-2.1 3-.5z'
  },
  crest_crown: {
    style: 'stroke',
    gradient: ['#f59e0b', '#b45309', '#451a03'],
    glow: 'rgba(245, 158, 11, 0.58)',
    motion: 'gold',
    path: 'm3 7 5 4 4-7 4 7 5-4-2 11H5zM7 21h10',
    accent: 'm12 10.5 2 2.5-2 2.5-2-2.5z'
  },
  crest_prism: {
    style: 'stroke',
    gradient: ['#f472b6', '#8b5cf6', '#06b6d4'],
    glow: 'rgba(139, 92, 246, 0.55)',
    motion: 'prism',
    path: 'm12 3 7 7-7 7-7-7zM2.5 13l2.2 2.3m16.8-2.3-2.2 2.3M12 21l-3.3-3.3M12 21l3.3-3.3',
    accent: 'm12 6.7 1 2.3 2.3 1-2.3 1-1 2.3-1-2.3-2.3-1 2.3-1z'
  },
  eclipse_crown: {
    gradient: ['#fff2b2', '#f59e0b', '#b45309'],
    glow: 'rgba(245, 158, 11, 0.55)',
    motion: 'gold',
    path: 'M2.5 17.5h19l-1.5-9-3.9 3.4L12 4.5 7.9 11.9 4 8.5l-1.5 9Zm2 2.5h15a1 1 0 0 1 0 2h-15a1 1 0 0 1 0-2Z',
    accent: 'M12 1.8l.9 2 2 .9-2 .9-.9 2-.9-2-2-.9 2-.9.9-2Z'
  },
  immortal_halo: {
    gradient: ['#a7f3d0', '#14b8a6', '#0f766e'],
    glow: 'rgba(20, 184, 166, 0.52)',
    motion: 'aura',
    path: 'M12 2.4a9.6 9.6 0 1 0 9.6 9.6A9.6 9.6 0 0 0 12 2.4Zm0 3a6.6 6.6 0 1 1-6.6 6.6A6.6 6.6 0 0 1 12 5.4Zm0 2.6L13.7 11l3 1-3 1-1.7 3-1.7-3-3-1 3-1L12 8Z',
    accent: 'M12 1.2l1.2 1.8h-2.4L12 1.2Zm0 21.6l-1.2-1.8h2.4L12 22.8Z'
  },
  jade_totem: {
    gradient: ['#6ee7b7', '#10b981', '#065f46'],
    glow: 'rgba(16, 185, 129, 0.52)',
    motion: 'prism',
    path: 'M12 2 4.2 6.5v11L12 22l7.8-4.5v-11L12 2Zm0 3.2 4.9 2.8v8L12 18.8 7.1 16V8L12 5.2Zm0 2.5L9.4 12 12 16.3 14.6 12 12 7.7Z',
    accent: 'M12 10.4a1.6 1.6 0 1 0 1.6 1.6A1.6 1.6 0 0 0 12 10.4Z'
  },
  celestial_orb: {
    gradient: ['#e0e7ff', '#818cf8', '#4338ca'],
    glow: 'rgba(99, 102, 241, 0.54)',
    motion: 'aura',
    path: 'M12 5.2a6.8 6.8 0 1 0 6.8 6.8A6.8 6.8 0 0 0 12 5.2Zm0 2.6a4.2 4.2 0 0 1 4.2 4.2c0 1.3-.6 2.5-1.5 3.3a3.2 3.2 0 0 0-4.9-4.1A4.2 4.2 0 0 1 12 7.8Z',
    accent: 'M3.2 14.8c2.6 2.8 14.9-2.8 17.6-5.6.5-.5 1.3.1.8.8-2.8 3.6-15.6 9.2-19 5.5-.5-.6.1-1.2.6-.7Z'
  },
  crown: { gradient: ['#fde68a', '#f59e0b', '#b45309'], glow: 'rgba(217, 147, 22, 0.5)', motion: 'gold', path: 'M3 18h18l-1.6-9.8-4 3.6L12 5.2 8.6 11.8l-4-3.6L3 18Zm1.5 2.5h15a1 1 0 0 1 0 2h-15a1 1 0 0 1 0-2Z' },
  diamond: { gradient: ['#bae6fd', '#38bdf8', '#0369a1'], glow: 'rgba(14, 165, 233, 0.5)', motion: 'prism', path: 'M6.2 3h11.6l3.7 6-9.5 12L2.5 9 6.2 3Zm1.4 2L5.3 8.6h4.2L7.6 5Zm4.4 0-1.6 3.6h3.2L12 5Zm4.4 0-1.9 3.6h4.2L16.4 5ZM6 10.6l4.6 6.2-1.8-6.2H6Zm4.8 0 1.2 6.8 1.2-6.8h-2.4Zm4.4 0-1.8 6.2 4.6-6.2h-2.8Z' },
  shield: { gradient: ['#bfdbfe', '#3b82f6', '#1d4ed8'], glow: 'rgba(37, 99, 235, 0.48)', motion: 'gleam', path: 'M12 2.5 4.5 5.6v5.8c0 4.9 3.2 9.2 7.5 10.6 4.3-1.4 7.5-5.7 7.5-10.6V5.6L12 2.5Zm0 3.2 4.2 1.7v4c0 3.1-1.9 5.9-4.2 7.1V5.7Z' },
  sword: { gradient: ['#fecaca', '#ef4444', '#b91c1c'], glow: 'rgba(220, 38, 38, 0.48)', motion: 'gleam', path: 'M19.8 3.2c.6.6.6 1.5.2 2.1l-6.6 8.3 2.1 2.1-1.4 1.4-2.1-2.1-3.1 3.1 1 1-1.4 1.4-3.5-3.5 1.4-1.4 1 1 3.1-3.1-2.1-2.1 1.4-1.4 2.1 2.1 8.3-6.6c.6-.4 1.5-.4 2.1.2Z' },
  flame: { gradient: ['#fed7aa', '#fb923c', '#c2410c'], glow: 'rgba(234, 88, 12, 0.52)', motion: 'ember', path: 'M13.2 2.5c.4 3.4-1.7 5.2-2.9 6.8-.9 1.2-1.2 2.6-.7 3.9.6-1 1.8-1.5 2.7-2.2 1.2-.9 2-2.2 2.2-3.7 2.8 2 4.5 5 4.5 8.1 0 3.7-3.1 6.6-7 6.6s-7-2.9-7-6.6c0-4.6 3.5-8.9 8.2-12.9Z' },
  lightning: { gradient: ['#fef08a', '#facc15', '#ca8a04'], glow: 'rgba(234, 179, 8, 0.55)', motion: 'prism', path: 'M13.6 2 5 13.2h6l-1.4 8.8L19 10.6h-6L13.6 2Z' },
  star: { gradient: ['#fef3c7', '#fbbf24', '#d97706'], glow: 'rgba(245, 158, 11, 0.5)', motion: 'gold', path: 'M12 2.4 14.9 8.3l6.5.9-4.7 4.6 1.1 6.5L12 17.2l-5.8 3.1 1.1-6.5-4.7-4.6 6.5-.9L12 2.4Z' },
  wings: { gradient: ['#ddd6fe', '#a78bfa', '#6d28d9'], glow: 'rgba(124, 58, 237, 0.5)', motion: 'aura', path: 'M2.5 7.5c3.2.2 6.2 1.8 8.2 4.4l1.3 1.7 1.3-1.7c2-2.6 5-4.2 8.2-4.4-.7 3.4-2.6 6.4-5.5 8.2l1.8 1.5c-2.2.7-4.3.4-5.8-.7-1.5 1.1-3.6 1.4-5.8.7l1.8-1.5C5.1 13.9 3.2 10.9 2.5 7.5Z' },
  lotus: { gradient: ['#fbcfe8', '#f472b6', '#be185d'], glow: 'rgba(219, 39, 119, 0.48)', motion: 'aura', path: 'M12 3.5c2 2.5 3 5.2 3 7.8 0 2.1-.8 3.9-3 5.2-2.2-1.3-3-3.1-3-5.2 0-2.6 1-5.3 3-7.8Zm-6.6 4c2.3.9 3.9 2.6 4.4 5.1-1.9 1.6-4.2 2.2-6.5 1.8.4-2.6 1-4.8 2.1-6.9Zm13.2 0c1.1 2.1 1.7 4.3 2.1 6.9-2.3.4-4.6-.2-6.5-1.8.5-2.5 2.1-4.2 4.4-5.1ZM5 17.5c2.2 1.4 4.6 2 7 2s4.8-.6 7-2c-1.8 2.2-4.2 3.5-7 3.5s-5.2-1.3-7-3.5Z' },
  dragon: { gradient: ['#a7f3d0', '#10b981', '#047857'], glow: 'rgba(5, 150, 105, 0.5)', motion: 'ember', path: 'M16.8 3.2c1.8 1 3.2 2.9 3.2 5.3 0 2.6-1.6 4.6-4 5.4l2.2 3.6-2.8 1.3-2.5-3.9c-.8.1-1.6.1-2.4-.1l-2.7 4.2-2.6-1.5 2.5-3.9C5.5 12.5 4 10.4 4 7.9c0-2.2 1.3-4.1 3.2-4.9l1.2 2.3C7.2 5.9 6.5 7 6.5 8.2c0 2.1 1.9 3.8 5.5 3.8 3.2 0 5.3-1.4 5.3-3.5 0-1.3-.7-2.4-1.8-3.1l1.3-2.2Z' },
  phoenix: { gradient: ['#fda4af', '#f43f5e', '#be123c'], glow: 'rgba(244, 63, 94, 0.52)', motion: 'ember', path: 'M12 3c2.4 1.6 4 4.2 4 7 0 1.4-.4 2.8-1.1 4 2.4-.9 4.5-2.7 5.6-5.2.5 3.6-1.2 7.3-4.6 9.3-1.3.8-2.6 1.3-3.9 2.9-1.3-1.6-2.6-2.1-3.9-2.9-3.4-2-5.1-5.7-4.6-9.3 1.1 2.5 3.2 4.3 5.6 5.2-.7-1.2-1.1-2.6-1.1-4 0-2.8 1.6-5.4 4-7Z' },
  trident: { gradient: ['#a5f3fc', '#06b6d4', '#0e7490'], glow: 'rgba(8, 145, 178, 0.5)', motion: 'gleam', path: 'M12 2.5 14.5 6h-1.5v5.2l3.5-1.5V6.8L15.2 6l2.5-2.6L20.2 6l-1.3.8v4.3l-5.9 2.6V21h-2v-7.3L5.1 11.1V6.8L3.8 6l2.5-2.6L8.8 6l-1.3.8v2.9L11 11.2V6H9.5L12 2.5Z' },
  gem: { gradient: ['#f3e8ff', '#c084fc', '#7e22ce'], glow: 'rgba(147, 51, 234, 0.5)', motion: 'prism', path: 'M12 2 4.5 9.5 12 22l7.5-12.5L12 2Zm0 3.6 3.9 3.9L12 16.4 8.1 9.5 12 5.6Z' },
  medal: { gradient: ['#fde68a', '#d97706', '#92400e'], glow: 'rgba(180, 83, 9, 0.48)', motion: 'gold', path: 'M7 2.5h10l-2.2 5.6a6 6 0 1 1-5.6 0L7 2.5Zm5 8.5a3.5 3.5 0 1 0 0 7 3.5 3.5 0 0 0 0-7Z' },
  trophy: { gradient: ['#fef08a', '#eab308', '#a16207'], glow: 'rgba(202, 138, 4, 0.5)', motion: 'gold', path: 'M6 3h12v3h3v2.5c0 2.6-1.9 4.7-4.5 5a5.5 5.5 0 0 1-3.5 2.4V18h3v2.5H8V18h3v-2.1a5.5 5.5 0 0 1-3.5-2.4C4.9 13.2 3 11.1 3 8.5V6h3V3Zm-1 5v.5c0 1.4.9 2.6 2.2 2.9-.1-.7-.2-1.4-.2-2.2V8H5Zm14 0h-2v1.2c0 .8-.1 1.5-.2 2.2 1.3-.3 2.2-1.5 2.2-2.9V8Z' },
  spark: { gradient: ['#c7d2fe', '#6366f1', '#3730a3'], glow: 'rgba(79, 70, 229, 0.52)', motion: 'prism', path: 'M12 2 14.3 9.7 22 12l-7.7 2.3L12 22l-2.3-7.7L2 12l7.7-2.3L12 2Z' }
}

const gradId = 'h5-lvl-' + useId()
const key = computed(() => (props.preset ?? '').trim().toLowerCase())
const customSrc = computed(() => key.value === 'custom' ? normalizePlayerLevelIconUrl(props.url) : '')
const builtin = computed(() => Object.hasOwn(PRESETS, key.value) ? PRESETS[key.value] : null)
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
  <span
    v-else-if="builtin"
    class="player-level-icon-wrap"
    :class="'lvl-motion-' + builtin.motion"
    :style="{ width: size + 'px', height: size + 'px', '--lvl-glow': builtin.glow }"
    aria-hidden="true"
  >
    <svg viewBox="0 0 24 24" class="player-level-icon-svg">
      <defs>
        <linearGradient :id="gradId" x1="12%" y1="6%" x2="88%" y2="94%">
          <stop offset="0%" :stop-color="builtin.gradient[0]" />
          <stop offset="50%" :stop-color="builtin.gradient[1]" />
          <stop offset="100%" :stop-color="builtin.gradient[2]" />
        </linearGradient>
      </defs>
      <template v-if="builtin.style === 'stroke'">
        <path
          :d="builtin.path"
          fill="none"
          :stroke="`url(#${gradId})`"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
        <path
          v-if="builtin.accent"
          :d="builtin.accent"
          fill="none"
          :stroke="builtin.gradient[1]"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
          class="player-level-icon-accent"
        />
      </template>
      <template v-else>
        <path :d="builtin.path" :fill="`url(#${gradId})`" />
        <path v-if="builtin.accent" :d="builtin.accent" :fill="builtin.gradient[0]" class="player-level-icon-accent" />
      </template>
    </svg>
  </span>
</template>

<style scoped>
.player-level-icon-img,
.player-level-icon-wrap {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  vertical-align: middle;
  flex: none;
  background: transparent;
}
.player-level-icon-wrap { padding: 0; border: 0; border-radius: 0; background: transparent; box-sizing: content-box; }
.player-level-icon-img {
  object-fit: contain;
}
.player-level-icon-svg {
  width: 100%;
  height: 100%;
  overflow: visible;
}
.lvl-motion-gold {
  animation: h5-lvl-gold 3.2s ease-in-out infinite;
}
.lvl-motion-ember {
  animation: h5-lvl-ember 2.6s ease-in-out infinite;
}
.lvl-motion-aura {
  animation: h5-lvl-aura 3.4s ease-in-out infinite;
}
.lvl-motion-prism {
  animation: h5-lvl-prism 2.9s ease-in-out infinite;
}
.lvl-motion-gleam {
  animation: h5-lvl-gleam 3.1s ease-in-out infinite;
}
.player-level-icon-accent {
  transform-origin: center;
  animation: h5-lvl-sparkle 2.4s ease-in-out infinite;
}
@keyframes h5-lvl-gold {
  0%, 100% { transform: translateY(0) scale(1); filter: drop-shadow(0 0 2px var(--lvl-glow)) brightness(1); }
  50% { transform: translateY(-1px) scale(1.06); filter: drop-shadow(0 0 6px var(--lvl-glow)) brightness(1.18); }
}
@keyframes h5-lvl-ember {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 2px var(--lvl-glow)) saturate(1); }
  50% { transform: scale(1.08); filter: drop-shadow(0 0 7px var(--lvl-glow)) saturate(1.25) brightness(1.12); }
}
@keyframes h5-lvl-aura {
  0%, 100% { transform: translateY(0) rotate(0deg); filter: drop-shadow(0 0 2px var(--lvl-glow)); }
  50% { transform: translateY(-1.5px) rotate(3deg); filter: drop-shadow(0 0 7px var(--lvl-glow)) brightness(1.14); }
}
@keyframes h5-lvl-prism {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 2px var(--lvl-glow)) brightness(1); }
  35% { transform: scale(1.07); filter: drop-shadow(0 0 6px var(--lvl-glow)) brightness(1.24); }
  65% { transform: scale(0.99); filter: drop-shadow(0 0 3px var(--lvl-glow)) brightness(1.05); }
}
@keyframes h5-lvl-gleam {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 1.5px var(--lvl-glow)) contrast(1); }
  50% { transform: scale(1.05); filter: drop-shadow(0 0 5px var(--lvl-glow)) brightness(1.16) contrast(1.08); }
}
@keyframes h5-lvl-sparkle {
  0%, 100% { opacity: 0.72; transform: scale(0.92); }
  50% { opacity: 1; transform: scale(1.1); }
}
@media (prefers-reduced-motion: reduce) {
  .player-level-icon-wrap,
  .player-level-icon-accent {
    animation: none;
  }
}
</style>
