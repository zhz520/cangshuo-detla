<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  type CarouselCardItem,
  NEON_STEP_DUR,
  neonCardScale,
  neonCardYaw,
  neonEaseStep,
  neonPressBump,
  neonSparkOffsets,
  stepNeonFreeSpring,
  wrapCarouselDist,
} from '../../../../contracts/neon-card-carousel'

export type { CarouselCardItem }

const props = defineProps<{
  items: CarouselCardItem[]
  modelValue: string
}>()

const emit = defineEmits<{ (e: 'update:modelValue', id: string): void }>()

const pos = ref(0)
const vel = ref(0)
const target = ref(0)
const mode = ref<0 | 1 | 2>(0) // 0 auto, 1 free spring, 2 drag
const pressElapsed = ref(-1)
const paused = ref(false)
let raf = 0
let lastTs = 0
let autoT0 = 0
let autoBase = 0
let releaseTs = 0
let pressStartTs = -10
let dragStartX = 0
let dragMoved = false

const reduced = () => typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

const count = computed(() => props.items.length)

function syncFromValue() {
  const idx = props.items.findIndex(x => x.id === props.modelValue)
  if (idx >= 0 && reduced()) { pos.value = target.value = idx; vel.value = 0; return }
  if (idx >= 0 && Math.abs(wrapCarouselDist(idx, pos.value, count.value)) > 0.25) {
    target.value = idx
    mode.value = 1
    releaseTs = performance.now() / 1000
  }
}

watch(() => props.modelValue, syncFromValue, { immediate: true })
watch(() => props.items.length, () => {
  pos.value = 0; target.value = 0; autoBase = 0
})

function step(ts: number) {
  const now = ts / 1000
  if (!lastTs) { lastTs = now; autoT0 = now }
  const dt = Math.min(Math.max(now - lastTs, 1 / 240), 1 / 20)
  lastTs = now
  const n = count.value
  if (n > 1) {
    if (mode.value === 0 && !paused.value && !props.modelValue) {
      const uu = (now - autoT0) / NEON_STEP_DUR
      const fl = Math.floor(uu)
      const nextPos = autoBase + fl + neonEaseStep(uu - fl)
      const raw = (nextPos - pos.value) / dt
      vel.value += (raw - vel.value) * 0.55
      pos.value = nextPos
    } else if (mode.value === 1) {
      const next = stepNeonFreeSpring(pos.value, vel.value, target.value, dt)
      pos.value = next.pos
      vel.value = next.vel
      if (Math.abs(pos.value - target.value) < 0.002 && Math.abs(vel.value) < 0.02 && now - releaseTs > 1.1) {
        pos.value = target.value
        vel.value = 0
        autoBase = target.value
        autoT0 = now - NEON_STEP_DUR * 0.05
        if (!props.modelValue && !paused.value) mode.value = 0
      }
    }
  }
  pressElapsed.value = pressStartTs > 0 ? now - pressStartTs : -1
  raf = requestAnimationFrame(step)
}

function selectIndex(idx: number) {
  if (!count.value) return
  const normalized = ((idx % count.value) + count.value) % count.value
  const d = wrapCarouselDist(normalized, pos.value, count.value)
  target.value = pos.value + d
  mode.value = 1
  releaseTs = performance.now() / 1000
  pressStartTs = releaseTs
  const item = props.items[normalized]
  if (item) emit('update:modelValue', item.id)
}

function onPointerDown(e: PointerEvent) {
  if (count.value <= 1) return
  dragStartX = e.clientX
  dragMoved = false
  paused.value = true
  mode.value = 2
}
function onPointerMove(e: PointerEvent) {
  if (mode.value !== 2 || count.value <= 1) return
  const dx = e.clientX - dragStartX
  if (Math.abs(dx) > 4) dragMoved = true
  dragStartX = e.clientX
  const delta = -dx / 150
  pos.value += delta
  vel.value += (delta * 20 - vel.value) * 0.35
}
function onPointerUp() {
  if (mode.value !== 2) return
  if (dragMoved && count.value > 0) {
    const snap = Math.round(pos.value + vel.value * 0.08)
    target.value = snap
    mode.value = 1
    releaseTs = performance.now() / 1000
    const idx = ((snap % count.value) + count.value) % count.value
    const item = props.items[idx]
    if (item) emit('update:modelValue', item.id)
  } else {
    mode.value = 1
    releaseTs = performance.now() / 1000
  }
}

