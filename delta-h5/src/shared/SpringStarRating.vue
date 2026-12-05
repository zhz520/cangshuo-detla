<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import {
  buildStarMotes,
  roundedStarPath,
  STAR_FILL_IN_MS,
  STAR_FILL_OUT_MS,
  starPopFrames,
  starRippleFrames,
} from '../../../contracts/star-rating-pop'

const props = withDefaults(defineProps<{
  modelValue: number
  label: string
  disabled?: boolean
}>(), { disabled: false })

const emit = defineEmits<{ (e: 'update:modelValue', value: number): void }>()

const STAR_PATH = roundedStarPath(47)
const RATINGS = [1, 2, 3, 4, 5] as const
const LABELS = ['', '一般', '还行', '不错', '很好', '超赞'] as const
const MOTES = buildStarMotes()

const starEls = ref<(HTMLElement | null)[]>([])
const moteEls = ref<(HTMLElement | null)[]>([])
const running = new Set<Animation>()
const burstVisible = ref(false)
let burstTimer: number | undefined

const reduced = () => typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

function track(anim: Animation | undefined) {
  if (!anim) return
  running.add(anim)
  anim.onfinish = anim.oncancel = () => running.delete(anim)
}

function playSelection(next: number, prev: number) {
  if (reduced() || typeof Element.prototype.animate !== 'function') return
  const count = next > prev ? next : 1
  for (let i = 0; i < 5; i++) {
    const el = starEls.value[i]
    if (!el) continue
    const lit = i < next
    const wasLit = i < prev
    if (lit && !wasLit) {
      const delay = next > prev + 1 ? i * 55 : 0
      const { duration, keyframes } = starPopFrames(i)
      track(el.animate(keyframes, { duration, delay, fill: 'backwards', easing: 'linear' }))
    } else if (i === next - 1) {
      const { duration, keyframes } = starPopFrames(i)
      track(el.animate(keyframes, { duration, easing: 'linear' }))
    }
    if (next === 5 && i < 4 && count >= 1) {
      const { duration, keyframes } = starRippleFrames()
      track(el.animate(keyframes, { duration, delay: 90 + i * 38, easing: 'linear' }))
    }
  }
  if (next === 5) {
    burstVisible.value = true
    window.clearTimeout(burstTimer)
    burstTimer = window.setTimeout(() => { burstVisible.value = false }, 1250)
    queueMicrotask(() => {
      for (let i = 0; i < MOTES.length; i++) {
        const node = moteEls.value[i]
        const mote = MOTES[i]
        if (!node || !mote) continue
        const dx = Math.cos(mote.angle) * mote.distance
        const dy = Math.sin(mote.angle) * mote.distance + mote.dy
        track(node.animate([
          { opacity: 0, transform: 'translate3d(0,0,0) scale(0.3) rotate(0deg)' },
          { opacity: 1, offset: 0.18, transform: `translate3d(${(dx * 0.35).toFixed(1)}px,${(dy * 0.35).toFixed(1)}px,0) scale(1.1) rotate(${(mote.spin * 25).toFixed(1)}deg)` },
          { opacity: 0, transform: `translate3d(${dx.toFixed(1)}px,${dy.toFixed(1)}px,0) scale(0.2) rotate(${(mote.spin * 60).toFixed(1)}deg)` },
        ], { duration: Math.round(mote.life * 1000), delay: Math.round(mote.delay * 1000), easing: 'cubic-bezier(0.22, 0.61, 0.36, 1)', fill: 'both' }))
      }
    })
  }
}

watch(() => props.modelValue, (next, prev) => {
  if (next === prev) return
  playSelection(Number(next) || 0, Number(prev) || 0)
})

function pick(n: number) {
  if (props.disabled) return
  emit('update:modelValue', n)
  if (n === props.modelValue) playSelection(n, n - 1)
}

function onSelectChange(event: Event) {
  const val = Number((event.target as HTMLSelectElement).value)
  if (Number.isInteger(val) && val >= 1 && val <= 5) emit('update:modelValue', val)
}

const currentLabel = computed(() => LABELS[props.modelValue] ?? '')
const fillDuration = computed(() => (props.modelValue ? STAR_FILL_IN_MS : STAR_FILL_OUT_MS) + 'ms')

