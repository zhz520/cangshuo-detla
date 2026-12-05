// Preserved from https://stringers.io/motion/code/expo/send-paper-plane-micro-flight.tsx
// Bézier path: CX=40, CY=-46, EX=52, EY=-158
// Easings: FLIGHT_EASE=cubic-bezier(0.32,0.04,0.24,1), EASE_OUT=cubic-bezier(0,0,0.58,1), EASE_IN_OUT=cubic-bezier(0.42,0,0.58,1)
// Springs: sp(response, dampingFraction) -> dock(0.4,0.64), charge(0.3,0.55), arrive(0.44,0.7), sent(0.34,0.56)
// Timings: charge 170ms, flight 720ms, bubble stagger 70ms, sent check delay 250ms

export const PLANE_CX = 40
export const PLANE_CY = -46
export const PLANE_EX = 52
export const PLANE_EY = -158
export const PLANE_FLIGHT_MS = 720
export const PLANE_CHARGE_MS = 170
export const PLANE_SENT_DELAY_MS = 250
export const PLANE_EASE_FLIGHT = 'cubic-bezier(0.32, 0.04, 0.24, 1)'
export const PLANE_EASE_OUT = 'cubic-bezier(0, 0, 0.58, 1)'
export const PLANE_EASE_IN_OUT = 'cubic-bezier(0.42, 0, 0.58, 1)'

export const planeSpring = (response: number, dampingFraction: number) => ({
  mass: 1,
  stiffness: Math.pow((2 * Math.PI) / response, 2),
  damping: (4 * Math.PI * dampingFraction) / response,
})

export const PLANE_SPRING_DOCK = planeSpring(0.4, 0.64)
export const PLANE_SPRING_CHARGE = planeSpring(0.3, 0.55)
export const PLANE_SPRING_ARRIVE = planeSpring(0.44, 0.7)
export const PLANE_SPRING_SENT = planeSpring(0.34, 0.56)

export type TrailDot = { f: number; x: number; y: number; rot: number }

export const PLANE_TRAIL_DOTS: TrailDot[] = (() => {
  const N = 400
  const xs: number[] = []
  const ys: number[] = []
  const cum: number[] = []
  for (let i = 0; i <= N; i++) {
    const t = i / N
    const a = 2 * (1 - t) * t
    const b = t * t
    xs.push(a * PLANE_CX + b * PLANE_EX)
    ys.push(a * PLANE_CY + b * PLANE_EY)
    cum.push(i === 0 ? 0 : cum[i - 1] + Math.hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]))
  }
  const total = cum[N]
  const dots: TrailDot[] = []
  let i = 0
  for (let s = 0.75; s < total; s += 6.5) {
    while (i < N && cum[i] < s) i++
    const t = i / N
    const dx = 2 * (1 - t) * PLANE_CX + 2 * t * (PLANE_EX - PLANE_CX)
    const dy = 2 * (1 - t) * PLANE_CY + 2 * t * (PLANE_EY - PLANE_CY)
    dots.push({ f: s / total, x: xs[i], y: ys[i], rot: Math.atan2(dy, dx) })
  }
  return dots
})()

export function planePoseAt(progress: number) {
  const p = Math.min(Math.max(progress, 0), 1)
  const a = 2 * (1 - p) * p
  const b = p * p
  const x = a * PLANE_CX + b * PLANE_EX
  const y = a * PLANE_CY + b * PLANE_EY
  const dx = 2 * (1 - p) * PLANE_CX + 2 * p * (PLANE_EX - PLANE_CX)
  const dy = 2 * (1 - p) * PLANE_CY + 2 * p * (PLANE_EY - PLANE_CY)
  const turn = Math.atan2(dy, dx) + Math.PI / 4
  const lift = 1 + 0.2 * Math.sin(p * Math.PI) - 0.38 * p
  const fade = p <= 0.001 ? 0 : p < 0.6 ? 1 : Math.max(0, 1 - (p - 0.6) / 0.4)
  return { x, y, turn, lift, fade }
}

export function planeFlightKeyframes(steps = 36): Keyframe[] {
  const frames: Keyframe[] = []
  for (let i = 0; i <= steps; i++) {
    const pose = planePoseAt(i / steps)
    frames.push({
      offset: i / steps,
      opacity: pose.fade,
      transform: `translate3d(${pose.x.toFixed(2)}px, ${pose.y.toFixed(2)}px, 0) scale(${pose.lift.toFixed(3)}) rotate(${pose.turn.toFixed(3)}rad)`,
    })
  }
  return frames
}
