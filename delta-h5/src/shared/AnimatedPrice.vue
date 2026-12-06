<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { quantityMotion, response } from '../../../contracts/elastic-quantity'

/**
 * Spring-driven rolling price readout modeled on Stringer's elastic-quantity-stepper.
 * Digits are keyed from the right with a 35ms right-to-left stagger and 17px vertical travel,
 * so changing quantity or add-ons smoothly rolls only the affected digits without remounting.
 */
const props = withDefaults(defineProps<{
  value: string | number
  prefix?: string
}>(), {
  prefix: '¥',
})

interface SlotState {
  key: number
  current: string
  previous: string
  progress: number
  animating: boolean
  direction: 1 | -1
}

const STAGGER_MS = 35
const TRAVEL_PX = 17
const SETTLE_SEC = 0.56

function format(v: string | number): string {
  const s = String(v ?? '').trim()
  if (!s) return ''
  const n = Number(s)
  if (Number.isFinite(n)) return n.toFixed(2)
  return s
}

function numeric(s: string): number {
  const n = Number(s)
  return Number.isFinite(n) ? n : 0
}

function reduced(): boolean {
  return typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

const currentText = ref(format(props.value))
const slots = ref<SlotState[]>(buildStatic(currentText.value))

let raf = 0
let startTs = 0
let activeSlots: Array<{ pos: number; delayMs: number }> = []

function buildStatic(text: string): SlotState[] {
  const len = text.length
  return [...text].map((ch, idx) => ({
    key: len - 1 - idx,
    current: ch,
    previous: ch,
    progress: 1,
    animating: false,
    direction: 1,
  }))
}

function tick(now: number) {
  let running = false
  const nextSlots = slots.value.map(slot => {
    if (!slot.animating) return slot
    const meta = activeSlots.find(item => item.pos === slot.key)
    if (!meta) return { ...slot, progress: 1, animating: false }
    const elapsedMs = now - startTs - meta.delayMs
    if (elapsedMs <= 0) {
      running = true
      return { ...slot, progress: 0 }
    }
    const tSec = elapsedMs / 1000
    if (tSec >= SETTLE_SEC) {
      return { ...slot, previous: slot.current, progress: 1, animating: false }
    }
    running = true
    const p = response(quantityMotion.roll, tSec)
    return { ...slot, progress: p }
  })
  slots.value = nextSlots
  if (running) {
    raf = requestAnimationFrame(tick)
  } else {
    raf = 0
  }
}

watch(() => props.value, raw => {
  const next = format(raw)
  const prev = currentText.value
  if (next === prev) return
  const dir: 1 | -1 = numeric(next) >= numeric(prev) ? 1 : -1
  currentText.value = next
  cancelAnimationFrame(raf)
  raf = 0

  if (reduced() || !prev || !next) {
    slots.value = buildStatic(next)
    return
  }

  const prevChars = [...prev]
  const nextChars = [...next]
  const nextLen = nextChars.length
  const prevLen = prevChars.length
  const animated: Array<{ pos: number; delayMs: number }> = []
  let staggerIndex = 0

  // Map from right to left so ones/cents align naturally across digit count changes.
  const built: SlotState[] = nextChars.map((ch, idx) => {
    const posFromRight = nextLen - 1 - idx
    const prevIdx = prevLen - 1 - posFromRight
    const oldCh = prevIdx >= 0 ? prevChars[prevIdx] : ''
    const changed = oldCh !== ch
    return {
      key: posFromRight,
      current: ch,
      previous: oldCh,
      progress: changed ? 0 : 1,
      animating: changed,
      direction: dir,
    }
  })

  for (let i = built.length - 1; i >= 0; i--) {
    if (built[i].animating) {
      animated.push({ pos: built[i].key, delayMs: staggerIndex * STAGGER_MS })
      staggerIndex++
    }
  }

  slots.value = built
  activeSlots = animated
  if (animated.length) {
    startTs = performance.now()
    raf = requestAnimationFrame(tick)
  }
})

onBeforeUnmount(() => cancelAnimationFrame(raf))

function enterStyle(slot: SlotState) {
  if (!slot.animating) return undefined
  const p = slot.progress
  const c = Math.max(0, Math.min(1, p))
  const y = slot.direction * TRAVEL_PX * (1 - p)
  const scale = 0.74 + 0.26 * c
  const opacity = Math.min(1, c * 1.7)
  return {
    transform: `translate3d(0, ${y.toFixed(2)}px, 0) scale(${scale.toFixed(3)})`,
    opacity: opacity.toFixed(3),
  }
}

function exitStyle(slot: SlotState) {
  const p = slot.progress
  const c = Math.max(0, Math.min(1, p))
  const y = -slot.direction * TRAVEL_PX * p
  const scale = 1 - 0.26 * c
  const opacity = Math.max(0, 1 - c * 1.9)
  return {
    transform: `translate3d(0, ${y.toFixed(2)}px, 0) scale(${scale.toFixed(3)})`,
    opacity: opacity.toFixed(3),
  }
}

const ariaLabel = computed(() => `${props.prefix}${currentText.value}`)
</script>

<template>
  <span class="animated-price" :aria-label="ariaLabel">
    <span v-if="prefix" class="ap-prefix">{{ prefix }}</span><span
      v-for="slot in slots"
      :key="slot.key"
      class="ap-slot"
      :class="{ 'is-dot': slot.current === '.' }"
    ><span v-if="slot.animating && slot.previous" class="ap-exit" aria-hidden="true" :style="exitStyle(slot)">{{ slot.previous }}</span><span class="ap-cur" :style="enterStyle(slot)">{{ slot.current }}</span></span>
  </span>
</template>

<style scoped>
.animated-price {
  display: inline-flex;
  align-items: baseline;
  font-variant-numeric: tabular-nums;
  font-feature-settings: 'tnum';
  line-height: 1.12;
  white-space: nowrap;
}
.ap-prefix {
  font-size: .72em;
  font-weight: 750;
  color: var(--accent);
  margin-inline-end: 1px;
}
.ap-slot {
  position: relative;
  display: inline-flex;
  justify-content: center;
  min-width: .62em;
  overflow: hidden;
  padding-block: 1px;
  vertical-align: bottom;
  font-feature-settings: 'tnum';
}
.ap-slot.is-dot {
  min-width: .3em;
}
.ap-cur {
  display: inline-block;
  will-change: transform, opacity;
}
.ap-exit {
  position: absolute;
  inset: 1px 0 auto;
  text-align: center;
  pointer-events: none;
  will-change: transform, opacity;
}
</style>
