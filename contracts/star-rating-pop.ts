// Preserved from https://stringers.io/motion/code/expo/spring-star-rating-micro-pop.tsx
// Springs: spring(duration, bounce) -> mass=1, k=(2*PI/d)^2, c=4*PI*(1-b)/d
//   POP_SCALE (0.38, 0.58), POP_TILT (0.42, 0.6), POP_LIFT (0.36, 0.45), RIPPLE (0.36, 0.5), PRESS (0.3, 0.5)
// Timings: DIP 70ms quad-inOut, SNAP 150ms cubic-out, FILL 160ms/300ms, SMOOTH 420ms cubic-bezier(0.22,0.61,0.36,1), SMOOTH_OUT 260ms cubic-bezier(0.4,0,0.6,1)

export type StarSpringSpec = {
  mass: number
  stiffness: number
  damping: number
}

export const starSpring = (duration: number, bounce: number): StarSpringSpec => ({
  mass: 1,
  stiffness: Math.pow((2 * Math.PI) / duration, 2),
  damping: (4 * Math.PI * (1 - bounce)) / duration,
})

export const SPRING_POP_SCALE = starSpring(0.38, 0.58)
export const SPRING_POP_TILT = starSpring(0.42, 0.6)
export const SPRING_POP_LIFT = starSpring(0.36, 0.45)
export const SPRING_RIPPLE = starSpring(0.36, 0.5)
export const SPRING_PRESS = starSpring(0.3, 0.5)

export const STAR_SMOOTH = { duration: 420, easing: 'cubic-bezier(0.22, 0.61, 0.36, 1)' } as const
export const STAR_SMOOTH_OUT = { duration: 260, easing: 'cubic-bezier(0.4, 0, 0.6, 1)' } as const
export const STAR_DIP_MS = 70
export const STAR_SNAP_MS = 150
export const STAR_RIPPLE_UP_MS = 130
export const STAR_FILL_IN_MS = 160
export const STAR_FILL_OUT_MS = 300

function integrateStarSpring(spec: StarSpringSpec, from: number, to: number, seconds: number, frames: number): number[] {
  const { mass, stiffness, damping } = spec
  const dt = seconds / frames
  let x = from
  let v = 0
  const out = [x]
  for (let i = 1; i < frames; i++) {
    const h = dt / 4
    for (let s = 0; s < 4; s++) {
      const a = (-stiffness * (x - to) - damping * v) / mass
      v += a * h
      x += v * h
    }
    out.push(x)
  }
  out.push(to)
  return out
}

export function starPopFrames(index: number): { duration: number; keyframes: Keyframe[] } {
  const isFinale = index === 4
  const tiltSign = index % 2 === 0 ? -1 : 1
  const dipScale = 0.78
  const peakScale = isFinale ? 1.42 : 1.3
  const dipTilt = 4 * tiltSign
  const peakTilt = -11 * tiltSign
  const dipLift = 1.5
  const peakLift = isFinale ? -7 : -5

  const settleSec = 0.68
  const totalMs = STAR_DIP_MS + STAR_SNAP_MS + settleSec * 1000
  const settleSteps = 42
  const sCurve = integrateStarSpring(SPRING_POP_SCALE, peakScale, 1, settleSec, settleSteps)
  const tCurve = integrateStarSpring(SPRING_POP_TILT, peakTilt, 0, settleSec, settleSteps)
  const lCurve = integrateStarSpring(SPRING_POP_LIFT, peakLift, 0, settleSec, settleSteps)

  const frames: Keyframe[] = [
    { offset: 0, transform: 'translateY(0px) rotate(0deg) scale(1)' },
    { offset: STAR_DIP_MS / totalMs, transform: `translateY(${dipLift}px) rotate(${dipTilt}deg) scale(${dipScale})` },
    { offset: (STAR_DIP_MS + STAR_SNAP_MS) / totalMs, transform: `translateY(${peakLift}px) rotate(${peakTilt}deg) scale(${peakScale})` },
  ]
  const startOff = (STAR_DIP_MS + STAR_SNAP_MS) / totalMs
  for (let i = 1; i <= settleSteps; i++) {
    const off = startOff + (1 - startOff) * (i / settleSteps)
    frames.push({
      offset: Math.min(1, off),
      transform: `translateY(${lCurve[i].toFixed(2)}px) rotate(${tCurve[i].toFixed(2)}deg) scale(${sCurve[i].toFixed(4)})`,
    })
  }
  return { duration: Math.round(totalMs), keyframes: frames }
}

