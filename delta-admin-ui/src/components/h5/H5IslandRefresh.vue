<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  DRIP_REST_OFFSET,
  DRIP_RETRACT_DUR_SEC,
  DRIP_RISE_DUR_SEC,
  dripCancelRetract,
  dripDropY,
  dripPillJelly,
} from '../../../../contracts/island-drip-refresh'

const props = defineProps({
  scrollEl: { type: Object, default: null },
  onRefresh: { type: Function, required: true },
})

const THRESHOLD_PULL = 0.68
const PILL_CY = 0
const REST_Y = Math.min(28, DRIP_REST_OFFSET * 0.48)

const mode = ref('idle')
const pull = ref(0)
const offsetY = ref(0)
const pillScaleX = ref(1)
const pillScaleY = ref(1)
const label = ref('')

let startY = 0
let startX = 0
let tracking = false
let startPull = 0
let hangY = 0
let modeTs = 0
let retractFrom = 0
let raf = 0

const reduced = () => typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

function tick() {
  const now = performance.now() / 1000
  const s = Math.max(0, now - modeTs)
  if (mode.value === 'retract') {
    const p = dripCancelRetract(retractFrom, s)
    pull.value = p
    offsetY.value = 34 * p
    pillScaleX.value = 1
    pillScaleY.value = 1
    if (s >= DRIP_RETRACT_DUR_SEC || p <= 0.002) {
      mode.value = 'idle'; pull.value = 0; offsetY.value = 0; label.value = ''; return
    }
  } else if (mode.value === 'released' || mode.value === 'merging') {
    const merge = mode.value === 'merging'
    offsetY.value = Math.max(0, dripDropY(s, hangY, REST_Y, PILL_CY, merge, s))
    const j = dripPillJelly(startPull, s, merge ? s : -1)
    pillScaleX.value = j.sx
    pillScaleY.value = j.sy
    if (merge && s >= DRIP_RISE_DUR_SEC) {
      mode.value = 'idle'; pull.value = 0; offsetY.value = 0; pillScaleX.value = 1; pillScaleY.value = 1; label.value = ''; return
    }
  }
  if (mode.value !== 'idle' && mode.value !== 'drag') raf = requestAnimationFrame(tick)
}

function cancelDrag() {
  if (!tracking) return
  tracking = false
  mode.value = 'idle'; pull.value = 0; offsetY.value = 0; label.value = ''
  pillScaleX.value = 1; pillScaleY.value = 1
}
function start(e) {
  if (e.touches.length !== 1) { cancelDrag(); return }
  if (mode.value !== 'idle') return
  const host = props.scrollEl
  if (!host || !host.contains(e.target) || host.scrollTop > 1 || e.target.closest?.('input,textarea,select,[contenteditable=true]') || [...document.querySelectorAll('.el-overlay')].some(el => el.getClientRects().length)) return
  tracking = true; startY = e.touches[0].clientY; startX = e.touches[0].clientX
}
function move(e) {
  if (!tracking) return
  if (e.touches.length !== 1) { cancelDrag(); return }
  const dy = e.touches[0].clientY - startY
  const dx = e.touches[0].clientX - startX
  if (Math.abs(dx) > Math.max(6, Math.abs(dy) * 1.15) || dy < 0) { cancelDrag(); return }
  if (dy <= 6) { pull.value = 0; return }
  if ((props.scrollEl?.scrollTop ?? 1) > 1) { cancelDrag(); return }
  if (e.cancelable) e.preventDefault()
  mode.value = 'drag'
  const p = Math.min(1.15, Math.pow(dy / 140, 0.86))
  pull.value = p
  offsetY.value = 34 * p
  pillScaleX.value = 1 + 0.025 * Math.min(1, p)
  pillScaleY.value = 1 - 0.02 * Math.min(1, p)
  label.value = p >= THRESHOLD_PULL ? '松开刷新' : '下拉刷新'
}
async function end() {
  if (!tracking) return
  tracking = false
  if (mode.value !== 'drag') return
  if (pull.value >= THRESHOLD_PULL) {
    mode.value = 'released'; modeTs = performance.now() / 1000; startPull = pull.value; hangY = offsetY.value
    label.value = '正在刷新…'
    if (!reduced()) { cancelAnimationFrame(raf); raf = requestAnimationFrame(tick) }
    try { await props.onRefresh(); label.value = '已更新' }
    finally {
      if (reduced()) { mode.value = 'idle'; pull.value = 0; offsetY.value = 0; label.value = '' }
      else { mode.value = 'merging'; modeTs = performance.now() / 1000; cancelAnimationFrame(raf); raf = requestAnimationFrame(tick) }
    }
  } else {
    retractFrom = pull.value; mode.value = 'retract'; modeTs = performance.now() / 1000; label.value = ''
    if (reduced()) { mode.value = 'idle'; pull.value = 0; offsetY.value = 0 }
    else { cancelAnimationFrame(raf); raf = requestAnimationFrame(tick) }
  }
}

onMounted(() => {
  window.addEventListener('touchstart', start, { passive: true })
  window.addEventListener('touchmove', move, { passive: false })
  window.addEventListener('touchend', end, { passive: true })
  window.addEventListener('touchcancel', cancelDrag, { passive: true })
})
onBeforeUnmount(() => {
  cancelAnimationFrame(raf)
  window.removeEventListener('touchstart', start)
  window.removeEventListener('touchmove', move)
  window.removeEventListener('touchend', end)
  window.removeEventListener('touchcancel', cancelDrag)
})

const progress = computed(() => Math.max(0, Math.min(1, pull.value / THRESHOLD_PULL)))
const pillStyle = computed(() => ({
  transform: `translate3d(-50%, ${offsetY.value.toFixed(1)}px, 0) scale(${pillScaleX.value.toFixed(3)}, ${pillScaleY.value.toFixed(3)})`,
  opacity: mode.value === 'drag' ? Math.min(1, Math.max(0.25, progress.value * 1.15)) : 1,
}))
const dashOffset = computed(() => (44 * (1 - (mode.value === 'released' ? 0.72 : progress.value))).toFixed(2))
</script>

<template>
  <div v-if="mode !== 'idle'" class="h5-island-refresh" :class="'is-' + mode" :style="pillStyle" aria-live="polite">
    <svg class="h5-refresh-ring" width="18" height="18" viewBox="0 0 20 20" aria-hidden="true">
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
    <span v-if="label" class="h5-drip-label">{{ label }}</span>
  </div>
</template>

<style scoped>
.h5-island-refresh {
  position: fixed;
  top: calc(var(--app-safe-top, 0px) + 54px);
  left: 50%;
  z-index: 2100;
  pointer-events: none;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 7px 14px 7px 11px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.92);
  color: var(--h5-accent, #1677ff);
  border: 1px solid rgba(22, 119, 255, 0.16);
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.10), 0 1px 3px rgba(15, 23, 42, 0.06);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  will-change: transform, opacity;
}
.h5-refresh-ring { flex: none; display: block; }
.h5-island-refresh.is-released .h5-refresh-ring { animation: h5-refresh-orbit .85s linear infinite; }
.h5-drip-label { font-size: 12px; font-weight: 600; color: #1f2937; white-space: nowrap; }
@keyframes h5-refresh-orbit {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}
@media (prefers-reduced-motion: reduce) {
  .h5-island-refresh.is-released .h5-refresh-ring { animation: none; }
}
</style>