onBeforeUnmount(() => {
  window.clearTimeout(burstTimer)
  for (const a of running) a.cancel()
  running.clear()
})
</script>

<template>
  <div class="spring-stars" :data-disabled="disabled || undefined">
    <select
      class="visually-hidden"
      :aria-label="label"
      :value="modelValue"
      :disabled="disabled"
      @change="onSelectChange"
    >
      <option v-for="n in RATINGS" :key="n" :value="n">{{ n }} 分</option>
    </select>
    <div class="star-row" role="radiogroup" aria-label="星级选择器">
      <button
        v-for="(n, idx) in RATINGS"
        :key="n"
        type="button"
        role="radio"
        class="star-btn"
        :class="{ lit: n <= modelValue }"
        :aria-checked="modelValue === n"
        :aria-label="n + ' 分'"
        :disabled="disabled"
        @click="pick(n)"
      >
        <span :ref="el => { starEls[idx] = el as HTMLElement | null }" class="star-glyph">
          <svg viewBox="0 0 47 47" aria-hidden="true">
            <path class="star-socket" :d="STAR_PATH" />
            <path class="star-fill" :d="STAR_PATH" />
          </svg>
        </span>
      </button>
      <div v-if="burstVisible" class="motes" aria-hidden="true">
        <span
          v-for="(m, i) in MOTES"
          :key="i"
          :ref="el => { moteEls[i] = el as HTMLElement | null }"
          class="mote"
          :class="{ sparkle: m.sparkle }"
          :style="{
            left: `calc(${((m.slot + 0.5) / 5) * 100}% )`,
            width: `${m.size * 2}px`,
            height: `${m.size * 2}px`,
          }"
        />
      </div>
    </div>
    <span class="rating-tag" aria-live="polite">{{ modelValue }} 分<template v-if="currentLabel"> · {{ currentLabel }}</template></span>
  </div>
</template>

<style scoped>
.spring-stars { display: flex; flex-wrap: wrap; align-items: center; gap: var(--ui-space-2); min-inline-size: 0; }
.star-row { position: relative; display: inline-grid; grid-template-columns: repeat(5, 1fr); gap: 4px; align-items: center; }
.star-btn {
  display: grid; place-items: center; min-width: 44px; min-height: 44px; padding: 0; border: 0;
  background: transparent; cursor: pointer; -webkit-tap-highlight-color: transparent;
  transition: transform 140ms cubic-bezier(0.22, 0.61, 0.36, 1);
}
.star-btn:active:not(:disabled) { transform: scale(0.9); }
.star-btn:disabled { cursor: not-allowed; opacity: .65; }
.star-btn:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; border-radius: 12px; }
.star-glyph { position: relative; display: grid; place-items: center; width: 32px; height: 32px; transform-origin: center; }
.star-glyph svg { width: 100%; height: 100%; overflow: visible; }
.star-socket {
  fill: color-mix(in srgb, var(--line) 85%, transparent);
  stroke: color-mix(in srgb, var(--muted) 35%, transparent);
  stroke-width: 1.2;
}
.star-fill {
  fill: var(--star-fill, #f5b546);
  opacity: 0; transform: scale(0.86); transform-origin: 50% 52%;
  transition: opacity v-bind(fillDuration) cubic-bezier(0.22, 0.61, 0.36, 1),
    transform v-bind(fillDuration) cubic-bezier(0.22, 0.61, 0.36, 1);
}
.star-btn.lit .star-fill {
  opacity: 1; transform: scale(1);
  filter: drop-shadow(0 2px 6px color-mix(in srgb, #f5b546 48%, transparent));
}
.motes { position: absolute; inset: 0; pointer-events: none; overflow: visible; }
.mote {
  position: absolute; top: 50%; margin-left: -4px; margin-top: -4px; border-radius: 999px;
  background: #ffd77a; box-shadow: 0 0 6px color-mix(in srgb, #f5b546 70%, transparent);
}
.mote.sparkle { border-radius: 2px; background: #fff3cf; }
.rating-tag { font-size: var(--ui-font-caption); font-weight: 600; color: var(--muted); font-variant-numeric: tabular-nums; }
@media (prefers-reduced-motion: reduce) {
  .star-btn, .star-fill { transition: none; }
}
</style>
