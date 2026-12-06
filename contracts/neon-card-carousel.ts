// Preserved from https://stringers.io/motion/code/expo/3d-neon-card-carousel.tsx
// Constants: STEP_DUR=1.375 (4*1.375=5.5s seamless loop), hold=0.3
// Auto spring: springS(w=10.5, z=0.6) + cubic residual tail
// Free spring: a = -130 * (pos - target) - 13.5 * vel (4 substeps/frame)
// Card geometry: cardScale(ad, press), cardYaw(d, v), pressBumpAt(x), spread sparks k=22

export type CarouselCardItem = {
  id: string
  label: string
  caption?: string
  valueText: string
  extraText?: string
  tier?: string
  effectPreset?: string
  badgeText?: string
  subtitle?: string
  scopeAttr?: string
}

export const NEON_STEP_DUR = 1.375
export const NEON_HOLD_FRAC = 0.3
export const NEON_SPRING_W = 10.5
export const NEON_SPRING_Z = 0.6
export const NEON_FREE_K = 130
export const NEON_FREE_C = 13.5

export function neonSpringS(T: number): number {
  const w = NEON_SPRING_W
  const z = NEON_SPRING_Z
  const wd = w * Math.sqrt(1 - z * z)
  return 1 - Math.exp(-z * w * T) * (Math.cos(wd * T) + ((z * w) / wd) * Math.sin(wd * T))
}

export function neonEaseStep(x: number): number {
  if (x <= NEON_HOLD_FRAC) return 0
  if (x >= 1) return 1
  const y = (x - NEON_HOLD_FRAC) / (1 - NEON_HOLD_FRAC)
  const dur = NEON_STEP_DUR * (1 - NEON_HOLD_FRAC)
  return neonSpringS(y * dur) + (1 - neonSpringS(dur)) * y * y * y
}

export function stepNeonFreeSpring(pos: number, vel: number, target: number, dt: number): { pos: number; vel: number } {
  const clamped = Math.min(Math.max(dt, 1 / 240), 1 / 20)
  const h = clamped / 4
  let p = pos
  let v = vel
  for (let k = 0; k < 4; k++) {
    const a = -NEON_FREE_K * (p - target) - NEON_FREE_C * v
    v += a * h
    p += v * h
  }
  return { pos: p, vel: v }
}

export function wrapCarouselDist(index: number, pos: number, count: number): number {
  if (count <= 0) return 0
  let d = index - pos
  d -= count * Math.round(d / count)
  return d
}

export function neonPressBump(elapsedSec: number): number {
  if (elapsedSec < 0 || elapsedSec > 0.9) return 0
  if (elapsedSec < 0.09) return elapsedSec / 0.09
  const y = elapsedSec - 0.09
  return Math.exp(-7 * y) * Math.cos(16 * y)
}

export function neonCardScale(ad: number, press: number): number {
  const inner = Math.min(ad, 1)
  const outer = Math.max(ad - 1, 0)
  return 1 - 0.3 * inner - 0.1 * outer + (ad < 0.5 ? 0.05 * press * (1 - ad * 2) : 0)
}

export function neonCardYaw(d: number, vel: number): number {
  const ad = Math.abs(d)
  return Math.max(-78, Math.min(78, d * 64)) + vel * 4.5 * Math.max(0, 1 - ad * 0.6)
}

export function neonSparkOffsets(elapsedSec: number, count = 22) {
  if (elapsedSec < 0 || elapsedSec >= 0.9) return []
  const p = elapsedSec / 0.9
  const out: { x: number; y: number; r: number; opacity: number }[] = []
  for (let k = 0; k < count; k++) {
    const a = k * 2.399963 + 0.4
    const speed = 60 + 70 * (0.5 + 0.5 * Math.sin(k * 12.9898))
    const dist = speed * (1 - Math.pow(1 - p, 3))
    out.push({
      x: Math.cos(a) * dist * 1.25,
      y: Math.sin(a) * dist * 0.8 + 60 * p * p,
      r: 2.6 * (1 - p) + 0.6,
      opacity: Math.max(0, (1 - p) * 0.95),
    })
  }
  return out
}
