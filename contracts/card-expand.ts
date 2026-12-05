// Preserved from https://stringers.io/motion/code/expo/shared-element-card-expand.tsx
// SwiftUI response/dampingFraction -> k/c:
//   OPEN_SPRING:   mass=1, stiffness=223.8, damping=25.13 (0.42 / 0.84)
//   CLOSE_SPRING:  mass=1, stiffness=273.4, damping=28.44 (0.38 / 0.86)
//   PRESS_SPRING:  mass=1, stiffness=815.7, damping=45.7  (0.22 / 0.80)
// Timing: PRESS_MS=120, press scale = 1 - 0.028 = 0.972, overdrag rubber factor = 0.22

export type ExpandSpringSpec = {
  mass: number
  stiffness: number
  damping: number
}

export const OPEN_SPRING: ExpandSpringSpec = { mass: 1, stiffness: 223.8, damping: 25.13 }
export const CLOSE_SPRING: ExpandSpringSpec = { mass: 1, stiffness: 273.4, damping: 28.44 }
export const PRESS_SPRING: ExpandSpringSpec = { mass: 1, stiffness: 815.7, damping: 45.7 }
export const CARD_PRESS_MS = 120
export const CARD_PRESS_SCALE = 0.972
export const CARD_EXPAND_DURATION_MS = 460
export const CARD_COLLAPSE_DURATION_MS = 420

const sampledCache = new Map<string, number[]>()

export function sampleExpandSpring(
  kind: 'open' | 'close' | 'press',
  seconds = kind === 'open' ? 0.46 : kind === 'close' ? 0.42 : 0.24,
  steps = kind === 'press' ? 20 : 36,
): number[] {
  const key = `${kind}:${seconds}:${steps}`
  const hit = sampledCache.get(key)
  if (hit) return hit
  const spec = kind === 'open' ? OPEN_SPRING : kind === 'close' ? CLOSE_SPRING : PRESS_SPRING
  const dt = seconds / steps
  let x = 0
  let v = 0
  const points = [0]
  for (let i = 1; i < steps; i++) {
    const h = dt / 4
    for (let s = 0; s < 4; s++) {
      const a = (-spec.stiffness * (x - 1) - spec.damping * v) / spec.mass
      v += a * h
      x += v * h
    }
    points.push(x)
  }
  points.push(1)
  sampledCache.set(key, points)
  return points
}

export function cardExpandFrames(
  from: { left: number; top: number; width: number; height: number; radius: string },
  to: { left: number; top: number; width: number; height: number; radius: string },
  direction: 'open' | 'close',
): Keyframe[] {
  const points = sampleExpandSpring(direction)
  return points.map(p => ({
    left: (from.left + (to.left - from.left) * p).toFixed(2) + 'px',
    top: (from.top + (to.top - from.top) * p).toFixed(2) + 'px',
    width: Math.max(1, from.width + (to.width - from.width) * p).toFixed(2) + 'px',
    height: Math.max(1, from.height + (to.height - from.height) * p).toFixed(2) + 'px',
    borderRadius: p < 0.5 ? from.radius : to.radius,
  }))
}

export function attachCardPressFeedback(root: HTMLElement, selector = '[data-shared-media]') {
  if (typeof window === 'undefined') return () => {}
  const media = matchMedia('(prefers-reduced-motion: reduce)')
  const active = new WeakMap<HTMLElement, Animation>()
  const down = (e: PointerEvent) => {
    if (media.matches || e.button !== 0) return
    const target = (e.target as Element | null)?.closest<HTMLElement>(selector)
    const card = target?.closest<HTMLElement>('a, button, .card, .roster-row') ?? target
    if (!card) return
    active.get(card)?.cancel()
    const pts = sampleExpandSpring('press')
    const frames = pts.map(p => ({ transform: `scale(${(1 - (1 - CARD_PRESS_SCALE) * p).toFixed(4)})` }))
    const anim = card.animate(frames, { duration: CARD_PRESS_MS, fill: 'forwards', easing: 'linear' })
    active.set(card, anim)
  }
  const release = (e: PointerEvent) => {
    const target = (e.target as Element | null)?.closest<HTMLElement>(selector)
    const card = target?.closest<HTMLElement>('a, button, .card, .roster-row') ?? target
    if (!card) return
    const prev = active.get(card)
    if (!prev) return
    prev.cancel()
    if (!media.matches) {
      const pts = sampleExpandSpring('press')
      card.animate(
        pts.map(p => ({ transform: `scale(${(CARD_PRESS_SCALE + (1 - CARD_PRESS_SCALE) * p).toFixed(4)})` })),
        { duration: 220, easing: 'linear' },
      )
    }
    active.delete(card)
  }
  root.addEventListener('pointerdown', down, { passive: true })
  root.addEventListener('pointerup', release, { passive: true })
  root.addEventListener('pointercancel', release, { passive: true })
  return () => {
    root.removeEventListener('pointerdown', down)
    root.removeEventListener('pointerup', release)
    root.removeEventListener('pointercancel', release)
  }
}
