<script setup>
import { computed } from 'vue'
import sprite from '../../assets/h5-v4/icons.svg?no-inline'

const props = defineProps({
  name: { type: String, required: true },
  active: Boolean,
  animated: Boolean,
  size: { type: [Number, String], default: 24 }
})
const tabGlyph = computed(() => ['home', 'orders', 'tasks', 'messages', 'user'].includes(props.name))
const partCounts = new Map([['grid', 4], ['messages', 4], ['orders', 2], ['tasks', 3]])
const parts = computed(() => props.animated ? partCounts.get(props.name) || 0 : 0)
const href = id => sprite + '#' + id
</script>

<template>
  <svg class="h5-icon" :class="{ 'is-animated': animated, 'is-solid': active && tabGlyph }" :data-icon="name"
    aria-hidden="true" focusable="false" :width="size" :height="size" viewBox="0 0 24 24" fill="none"
    stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round">
    <g :key="name" class="h5-icon-outline">
      <g v-if="animated && name === 'box'">
        <path d="M3 7v10l9 4 9-4V7M12 11v10" />
        <path class="box-lid" d="m3 7 9-4 9 4-9 4-9-4Z M7.5 5.2l9 4" />
      </g>
      <g v-else-if="animated && name === 'wallet'">
        <rect x="3" y="5" width="18" height="15" rx="2" />
        <path class="wallet-card" d="M3 8 16 3" />
        <path class="wallet-clasp" d="M21 12h-5a2 2 0 0 0 0 4h5M17 14h.1" />
      </g>
      <g v-else-if="animated && name === 'analytics'">
        <path d="M3 21h18" />
        <path v-for="(bar, i) in ['M6 17v-6', 'M12 17V4', 'M18 17v-9']" :key="bar"
          class="chart-bar" :style="{ '--step': i }" :d="bar" />
      </g>
      <template v-else-if="parts">
        <use v-for="i in parts" :key="i" class="h5-icon-part" :style="{ '--step': i - 1 }" :href="href(name + '-' + (i - 1))" />
      </template>
      <use v-else class="h5-icon-line" :href="href(name)" />
    </g>
    <!-- Keep both layers mounted: selection changes can reverse mid-transition. -->
    <use v-if="tabGlyph" class="h5-icon-solid" :href="href(name + '-active')" />
  </svg>
</template>

<style scoped>
.h5-icon { display: inline-block; flex: none; vertical-align: middle; overflow: visible; pointer-events: none; }
.h5-icon-solid { opacity: 0; transform: scale(.9); transform-origin: 12px 12px; }
.is-solid .h5-icon-outline { opacity: 0; }
.is-solid .h5-icon-solid { opacity: 1; transform: none; }
@media (prefers-reduced-motion: no-preference) {
  .is-animated .h5-icon-outline { transition: opacity 150ms ease-out; }
  .is-animated .h5-icon-solid { transition: opacity 180ms ease-out, transform 320ms cubic-bezier(.2,1.55,.4,1); }
  @starting-style { .is-animated.is-solid .h5-icon-solid { opacity: 0; transform: scale(.9); } }
  .h5-icon-part { transform-box: fill-box; transform-origin: center; }
  [data-icon="grid"] .h5-icon-part { animation: h5-grid-in 300ms ease-out both; animation-delay: calc(var(--step) * 52ms); }
  [data-icon="messages"] .h5-icon-part:not(:first-child) { animation: h5-dot 360ms ease-in-out; animation-delay: calc(var(--step) * 50ms); }
  [data-icon="orders"] .h5-icon-part:last-child, [data-icon="tasks"] .h5-icon-part:last-child { stroke-dasharray: 32; animation: h5-draw 420ms ease-out; }
  [data-icon="settings"].is-animated .h5-icon-line, [data-icon="bell"].is-animated .h5-icon-line {
    transform-origin: 12px 10px; animation: h5-tilt 460ms ease-out;
  }
  .box-lid, .wallet-card { animation: h5-lift 460ms ease-out; }
  .wallet-clasp { animation: h5-slide 480ms ease-out; }
  .chart-bar { transform-origin: 12px 17px; animation: h5-grow 500ms ease-in-out; animation-delay: calc(var(--step) * 75ms); }
}
@keyframes h5-grid-in { from { opacity: .25; transform: scale(.82); } 65% { transform: scale(1.05); } }
@keyframes h5-dot { 45% { transform: translateY(-2px); } }
@keyframes h5-draw { from { stroke-dashoffset: 32; } to { stroke-dashoffset: 0; } }
@keyframes h5-tilt { 30% { transform: rotate(-14deg); } 65% { transform: rotate(6deg); } }
@keyframes h5-lift { 32% { transform: translateY(-1.3px); } 65% { transform: translateY(.5px); } }
@keyframes h5-slide { 14% { transform: none; } 52% { transform: translateX(-1.5px); } }
@keyframes h5-grow { 22% { transform: scaleY(.22); } 64% { transform: scaleY(1.08); } }
</style>
