<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import {
  PLANE_EASE_FLIGHT,
  PLANE_FLIGHT_MS,
  PLANE_TRAIL_DOTS,
  planeFlightKeyframes,
} from '../../../contracts/paper-plane-flight'
import UiIcon from './UiIcon.vue'

const props = withDefaults(defineProps<{
  disabled?: boolean
  busy?: boolean
  ready?: boolean
  label?: string
}>(), { disabled: false, busy: false, ready: false, label: '发送' })

const emit = defineEmits<{ (e: 'click', event: MouseEvent): void }>()

const btnEl = ref<HTMLElement>()
const flyerEl = ref<HTMLElement>()
const dotEls = ref<(HTMLElement | null)[]>([])
const flying = ref(false)
const delivered = ref(false)
const trailDots = PLANE_TRAIL_DOTS.filter((_, i) => i % 3 === 0)
const running = new Set<Animation>()
let sentTimer: number | undefined
let pendingSend = false

const reduced = () => typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

function track(anim: Animation | undefined) {
  if (!anim) return
  running.add(anim)
  anim.onfinish = anim.oncancel = () => running.delete(anim)
}

function launchFlight() {
  if (reduced() || typeof Element.prototype.animate !== 'function') return
  for (const a of running) a.cancel()
  running.clear()
  flying.value = true
  delivered.value = false
  if (btnEl.value) {
    track(btnEl.value.animate([
      { transform: 'scale(1)' },
      { transform: 'scale(0.92)', offset: 0.24 },
      { transform: 'scale(1.04)', offset: 0.58 },
      { transform: 'scale(1)' },
    ], { duration: 420, easing: 'cubic-bezier(0.22, 0.61, 0.36, 1)' }))
  }
  queueMicrotask(() => {
    if (flyerEl.value) {
      const a = flyerEl.value.animate(planeFlightKeyframes(30), { duration: PLANE_FLIGHT_MS, easing: PLANE_EASE_FLIGHT, fill: 'both' })
      track(a)
      a.onfinish = () => { flying.value = false }
    }
    for (let i = 0; i < trailDots.length; i++) {
      const el = dotEls.value[i]
      const dot = trailDots[i]
      if (!el || !dot) continue
      const appearAt = Math.round(dot.f * PLANE_FLIGHT_MS * 0.72)
      track(el.animate([
        { opacity: 0, transform: `translate3d(${dot.x.toFixed(1)}px,${dot.y.toFixed(1)}px,0) scale(0.4)` },
        { opacity: 0.85, offset: 0.35, transform: `translate3d(${dot.x.toFixed(1)}px,${dot.y.toFixed(1)}px,0) scale(1)` },
        { opacity: 0, transform: `translate3d(${dot.x.toFixed(1)}px,${dot.y.toFixed(1)}px,0) scale(0.5)` },
      ], { duration: 420, delay: appearAt, easing: 'ease-out', fill: 'both' }))
    }
  })
}

watch(() => props.busy, (nowBusy, wasBusy) => {
  if (!wasBusy && nowBusy) pendingSend = true
  if (wasBusy && !nowBusy && pendingSend) {
    pendingSend = false
    if (!reduced()) {
      delivered.value = true
      window.clearTimeout(sentTimer)
      sentTimer = window.setTimeout(() => { delivered.value = false }, 950)
    }
  }
})

function onClick(event: MouseEvent) {
  if (!props.disabled) launchFlight()
  emit('click', event)
}

onBeforeUnmount(() => {
  window.clearTimeout(sentTimer)
  for (const a of running) a.cancel()
  running.clear()
})
</script>

<template>
  <button
    ref="btnEl"
    class="button primary send-btn plane-send-btn"
    :class="{ armed: ready, flying, delivered }"
    :disabled="disabled"
    @click="onClick"
  >
    <span class="plane-stage" aria-hidden="true">
      <UiIcon class="resting-plane" name="ui-send" :size="17" />
      <span v-if="flying" ref="flyerEl" class="flying-plane"><UiIcon name="ui-send" :size="17" /></span>
      <span v-if="flying" class="trail-layer">
        <span
          v-for="(_, i) in trailDots"
          :key="i"
          :ref="el => { dotEls[i] = el as HTMLElement | null }"
          class="trail-dot"
        />
      </span>
      <svg v-if="delivered" class="check-badge" viewBox="0 0 16 16"><path d="M3.2 8.6 L6.6 12 L12.9 4.3" /></svg>
    </span>
    <span>{{ label }}</span>
  </button>
</template>

<style scoped>
.plane-send-btn { position: relative; overflow: visible; gap: 6px; }
.plane-stage { position: relative; display: inline-grid; place-items: center; width: 18px; height: 18px; overflow: visible; }
.plane-send-btn.flying .resting-plane,
.plane-send-btn.delivered .resting-plane { opacity: 0; transform: scale(0.5); transition: opacity 140ms ease, transform 180ms ease; }
.flying-plane {
  position: absolute; inset: 0; display: grid; place-items: center; pointer-events: none; z-index: 25;
  filter: drop-shadow(0 0 8px color-mix(in srgb, var(--accent) 65%, transparent));
}
.trail-layer { position: absolute; left: 50%; top: 50%; width: 0; height: 0; pointer-events: none; z-index: 24; }
.trail-dot {
  position: absolute; left: -1.5px; top: -1.5px; width: 3px; height: 3px; border-radius: 999px;
  background: currentColor; opacity: 0;
}
.check-badge {
  position: absolute; inset: 1px; width: 16px; height: 16px; fill: none;
  stroke: currentColor; stroke-width: 2.3; stroke-linecap: round; stroke-linejoin: round;
}
</style>