export function starRippleFrames(): { duration: number; keyframes: Keyframe[] } {
  const settleSec = 0.56
  const totalMs = STAR_RIPPLE_UP_MS + settleSec * 1000
  const steps = 34
  const sCurve = integrateStarSpring(SPRING_RIPPLE, 1.09, 1, settleSec, steps)
  const lCurve = integrateStarSpring(SPRING_RIPPLE, -3.5, 0, settleSec, steps)
  const frames: Keyframe[] = [
    { offset: 0, transform: 'translateY(0px) scale(1)' },
    { offset: STAR_RIPPLE_UP_MS / totalMs, transform: 'translateY(-3.5px) scale(1.09)' },
  ]
  const startOff = STAR_RIPPLE_UP_MS / totalMs
  for (let i = 1; i <= steps; i++) {
    const off = startOff + (1 - startOff) * (i / steps)
    frames.push({
      offset: Math.min(1, off),
      transform: `translateY(${lCurve[i].toFixed(2)}px) scale(${sCurve[i].toFixed(4)})`,
    })
  }
  return { duration: Math.round(totalMs), keyframes: frames }
}

const f2 = (n: number) => n.toFixed(3)

function starPoints(size: number) {
  const cx = size / 2
  const cy = size / 2 + size * 0.045
  const outer = size * 0.5
  const inner = outer * 0.53
  const pts: { x: number; y: number }[] = []
  for (let i = 0; i < 10; i++) {
    const r = i % 2 === 0 ? outer : inner
    const a = -Math.PI / 2 + (i * Math.PI) / 5
    pts.push({ x: cx + Math.cos(a) * r, y: cy + Math.sin(a) * r })
  }
  return pts
}

/** Plump star SVG path with rounded tips and softened inner corners matching E34. */
export function roundedStarPath(size = 47, tipRadius = 0.085, innerRadius = 0.05): string {
  const pts = starPoints(size)
  const n = pts.length
  const start = { x: (pts[n - 1].x + pts[0].x) / 2, y: (pts[n - 1].y + pts[0].y) / 2 }
  let d = `M ${f2(start.x)} ${f2(start.y)}`
  for (let i = 0; i < n; i++) {
    const p = pts[i]
    const prev = pts[(i + n - 1) % n]
    const next = pts[(i + 1) % n]
    const r = (i % 2 === 0 ? tipRadius : innerRadius) * size
    let u1x = p.x - prev.x
    let u1y = p.y - prev.y
    let u2x = next.x - p.x
    let u2y = next.y - p.y
    const l1 = Math.hypot(u1x, u1y)
    const l2 = Math.hypot(u2x, u2y)
    u1x /= l1
    u1y /= l1
    u2x /= l2
    u2y /= l2
    const cosT = Math.max(-1, Math.min(1, -(u1x * u2x + u1y * u2y)))
    const theta = Math.acos(cosT)
    const dist = Math.min(r / Math.tan(theta / 2), Math.min(l1, l2) / 2)
    const t1 = { x: p.x - u1x * dist, y: p.y - u1y * dist }
    const t2 = { x: p.x + u2x * dist, y: p.y + u2y * dist }
    const sweep = u1x * u2y - u1y * u2x > 0 ? 1 : 0
    d += ` L ${f2(t1.x)} ${f2(t1.y)} A ${f2(r)} ${f2(r)} 0 0 ${sweep} ${f2(t2.x)} ${f2(t2.y)}`
  }
  return d + ' Z'
}

export type StarMote = {
  slot: number
  dy: number
  angle: number
  distance: number
  size: number
  life: number
  delay: number
  spin: number
  sparkle: boolean
  tone: number
}

export function buildStarMotes(): StarMote[] {
  let s = 0x5eed34
  const next = () => {
    s = (s + 0x6d2b79f5) | 0
    let t = Math.imul(s ^ (s >>> 15), 1 | s)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
  const range = (lo: number, hi: number) => lo + (hi - lo) * next()
  const list: StarMote[] = []
  const count = 18
  for (let i = 0; i < count; i++) {
    const base = (i / count) * 2 * Math.PI
    list.push({
      slot: 4,
      dy: 0,
      angle: base + range(-0.16, 0.16),
      distance: range(26, 66),
      size: range(2.2, 4.4),
      life: range(0.7, 1.15),
      delay: range(0, 0.06),
      spin: range(-2.4, 2.4),
      sparkle: i % 3 !== 2,
      tone: i % 3,
    })
  }
  for (let i = 0; i < 6; i++) {
    list.push({
      slot: range(0.3, 3.6),
      dy: range(-24, -12),
      angle: range(-2.0, -1.1),
      distance: range(8, 18),
      size: range(2.2, 3.6),
      life: range(0.6, 0.9),
      delay: 0.22 + i * 0.05,
      spin: range(-1.2, 1.2),
      sparkle: true,
      tone: i % 3,
    })
  }
  return list
}
