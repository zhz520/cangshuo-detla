<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  DRIP_REST_OFFSET,
  DRIP_REST_RADIUS,
  DRIP_RETRACT_DUR_SEC,
  DRIP_RISE_DUR_SEC,
  dripCancelRetract,
  dripContentSettle,
  dripDropY,
  dripNeckPath,
  dripPillJelly,
} from '../../../contracts/island-drip-refresh'
import { currentPullRefresh } from './usePullRefresh'

const THRESHOLD_PULL = 0.68
const PILL_CX = 80
const PILL_CY = 18
const PILL_BOT = 32
const REST_Y = PILL_BOT + DRIP_REST_OFFSET * 0.75

type Mode = 'idle' | 'drag' | 'retract' | 'released' | 'merging'
const mode = ref<Mode>('idle')
const pull = ref(0)
const dropYPos = ref(PILL_CY)
const dropRadius = ref(8)
const pillScaleX = ref(1)
const pillScaleY = ref(1)
const contentShift = ref(0)
const statusLabel = ref('')

let startY = 0
let startX = 0
let tracking = false
let startPull = 0
let hangY = PILL_CY
let modeTs = 0
let retractFrom = 0
let raf = 0

const reduced = () => typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

function canPull(target: EventTarget | null): boolean {
  if (!currentPullRefresh()) return false
  if (window.scrollY > 1 || document.documentElement.scrollTop > 1) return false
  if (document.querySelector('dialog[open]')) return false
  if (target instanceof Element && target.closest('.banner-strip, .living-posters, .neon-carousel, input, textarea, select')) return false
  return true
}

function animateLoop() {
  const now = performance.now() / 1000
  const s = Math.max(0, now - modeTs)
  if (mode.value === 'retract') {
    const p = dripCancelRetract(retractFrom, s)
    pull.value = p
    dropYPos.value = PILL_CY + 24 * Math.pow(p, 1.2)
    dropRadius.value = 6 + 3 * p
    if (s >= DRIP_RETRACT_DUR_SEC || p <= 0.002) {
      mode.value = 'idle'; pull.value = 0; contentShift.value = 0; statusLabel.value = ''
      return
    }
  } else if (mode.value === 'released' || mode.value === 'merging') {
    const isMerge = mode.value === 'merging'
    dropYPos.value = dripDropY(s, hangY, REST_Y, PILL_CY, isMerge, s)
    dropRadius.value = isMerge ? 9 : Math.min(DRIP_REST_RADIUS * 0.72, 9 + 4 * Math.min(1, s / 0.22))
    const jelly = dripPillJelly(startPull, s, isMerge ? s : -1)
    pillScaleX.value = jelly.sx
    pillScaleY.value = jelly.sy
    contentShift.value = dripContentSettle(startPull, s, isMerge, s) * 0.45
    if (isMerge && s >= DRIP_RISE_DUR_SEC) {
      mode.value = 'idle'; pull.value = 0; pillScaleX.value = 1; pillScaleY.value = 1; contentShift.value = 0; statusLabel.value = ''
      return
    }
  }
  if (mode.value !== 'idle' && mode.value !== 'drag') {
    raf = requestAnimationFrame(animateLoop)
  }
}

async function triggerRefresh() {
  const fn = currentPullRefresh()
  mode.value = 'released'
  modeTs = performance.now() / 1000
  startPull = pull.value
  hangY = dropYPos.value
  statusLabel.value = '正在刷新…'
  if (!reduced()) {
    cancelAnimationFrame(raf)
    raf = requestAnimationFrame(animateLoop)
  }
  try {
    await fn?.()
    statusLabel.value = '已更新'
  } catch {
    statusLabel.value = ''
  } finally {
    if (reduced()) {
      mode.value = 'idle'; pull.value = 0; statusLabel.value = ''
    } else {
      mode.value = 'merging'
      modeTs = performance.now() / 1000
      cancelAnimationFrame(raf)
      raf = requestAnimationFrame(animateLoop)
    }
  }
}

