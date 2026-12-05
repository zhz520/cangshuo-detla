<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  POSTER_BTN_IN_SPRING,
  POSTER_CYCLE_SEC,
  POSTER_LOOP_SEC,
  POSTER_POP_SETTLE_SPRING,
  POSTER_PRESS_DOWN_SPRING,
  POSTER_PRESS_UP_SPRING,
  POSTER_SUB_SPRING,
  POSTER_TILT_RAD,
  POSTER_TITLE_SPRING,
  POSTER_VEL_DECAY,
  samplePosterSpring,
} from '../../../../contracts/living-posters'

const props = withDefaults(defineProps<{
  tierName?: string
  nextTierName?: string
  discountText?: string
  ctaTo?: string
}>(), {
  tierName: '会员权益',
  ctaTo: '/wallet/recharge',
})

const CARDS = computed(() => [
  { id: 'tier', title: props.tierName, sub: props.discountText || '专享折扣', seed: 0 },
  { id: 'priority', title: '优先排单', sub: '专属客服通道', seed: 1 },
  { id: 'gift', title: '充值加赠', sub: '多档充赠权益', seed: 2 },
  { id: 'next', title: props.nextTierName ? `晋级 ${props.nextTierName}` : '尊享身份', sub: '勋章与主页框', seed: 3 },
])

const stageEl = ref<HTMLElement>()
const titleEl = ref<HTMLElement>()
const subEl = ref<HTMLElement>()
const ctaEl = ref<HTMLElement>()
const sweepPos = ref(-30)
const scrollOffset = ref(0)
const bursting = ref(false)
const reduced = () => typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

let raf = 0
let lastTs = 0
let dragActive = false
let lastX = 0
let vel = 0
let burstTimer: number | undefined
const animations = new Set<Animation>()

function ctaDom(): HTMLElement | null {
  const v = ctaEl.value as unknown as { $el?: HTMLElement } | HTMLElement | null
  if (!v) return null
  return v instanceof HTMLElement ? v : v.$el ?? null
}

function track(anim: Animation | undefined) {
  if (!anim) return
  animations.add(anim)
  anim.onfinish = anim.oncancel = () => animations.delete(anim)
}

function tick(ts: number) {
  if (!lastTs) lastTs = ts
  const dt = Math.min((ts - lastTs) / 1000, 0.05)
  lastTs = ts
  const sec = ts / 1000
  const f = (sec / POSTER_LOOP_SEC) % 1
  sweepPos.value = -35 + f * 170
  if (!dragActive) {
    scrollOffset.value = (scrollOffset.value + vel * dt + (dt / POSTER_CYCLE_SEC) * 160) % 400
    vel *= Math.exp(-POSTER_VEL_DECAY * dt)
  }
  raf = requestAnimationFrame(tick)
}

function onPointerDown(e: PointerEvent) {
  if (reduced()) return
  dragActive = true
  lastX = e.clientX
  vel = 0
}
function onPointerMove(e: PointerEvent) {
  if (!dragActive) return
  const dx = e.clientX - lastX
  lastX = e.clientX
  scrollOffset.value = (scrollOffset.value - dx * 0.65 + 400) % 400
  vel = Math.max(-220, Math.min(220, -dx * 12))
}
function onPointerUp() { dragActive = false }

function onCtaPress(down: boolean) {
  const el = ctaDom()
  if (!el || reduced() || typeof el.animate !== 'function') return
  const spec = down ? POSTER_PRESS_DOWN_SPRING : POSTER_PRESS_UP_SPRING
  const pts = samplePosterSpring(spec, down ? 1 : 0.94, down ? 0.94 : 1, 0.32, 22)
  track(el.animate(pts.map(s => ({ transform: `scale(${s.toFixed(4)})` })), {
    duration: down ? 180 : 300,
    fill: down ? 'forwards' : 'none',
    easing: 'linear',
  }))
  if (!down) {
    bursting.value = true
    window.clearTimeout(burstTimer)
    burstTimer = window.setTimeout(() => { bursting.value = false }, 700)
    const pop = samplePosterSpring(POSTER_POP_SETTLE_SPRING, 1.04, 1, 0.4, 24)
    track(el.animate(pop.map(s => ({ transform: `scale(${s.toFixed(4)})` })), { duration: 400, delay: 180, easing: 'linear' }))
  }
}