const activeIdx = computed(() => {
  if (!count.value) return 0
  return ((Math.round(pos.value) % count.value) + count.value) % count.value
})

function cardStyle(index: number) {
  const n = count.value
  if (!n) return {}
  if (reduced()) {
    const selected = props.items[index]?.id === props.modelValue || (!props.modelValue && index === 0)
    return {
      transform: `translate3d(${(index - activeIdx.value) * 140}px,0,0) scale(${selected ? 1 : 0.86})`,
      opacity: selected ? 1 : 0.65,
      zIndex: selected ? 10 : 5,
    }
  }
  const d = wrapCarouselDist(index, pos.value, n)
  const ad = Math.abs(d)
  const press = pressElapsed.value >= 0 ? neonPressBump(pressElapsed.value) : 0
  const scale = neonCardScale(ad, press)
  const yaw = neonCardYaw(d, Math.max(-6, Math.min(6, vel.value)))
  const tx = d * 124
  const tz = -ad * 46
  const opacity = Math.max(0, 1 - Math.max(0, ad - 1.2) * 0.7)
  return {
    transform: `translate3d(${tx.toFixed(1)}px, 0, ${tz.toFixed(1)}px) rotateY(${yaw.toFixed(1)}deg) scale(${scale.toFixed(4)})`,
    opacity: opacity.toFixed(3),
    zIndex: String(Math.round(100 - ad * 20)),
  }
}

const sparks = computed(() => (reduced() || pressElapsed.value < 0) ? [] : neonSparkOffsets(pressElapsed.value, 18))

onMounted(() => {
  if (!reduced()) raf = requestAnimationFrame(step)
})
onBeforeUnmount(() => cancelAnimationFrame(raf))
</script>

<template>
  <section
    v-if="items.length"
    class="neon-carousel"
    aria-label="精选套餐 3D 展示"
    @pointerdown="onPointerDown"
    @pointermove="onPointerMove"
    @pointerup="onPointerUp"
    @pointercancel="onPointerUp"
  >
    <div class="neon-floor" aria-hidden="true" />
    <div class="neon-stage">
      <button
        v-for="(card, index) in items"
        :key="card.id"
        type="button"
        class="neon-card rc-tier-surface"
        :class="{ active: card.id === modelValue || (!modelValue && index === activeIdx) }"
        :data-tier="card.tier || 'plus'"
        :data-effect="card.effectPreset || undefined"
        :data-rc-scope="card.scopeAttr || undefined"
        :style="cardStyle(index)"
        :aria-pressed="card.id === modelValue"
        @click="selectIndex(index)"
      >
        <span class="card-rim" aria-hidden="true" />
        <span v-if="card.badgeText" class="card-badge">{{ card.badgeText }}</span>
        <small class="card-caption">{{ card.label }}</small>
        <strong class="card-val">{{ card.valueText }}</strong>
        <span v-if="card.extraText" class="card-extra">{{ card.extraText }}</span>
      </button>
      <div v-if="sparks.length" class="neon-sparks" aria-hidden="true">
        <span
          v-for="(s, i) in sparks"
          :key="i"
          class="spark-dot"
          :style="{ transform: `translate3d(${s.x.toFixed(1)}px, ${s.y.toFixed(1)}px, 0)`, opacity: s.opacity, width: `${s.r * 2}px`, height: `${s.r * 2}px` }"
        />
      </div>
    </div>
    <div v-if="items.length > 1" class="neon-dots" role="tablist" aria-label="切换卡片">
      <button
        v-for="(card, index) in items"
        :key="card.id"
        type="button"
        role="tab"
        class="dot-pill"
        :class="{ active: index === activeIdx }"
        :aria-selected="index === activeIdx"
        :aria-label="card.label"
        @click="selectIndex(index)"
      />
    </div>
  </section>
