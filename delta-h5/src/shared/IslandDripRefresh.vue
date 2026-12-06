<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  DRIP_REST_OFFSET,
  DRIP_RETRACT_DUR_SEC,
  DRIP_RISE_DUR_SEC,
  dripCancelRetract,
  dripContentSettle,
  dripDropY,
  dripPillJelly,
} from '../../../contracts/island-drip-refresh'
import { currentPullRefresh } from './usePullRefresh'

const THRESHOLD_PULL = 0.68
const PILL_CY = 0
const REST_Y = Math.min(28, DRIP_REST_OFFSET * 0.48)

type Mode = 'idle' | 'drag' | 'retract' | 'released' | 'merging'
const mode = ref<Mode>('idle')
const pull = ref(0)
const offsetY = ref(0)
const pillScaleX = ref(1)
const pillScaleY = ref(1)
const contentShift = ref(0)
const statusLabel = ref('')

let startY = 0
let startX = 0
let tracking = false
let startPull = 0
let hangY = 0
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
    offsetY.value = 34 * p
    pillScaleX.value = 1
    pillScaleY.value = 1
    if (s >= DRIP_RETRACT_DUR_SEC || p <= 0.002) {
      mode.value = 'idle'; pull.value = 0; offsetY.value = 0; contentShift.value = 0; statusLabel.value = ''
      return
    }
  } else if (mode.value === 'released' || mode.value === 'merging') {
    const isMerge = mode.value === 'merging'
    offsetY.value = Math.max(0, dripDropY(s, hangY, REST_Y, PILL_CY, isMerge, s))
    const jelly = dripPillJelly(startPull, s, isMerge ? s : -1)
    pillScaleX.value = jelly.sx
    pillScaleY.value = jelly.sy
    contentShift.value = dripContentSettle(startPull, s, isMerge, s) * 0.45
    if (isMerge && s >= DRIP_RISE_DUR_SEC) {
      mode.value = 'idle'; pull.value = 0; offsetY.value = 0; pillScaleX.value = 1; pillScaleY.value = 1; contentShift.value = 0; statusLabel.value = ''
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
  hangY = offsetY.value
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
      mode.value = 'idle'; pull.value = 0; offsetY.value = 0; statusLabel.value = ''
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
  mode.value = 'idle'; pull.value = 0; offsetY.value = 0; statusLabel.value = ''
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
  const p = Math.min(1.15, Math.pow(dy / 140, 0.86))
  pull.value = p
  offsetY.value = 34 * p
  pillScaleX.value = 1 + 0.025 * Math.min(1, p)
  pillScaleY.value = 1 - 0.02 * Math.min(1, p)
  contentShift.value = 28 * p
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
      mode.value = 'idle'; pull.value = 0; offsetY.value = 0; contentShift.value = 0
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

const active = computed(() => mode.value !== 'idle')
const progress = computed(() => Math.max(0, Math.min(1, pull.value / THRESHOLD_PULL)))
const pillStyle = computed(() => ({
  transform: `translate3d(-50%, ${offsetY.value.toFixed(1)}px, 0) scale(${pillScaleX.value.toFixed(3)}, ${pillScaleY.value.toFixed(3)})`,
  opacity: mode.value === 'drag' ? Math.min(1, Math.max(0.28, progress.value * 1.15)) : 1,
}))
const dashOffset = computed(() => (44 * (1 - (mode.value === 'released' ? 0.72 : progress.value))).toFixed(2))
</script>

<template>
  <div v-if="active" class="island-drip-host" :class="'is-' + mode" :style="pillStyle" aria-live="polite">
    <svg class="web-refresh-ring" width="18" height="18" viewBox="0 0 20 20" aria-hidden="true">
      <circle cx="10" cy="10" r="7" fill="none" stroke="currentColor" stroke-opacity="0.18" stroke-width="2" />
      <circle
        cx="10"
        cy="10"
        r="7"
        fill="none"
        stroke="currentColor"
        stroke-width="2.1"
        stroke-linecap="round"
        stroke-dasharray="44"
        :stroke-dashoffset="dashOffset"
        :transform="mode === 'released' ? 'rotate(-90 10 10)' : `rotate(${(-90 + progress * 220).toFixed(1)} 10 10)`"
      />
    </svg>
    <span v-if="statusLabel" class="drip-caption">{{ statusLabel }}</span>
  </div>
</template>

<style scoped>
.island-drip-host {
  position: fixed;
  top: calc(max(6px, env(safe-area-inset-top)) + 48px);
  left: 50%;
  z-index: 60;
  pointer-events: none;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 7px 14px 7px 11px;
  border-radius: var(--ui-radius-pill, 999px);
  background: color-mix(in srgb, var(--surface) 92%, transparent);
  color: var(--accent);
  border: 1px solid color-mix(in srgb, var(--accent) 20%, var(--line));
  box-shadow: 0 8px 24px rgb(15 23 42 / .10), 0 1px 3px rgb(15 23 42 / .06);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  will-change: transform, opacity;
}
.web-refresh-ring { flex: none; display: block; }
.island-drip-host.is-released .web-refresh-ring { animation: web-refresh-orbit .85s linear infinite; }
.drip-caption {
  font-size: .78rem;
  font-weight: 600;
  color: var(--text);
  white-space: nowrap;
}
@keyframes web-refresh-orbit {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}
@media (prefers-reduced-motion: reduce) {
  .island-drip-host.is-released .web-refresh-ring { animation: none; }
}
</style>
