<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  DRIP_REST_OFFSET,
  DRIP_REST_RADIUS,
  DRIP_RETRACT_DUR_SEC,
  DRIP_RISE_DUR_SEC,
  dripCancelRetract,
  dripDropY,
  dripNeckPath,
  dripPillJelly,
} from '../../../../contracts/island-drip-refresh'

const props = defineProps({
  scrollEl: { type: Object, default: null },
  onRefresh: { type: Function, required: true },
})

const THRESHOLD_PULL = 0.68
const PILL_CX = 80
const PILL_CY = 18
const PILL_BOT = 32
const REST_Y = PILL_BOT + DRIP_REST_OFFSET * 0.75

const mode = ref('idle')
const pull = ref(0)
const dropYPos = ref(PILL_CY)
const dropRadius = ref(8)
const pillScaleX = ref(1)
const pillScaleY = ref(1)
const label = ref('')

let startY = 0
let startX = 0
let tracking = false
let startPull = 0
let hangY = PILL_CY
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
    dropYPos.value = PILL_CY + 24 * Math.pow(p, 1.2)
    dropRadius.value = 6 + 3 * p
    if (s >= DRIP_RETRACT_DUR_SEC || p <= 0.002) {
      mode.value = 'idle'; pull.value = 0; label.value = ''; return
    }
  } else if (mode.value === 'released' || mode.value === 'merging') {
    const merge = mode.value === 'merging'
    dropYPos.value = dripDropY(s, hangY, REST_Y, PILL_CY, merge, s)
    dropRadius.value = merge ? 9 : Math.min(DRIP_REST_RADIUS * 0.72, 9 + 4 * Math.min(1, s / 0.22))
    const j = dripPillJelly(startPull, s, merge ? s : -1)
    pillScaleX.value = j.sx
    pillScaleY.value = j.sy
    if (merge && s >= DRIP_RISE_DUR_SEC) {
      mode.value = 'idle'; pull.value = 0; pillScaleX.value = 1; pillScaleY.value = 1; label.value = ''; return
    }
  }
  if (mode.value !== 'idle' && mode.value !== 'drag') raf = requestAnimationFrame(tick)
}

function cancelDrag() {
  if (!tracking) return
  tracking = false
  mode.value = 'idle'; pull.value = 0; label.value = ''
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
  const p = Math.min(1.2, Math.pow(dy / 140, 0.86))
  pull.value = p
  dropYPos.value = PILL_CY + 28 * Math.pow(p, 1.2)
  dropRadius.value = 7 + 3.2 * p
  pillScaleX.value = 1 - 0.035 * p
  pillScaleY.value = 1 + 0.03 * p
  label.value = p >= THRESHOLD_PULL ? '松开刷新' : '下拉刷新'
}
async function end() {
  if (!tracking) return
  tracking = false
  if (mode.value !== 'drag') return
  if (pull.value >= THRESHOLD_PULL) {
    mode.value = 'released'; modeTs = performance.now() / 1000; startPull = pull.value; hangY = dropYPos.value
    label.value = '正在刷新…'
    if (!reduced()) { cancelAnimationFrame(raf); raf = requestAnimationFrame(tick) }
    try { await props.onRefresh(); label.value = '已更新' }
    finally {
      if (reduced()) { mode.value = 'idle'; pull.value = 0; label.value = '' }
      else { mode.value = 'merging'; modeTs = performance.now() / 1000; cancelAnimationFrame(raf); raf = requestAnimationFrame(tick) }
    }
  } else {
    retractFrom = pull.value; mode.value = 'retract'; modeTs = performance.now() / 1000; label.value = ''
    if (reduced()) { mode.value = 'idle'; pull.value = 0 }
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

const neckD = computed(() => mode.value === 'drag' || mode.value === 'retract'
  ? dripNeckPath(PILL_CX, PILL_BOT, dropYPos.value, dropRadius.value, pull.value) : '')
</script>

<template>
  <div v-if="mode !== 'idle'" class="h5-island-refresh" aria-live="polite">
    <svg width="160" height="100" viewBox="0 0 160 100" aria-hidden="true">
      <defs>
        <filter id="h5-island-goo" color-interpolation-filters="sRGB">
          <feGaussianBlur in="SourceGraphic" stdDeviation="4" result="blur" />
          <feColorMatrix in="blur" mode="matrix" values="1 0 0 0 0  0 1 0 0 0  0 0 1 0 0  0 0 0 28 -11" result="goo" />
          <feComposite in="SourceGraphic" in2="goo" operator="atop" />
        </filter>
      </defs>
      <g filter="url(#h5-island-goo)">
        <rect :x="PILL_CX - 34 * pillScaleX" y="6" :width="68 * pillScaleX" :height="24 * pillScaleY" rx="12" fill="var(--h5-accent, #1677ff)" />
        <path v-if="neckD" :d="neckD" fill="var(--h5-accent, #1677ff)" />
        <circle :cx="PILL_CX" :cy="dropYPos" :r="dropRadius" fill="var(--h5-accent, #1677ff)" />
      </g>
    </svg>
    <span v-if="label" class="h5-drip-label">{{ label }}</span>
  </div>
</template>

<style scoped>
.h5-island-refresh {
  position: fixed; top: max(4px, var(--app-safe-top, 0px)); left: 50%; transform: translateX(-50%);
  z-index: 2100; pointer-events: none; display: grid; justify-items: center;
}
.h5-drip-label {
  margin-top: -10px; padding: 2px 10px; border-radius: 999px; font-size: 12px; font-weight: 600;
  color: #fff; background: var(--h5-accent, #1677ff);
}
@media (prefers-reduced-motion: reduce) {
  .h5-island-refresh svg { visibility: hidden; }
}
</style>