</template>

<style scoped>
.neon-carousel {
  position: relative; overflow: hidden; border-radius: var(--ui-radius-lg, 18px);
  padding: 18px 8px 14px; display: grid; gap: 10px; perspective: 860px; touch-action: pan-y;
  background: radial-gradient(ellipse at 50% 82%, color-mix(in srgb, var(--accent) 18%, transparent), transparent 65%),
    color-mix(in srgb, var(--surface) 92%, var(--accent) 8%);
  border: 1px solid color-mix(in srgb, var(--accent) 24%, var(--line));
}
.neon-floor {
  position: absolute; left: 15%; right: 15%; bottom: 26px; height: 22px; border-radius: 999px;
  background: color-mix(in srgb, var(--accent) 34%, transparent); filter: blur(16px); pointer-events: none;
}
.neon-stage { position: relative; height: 146px; display: grid; place-items: center; transform-style: preserve-3d; pointer-events: none; }
.neon-card {
  position: absolute; overflow: hidden; width: 192px; height: 126px; padding: 14px; border-radius: 16px; border: 1px solid var(--rc-border, transparent);
  display: grid; align-content: center; justify-items: center; gap: 5px; text-align: center; cursor: pointer; pointer-events: auto;
  color: var(--rc-text, var(--text)); background: var(--rc-bg, linear-gradient(145deg, color-mix(in srgb, var(--surface) 74%, var(--accent) 26%), var(--surface)));
  box-shadow: var(--rc-glow, 0 12px 28px color-mix(in srgb, var(--accent) 24%, transparent));
  transform-style: preserve-3d; will-change: transform, opacity;
}
.neon-card.active {
  outline: 2px solid color-mix(in srgb, var(--rc-accent, var(--accent)) 76%, #fff 24%);
}
.card-rim {
  position: absolute; inset: 0; border-radius: inherit; pointer-events: none;
  border: 1px solid color-mix(in srgb, var(--rc-accent, var(--accent)) 36%, transparent);
}
.card-badge {
  position: absolute; top: 8px; right: 8px; padding: 1px 7px; border-radius: 999px;
  font-size: .64rem; font-weight: 700; color: var(--rc-accent, var(--accent));
  background: color-mix(in srgb, var(--rc-accent, var(--accent)) 18%, transparent);
}
.card-caption { font-size: .75rem; color: var(--rc-muted, var(--muted)); font-weight: 600; }
.card-val { font-size: 1.5rem; font-weight: 800; font-variant-numeric: tabular-nums; line-height: 1.1; color: var(--rc-text, var(--text)); }
.card-extra { font-size: .75rem; color: var(--rc-accent, var(--accent)); font-weight: 650; }
.neon-sparks { position: absolute; left: 50%; top: 50%; width: 0; height: 0; pointer-events: none; z-index: 120; }
.spark-dot { position: absolute; border-radius: 999px; background: var(--accent); }
.neon-dots { display: flex; justify-content: center; gap: 6px; position: relative; z-index: 2; }
.dot-pill {
  min-width: 10px; min-height: 10px; width: 10px; height: 10px; padding: 0; border: 0;
  border-radius: 999px; background: color-mix(in srgb, var(--muted) 35%, transparent); cursor: pointer;
  transition: width 220ms cubic-bezier(0.22, 0.61, 0.36, 1), background-color 220ms ease;
}
.dot-pill.active { width: 22px; background: var(--accent); }
@media (prefers-reduced-motion: reduce) {
  .neon-card, .dot-pill { transition: none; }
}
</style>