function cancelDrag() {
  if (!tracking) return
  tracking = false
  mode.value = 'idle'; pull.value = 0; statusLabel.value = ''
  pillScaleX.value = 1; pillScaleY.value = 1
}
function onTouchStart(e: TouchEvent) {
  if (e.touches.length !== 1) { cancelDrag(); return }
  if (mode.value !== 'idle') return
  if (!canPull(e.target)) return
  tracking = true
  startY = e.touches[0].clientY
  startX = e.touches[0].clientX
}
function onTouchMove(e: TouchEvent) {
  if (!tracking) return
  if (e.touches.length !== 1) { cancelDrag(); return }
  const dy = e.touches[0].clientY - startY
  const dx = e.touches[0].clientX - startX
  if (Math.abs(dx) > Math.max(6, Math.abs(dy) * 1.15) || dy < 0) { cancelDrag(); return }
  if (dy <= 6) { pull.value = 0; return }
  if (window.scrollY > 1) { cancelDrag(); return }
  if (e.cancelable) e.preventDefault()
  mode.value = 'drag'
  const p = Math.min(1.2, Math.pow(dy / 140, 0.86))
  pull.value = p
  dropYPos.value = PILL_CY + 28 * Math.pow(p, 1.2)
  dropRadius.value = 7 + 3.2 * p
  pillScaleX.value = 1 - 0.035 * p
  pillScaleY.value = 1 + 0.03 * p
  contentShift.value = 34 * p
  statusLabel.value = p >= THRESHOLD_PULL ? '松开刷新' : '下拉刷新'
}
function onTouchEnd() {
  if (!tracking) return
  tracking = false
  if (mode.value !== 'drag') return
  if (pull.value >= THRESHOLD_PULL) {
    void triggerRefresh()
  } else {
    retractFrom = pull.value
    mode.value = 'retract'
    modeTs = performance.now() / 1000
    statusLabel.value = ''
    if (reduced()) {
      mode.value = 'idle'; pull.value = 0; contentShift.value = 0
    } else {
      cancelAnimationFrame(raf)
      raf = requestAnimationFrame(animateLoop)
    }
  }
}

onMounted(() => {
  window.addEventListener('touchstart', onTouchStart, { passive: true })
  window.addEventListener('touchmove', onTouchMove, { passive: false })
  window.addEventListener('touchend', onTouchEnd, { passive: true })
  window.addEventListener('touchcancel', cancelDrag, { passive: true })
})
onBeforeUnmount(() => {
  cancelAnimationFrame(raf)
  window.removeEventListener('touchstart', onTouchStart)
  window.removeEventListener('touchmove', onTouchMove)
  window.removeEventListener('touchend', onTouchEnd)
  window.removeEventListener('touchcancel', cancelDrag)
})

const neckD = computed(() => mode.value === 'drag' || mode.value === 'retract'
  ? dripNeckPath(PILL_CX, PILL_BOT, dropYPos.value, dropRadius.value, pull.value) : '')
const active = computed(() => mode.value !== 'idle')
</script>

<template>
  <div v-if="active" class="island-drip-host" aria-live="polite">
    <svg class="island-drip-svg" width="160" height="110" viewBox="0 0 160 110" aria-hidden="true">
      <defs>
        <filter id="delta-island-goo" color-interpolation-filters="sRGB">
          <feGaussianBlur in="SourceGraphic" stdDeviation="4" result="blur" />
          <feColorMatrix in="blur" mode="matrix" values="1 0 0 0 0  0 1 0 0 0  0 0 1 0 0  0 0 0 28 -11" result="goo" />
          <feComposite in="SourceGraphic" in2="goo" operator="atop" />
        </filter>
      </defs>
      <g filter="url(#delta-island-goo)">
        <rect
          :x="PILL_CX - 34 * pillScaleX"
          :y="6"
          :width="68 * pillScaleX"
          :height="24 * pillScaleY"
          rx="12"
          class="drip-ink"
        />
        <path v-if="neckD" :d="neckD" class="drip-ink" />
        <circle :cx="PILL_CX" :cy="dropYPos" :r="dropRadius" class="drip-ink" />
      </g>
    </svg>
    <span v-if="statusLabel" class="drip-caption">{{ statusLabel }}</span>
  </div>
</template>

<style scoped>
.island-drip-host {
  position: fixed; top: max(4px, env(safe-area-inset-top)); left: 50%; transform: translateX(-50%);
  z-index: 60; pointer-events: none; display: grid; justify-items: center;
}
.island-drip-svg { display: block; overflow: visible; }
.drip-ink { fill: var(--accent); }
.drip-caption {
  margin-top: -12px; padding: 2px 10px; border-radius: 999px; font-size: .75rem; font-weight: 600;
  color: var(--on-accent); background: var(--accent); box-shadow: 0 4px 12px color-mix(in srgb, var(--accent) 30%, transparent);
}
@media (prefers-reduced-motion: reduce) {
  .island-drip-svg { visibility: hidden; }
}
</style>
