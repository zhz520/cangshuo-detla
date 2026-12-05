// Preserved from https://stringers.io/motion/code/expo/heart-particle-spray-burst.tsx
// PRNG constants: 64-bit SplitMix/xorshift pair C_HI=0x9e3779b9, C_LO=0x7f4a7c15
// Particles: 26 (18 hearts + 8 dots), drag=3.3, spray angle [-0.95..0.95] + jitter [-0.2..0.2]
// Heart pop: 1 + 0.42 * exp(-dt * 6.5) * sin(dt * 17)
// Pill squish: 1 - 0.07 * exp(-dt * 9) * cos(dt * 16)
// Ring ripple: 0.55s cubic ease-out

export const HEART_PARTICLE_COUNT = 26
export const HEART_DOT_START = 18
export const HEART_DRAG = 3.3
export const HEART_RING_DURATION_SEC = 0.55
export const HEART_BURST_MAX_SEC = 2.2

const C_HI = 0x9e3779b9
const C_LO = 0x7f4a7c15
const TWO32 = 4294967296

export function seedBurstRng(seed: number): [number, number] {
  const a = seed >>> 0
  const ah = a >>> 16
  const al = a & 0xffff
  const bh = C_LO >>> 16
  const bl = C_LO & 0xffff
  const ll = al * bl
  const mid = al * bh + ah * bl
  const loFull = ll + (mid % 65536) * 65536
  const lo = loFull % TWO32
  const carry = Math.floor(loFull / TWO32)
  const hiFromLo = (ah * bh) + Math.floor(mid / 65536) + carry
  const hi = (hiFromLo + (Math.imul(a, C_HI) >>> 0)) % TWO32
  return [hi, lo]
}

export function nextBurstRand(g: [number, number]): number {
  let hi = g[0] >>> 0
  let lo = g[1] >>> 0
  hi ^= ((hi << 13) | (lo >>> 19)) >>> 0
  lo ^= (lo << 13) >>> 0
  lo ^= (hi << 25) | (lo >>> 7)
  hi ^= hi >>> 7
  const nlo = (lo ^ (lo >>> 15) ^ ((hi & 0x7fff) << 17)) >>> 0
  const nhi = (hi ^ (hi >>> 15)) >>> 0
  g[0] = nhi
  g[1] = nlo
  return (((nhi ^ nlo) >>> 0) / TWO32)
}

export function burstRange(g: [number, number], lo: number, hi: number): number {
  return lo + (hi - lo) * nextBurstRand(g)
}

export type HeartBurstParticle = {
  isDot: boolean
  ang: number
  speed: number
  delay: number
  life: number
  base: number
  rot0: number
  wobF: number
  wobP: number
  swayA: number
  tint: number
  grav: number
}

export function buildHeartParticles(seed: number, scaleFactor = 0.24): HeartBurstParticle[] {
  const g = seedBurstRng(seed)
  const list: HeartBurstParticle[] = []
  for (let i = 0; i < HEART_PARTICLE_COUNT; i++) {
    const isDot = i >= HEART_DOT_START
    list.push({
      isDot,
      ang: burstRange(g, -0.95, 0.95) + burstRange(g, -0.2, 0.2),
      speed: (isDot ? burstRange(g, 150, 365) : burstRange(g, 135, 335)) * scaleFactor,
      delay: burstRange(g, 0, 0.09),
      life: isDot ? burstRange(g, 0.9, 1.7) : burstRange(g, 1.25, 2.15),
      base: (isDot ? burstRange(g, 0.9, 1.6) : burstRange(g, 3.2, 7.6)) * scaleFactor,
      rot0: burstRange(g, -0.45, 0.45),
      wobF: burstRange(g, 2.0, 4.5),
      wobP: burstRange(g, 0, 6.28),
      swayA: burstRange(g, 2, 7) * scaleFactor,
      tint: nextBurstRand(g),
      grav: burstRange(g, 10, 34) * scaleFactor,
    })
  }
  return list
}

export function sampleHeartParticle(p: HeartBurstParticle, ageSec: number) {
  const a = ageSec - p.delay
  if (a <= 0 || a >= p.life) return null
  const e = 1 - Math.exp(-HEART_DRAG * a)
  const vx = Math.sin(p.ang) * p.speed
  const vy = -Math.cos(p.ang) * p.speed
  const smooth = Math.min(1, Math.max(0, a / 0.8))
  const s = smooth * smooth * (3 - 2 * smooth)
  const x = (vx / HEART_DRAG) * e + Math.sin(a * p.wobF + p.wobP) * p.swayA * s
  const y = (vy / HEART_DRAG) * e + p.grav * (a / HEART_DRAG - e / (HEART_DRAG * HEART_DRAG)) * HEART_DRAG - 6 * 0.24 * a
  const ratio = a / p.life
  const growU = Math.min(1, a / 0.1)
  const grow = 1 - Math.pow(1 - growU, 3)
  const shrink = p.isDot ? 1 - 0.6 * ratio : Math.max(0.12, Math.pow(1 - ratio, 1.15))
  const r = Math.max(0.6, p.base * grow * shrink)
  const opacity = Math.min(1, (1 - ratio) * 3.2) * (p.isDot ? 0.85 : 1)
  const rot = p.rot0 + Math.sin(a * p.wobF * 0.8 + p.wobP) * 0.22
  return { x, y, r, opacity, rot, isDot: p.isDot }
}

export function heartPopScaleAt(dtSec: number, liked: boolean): number {
  if (dtSec < 0) return 1
  return liked
    ? 1 + 0.42 * Math.exp(-dtSec * 6.5) * Math.sin(dtSec * 17)
    : 1 - 0.12 * Math.exp(-dtSec * 10) * Math.sin(dtSec * 14 + 0.6)
}

export function pillSquishAt(dtSec: number): number {
  if (dtSec < 0) return 1
  return 1 - 0.07 * Math.exp(-dtSec * 9) * Math.cos(dtSec * 16)
}