onMounted(() => {
  if (reduced()) return
  if (typeof Element.prototype.animate === 'function') {
    const enter = (el: HTMLElement | undefined, spec: typeof POSTER_TITLE_SPRING, delay: number) => {
      if (!el) return
      const pts = samplePosterSpring(spec, 0, 1, 0.68, 30)
      track(el.animate(pts.map(p => ({
        opacity: Math.max(0, Math.min(1, p)),
        transform: `translateY(${((1 - p) * 18).toFixed(2)}px)`,
      })), { duration: 680, delay, fill: 'backwards', easing: 'linear' }))
    }
    enter(titleEl.value, POSTER_TITLE_SPRING, 100)
    enter(subEl.value, POSTER_SUB_SPRING, 180)
    const cta = ctaDom()
    if (cta) {
      const pts = samplePosterSpring(POSTER_BTN_IN_SPRING, 0, 1, 0.56, 26)
      track(cta.animate(pts.map(p => ({
        opacity: Math.max(0, Math.min(1, p)),
        transform: `scale(${(0.85 + 0.15 * p).toFixed(4)})`,
      })), { duration: 560, delay: 260, fill: 'backwards', easing: 'linear' }))
    }
  }
  raf = requestAnimationFrame(tick)
})

onBeforeUnmount(() => {
  cancelAnimationFrame(raf)
  window.clearTimeout(burstTimer)
  for (const a of animations) a.cancel()
  animations.clear()
})

const wallTransform = computed(() =>
  `rotate(${POSTER_TILT_RAD}rad) translate3d(${(-scrollOffset.value % 140).toFixed(1)}px, 0, 0)`,
)
</script>

<template>
  <section
    ref="stageEl"
    class="living-posters"
    aria-label="会员特权流"
    @pointerdown="onPointerDown"
    @pointermove="onPointerMove"
    @pointerup="onPointerUp"
    @pointercancel="onPointerUp"
  >
    <div class="poster-wall" :style="{ transform: wallTransform }" aria-hidden="true">
      <div class="poster-row">
        <article
          v-for="(card, idx) in [...CARDS, ...CARDS]"
          :key="card.id + '-' + idx"
          class="poster-card"
          :data-seed="card.seed"
        >
          <span class="poster-sheen" :style="{ transform: `translateX(${sweepPos.toFixed(1)}%) rotate(-24.2deg)` }" />
          <strong>{{ card.title }}</strong>
          <small>{{ card.sub }}</small>
        </article>
      </div>
    </div>
    <div class="poster-chrome" :class="{ bursting }">
      <h2 ref="titleEl">升级会员权益</h2>
      <p ref="subEl" class="poster-sub">等级折扣、专属徽章与充赠通道一并解锁</p>
      <RouterLink
        ref="ctaEl"
        class="button primary poster-cta"
        :to="ctaTo"
        @pointerdown="onCtaPress(true)"
        @pointerup="onCtaPress(false)"
        @pointercancel="onCtaPress(false)"
      >前往充值解锁</RouterLink>
    </div>
  </section>
</template>

<style scoped>
.living-posters {
  position: relative; overflow: hidden; border-radius: var(--ui-radius-lg, 18px);
  padding: 20px var(--ui-space-4); min-height: 210px; display: grid; place-items: center;
  background: radial-gradient(circle at 75% 20%, color-mix(in srgb, var(--accent) 22%, transparent), transparent 62%),
    linear-gradient(155deg, color-mix(in srgb, var(--accent) 14%, var(--surface)), var(--surface));
  border: 1px solid color-mix(in srgb, var(--accent) 22%, var(--line));
  touch-action: pan-y;
}
.poster-wall {
  position: absolute; inset: -24px -60px auto; height: 150px; opacity: .55;
  pointer-events: none; will-change: transform; mask-image: linear-gradient(to bottom, #000 35%, transparent);
}
.poster-row { display: flex; gap: 12px; width: max-content; }
.poster-card {
  position: relative; overflow: hidden; width: 124px; height: 108px; padding: 12px; border-radius: 16px;
  display: grid; align-content: end; gap: 4px;
  background: color-mix(in srgb, var(--surface) 82%, var(--accent) 18%);
  border: 1px solid color-mix(in srgb, var(--accent) 28%, var(--line));
  box-shadow: 0 8px 20px color-mix(in srgb, var(--ink, #000) 8%, transparent);
}
.poster-card[data-seed="1"] { background: color-mix(in srgb, var(--surface) 76%, var(--accent) 24%); }
.poster-card[data-seed="2"] { background: color-mix(in srgb, var(--surface) 86%, var(--accent) 14%); }
.poster-card strong { font-size: .8125rem; color: var(--text); }
.poster-card small { font-size: .72rem; color: var(--muted); }
.poster-sheen {
  position: absolute; inset: -20% 0; width: 46px;
  background: linear-gradient(90deg, transparent, color-mix(in srgb, #fff 36%, transparent), transparent);
}
.poster-chrome {
  position: relative; z-index: 1; display: grid; justify-items: center; gap: 8px;
  text-align: center; padding-top: 46px;
}
.poster-chrome h2 { margin: 0; font-size: 1.25rem; letter-spacing: -.02em; }
.poster-sub { margin: 0; font-size: .8125rem; color: var(--muted); }
.poster-cta { min-height: 44px; padding-inline: 22px; margin-top: 4px; }
@media (prefers-reduced-motion: reduce) {
  .poster-wall { display: none; }
  .poster-chrome { padding-top: 0; }
}
</style>
