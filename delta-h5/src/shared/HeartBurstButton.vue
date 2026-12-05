<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import {
  buildHeartParticles,
  HEART_RING_DURATION_SEC,
  heartPopScaleAt,
  pillSquishAt,
  sampleHeartParticle,
} from '../../../contracts/heart-burst'
import UiIcon from './UiIcon.vue'

const props = withDefaults(defineProps<{
  active: boolean
  label: string
  activeText?: string
  inactiveText?: string
  compact?: boolean
  disabled?: boolean
  count?: number
  className?: string
}>(), { compact: false, disabled: false, className: 'button' })

const emit = defineEmits<{ (e: 'click', event: MouseEvent): void }>()

const btnEl = ref<HTMLElement>()
const iconEl = ref<HTMLElement>()
const ringEl = ref<HTMLElement>()
const dotEls = ref<(HTMLElement | null)[]>([])
const burstSeed = ref(0)
const burstNodes = ref<ReturnType<typeof buildHeartParticles>>([])
const running = new Set<Animation>()
let clearTimer: number | undefined

const reduced = () => typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

function track(anim: Animation | undefined) {
  if (!anim) return
  running.add(anim)
  anim.onfinish = anim.oncancel = () => running.delete(anim)
}

function playBurst(liked: boolean) {
  if (reduced() || typeof Element.prototype.animate !== 'function') return
  const pill = btnEl.value
  const icon = iconEl.value
  if (pill) {
    const sqFrames = Array.from({ length: 18 }, (_, i) => {
      const s = pillSquishAt((i / 17) * 0.45)
      return { transform: `scale(${s.toFixed(4)})` }
    })
    track(pill.animate(sqFrames, { duration: 420, easing: 'linear' }))
  }
  if (icon) {
    const popFrames = Array.from({ length: 24 }, (_, i) => {
      const s = heartPopScaleAt((i / 23) * 0.65, liked)
      return { transform: `scale(${s.toFixed(4)})` }
    })
    track(icon.animate(popFrames, { duration: 580, easing: 'linear' }))
  }
  if (!liked) return

  burstSeed.value = (Date.now() & 0xffffff) + 77
  burstNodes.value = buildHeartParticles(burstSeed.value, 0.23)
  window.clearTimeout(clearTimer)
  clearTimer = window.setTimeout(() => { burstNodes.value = [] }, 1400)

  queueMicrotask(() => {
    if (ringEl.value) {
      track(ringEl.value.animate([
        { opacity: 0.72, transform: 'translate(-50%,-50%) scale(0.45)' },
        { opacity: 0, transform: 'translate(-50%,-50%) scale(2.1)' },
      ], { duration: Math.round(HEART_RING_DURATION_SEC * 1000), easing: 'cubic-bezier(0.22, 0.61, 0.36, 1)' }))
    }
    const list = burstNodes.value
    for (let i = 0; i < list.length; i++) {
      const node = dotEls.value[i]
      const particle = list[i]
      if (!node || !particle) continue
      const steps = 16
      const frames: Keyframe[] = []
      for (let s = 0; s <= steps; s++) {
        const t = (s / steps) * particle.life
        const sample = sampleHeartParticle(particle, particle.delay + t)
        if (!sample) {
          frames.push({ offset: s / steps, opacity: 0, transform: 'translate3d(0,0,0) scale(0.2)' })
        } else {
          frames.push({
            offset: s / steps,
            opacity: Number(sample.opacity.toFixed(2)),
            transform: `translate3d(${sample.x.toFixed(1)}px,${sample.y.toFixed(1)}px,0) rotate(${sample.rot.toFixed(2)}rad) scale(${Math.max(0.35, sample.r / 2.2).toFixed(2)})`,
          })
        }
      }
      track(node.animate(frames, {
        duration: Math.round(Math.min(1250, particle.life * 750)),
        delay: Math.round(particle.delay * 1000),
        easing: 'linear',
        fill: 'both',
      }))
    }
  })
}

watch(() => props.active, (next, prev) => {
  if (next === prev) return
  playBurst(next)
})

onBeforeUnmount(() => {
  window.clearTimeout(clearTimer)
  for (const a of running) a.cancel()
  running.clear()
})
</script>

<template>
  <button
    ref="btnEl"
    type="button"
    class="heart-burst-btn"
    :class="[className, { active }]"
    :disabled="disabled"
    :aria-pressed="active"
    @click="emit('click', $event)"
  >
    <span ref="iconEl" class="heart-icon-stage" aria-hidden="true">
      <UiIcon :name="active ? 'menu-heart' : 'svc-heart'" :size="compact ? 20 : 18" />
      <span v-if="burstNodes.length" ref="ringEl" class="burst-ring" />
      <span v-if="burstNodes.length" class="burst-field">
        <span
          v-for="(p, i) in burstNodes"
          :key="burstSeed + '-' + i"
          :ref="el => { dotEls[i] = el as HTMLElement | null }"
          class="burst-mote"
          :class="[p.isDot ? 'is-dot' : 'is-heart', p.tint < 0.34 ? 'tone-a' : p.tint < 0.8 ? 'tone-b' : 'tone-c']"
        />
      </span>
    </span>
    <span :class="{ 'visually-hidden': compact }">{{ active ? (activeText || label) : (inactiveText || label) }}</span>
    <span v-if="count != null" class="burst-count">{{ count }}</span>
  </button>
</template>

<style scoped>
.heart-burst-btn { position: relative; display: inline-flex; align-items: center; gap: 6px; overflow: visible; }
.heart-burst-btn.active .heart-icon-stage { color: var(--heart-active, #ff3d4f); }
.heart-icon-stage { position: relative; display: inline-grid; place-items: center; flex: none; transform-origin: center; }
.burst-ring {
  position: absolute; left: 50%; top: 50%; width: 22px; height: 22px; border-radius: 999px;
  border: 2px solid color-mix(in srgb, #ff6b66 75%, transparent); pointer-events: none;
}
.burst-field { position: absolute; left: 50%; top: 50%; width: 0; height: 0; pointer-events: none; }
.burst-mote { position: absolute; left: -3px; top: -3px; width: 6px; height: 6px; border-radius: 999px; }
.burst-mote.is-heart { border-radius: 2px 2px 50% 50%; width: 7px; height: 7px; }
.burst-mote.tone-a { background: #ff6b66; }
.burst-mote.tone-b { background: #ff3d4f; }
.burst-mote.tone-c { background: #db1f3d; }
.burst-count { font-variant-numeric: tabular-nums; font-size: .8125rem; color: var(--muted); }
</style>
