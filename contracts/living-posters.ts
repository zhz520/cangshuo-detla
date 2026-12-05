// Preserved from https://stringers.io/motion/code/expo/living-posters-carousel.tsx
// Constants: K_LOOP=5.5, K_CYCLE=22.0, K_ROW_CYCLE=600.0, DIR_X=0.4104, DIR_Y=0.9119, tilt=-0.165 rad
// Springs: spring(response, damping) -> w=2*PI/r, k=w*w, c=2*d*w, m=1
//   TITLE/SUB (0.8, 0.85) delays 100/180ms, BTN_IN (0.55, 0.75) delay 260ms,
//   PRESS_DOWN (0.22, 0.7), PRESS_UP (0.3, 0.45), POP_UP (0.3, 0.45) -> (0.4, 0.6) at 180ms

export const POSTER_LOOP_SEC = 5.5
export const POSTER_CYCLE_SEC = 22.0
export const POSTER_ROW_CYCLE = 600.0
export const POSTER_DIR_X = 0.4104
export const POSTER_DIR_Y = 0.9119
export const POSTER_TILT_RAD = -0.165
export const POSTER_PITCH_X = 150.0
export const POSTER_PITCH_Y = 196.0
export const POSTER_BURST_SEC = 1.6
export const POSTER_BURST_SPEED = 780.0
export const POSTER_VEL_DECAY = 2.6
export const POSTER_TOUCH_SMOOTH = 9.0

export type PosterSpringSpec = {
  mass: number
  stiffness: number
  damping: number
}

export const posterSpring = (response: number, dampingFraction: number): PosterSpringSpec => {
  const w = (2 * Math.PI) / response
  return { mass: 1, stiffness: w * w, damping: 2 * dampingFraction * w }
}

export const POSTER_TITLE_SPRING = posterSpring(0.8, 0.85)
export const POSTER_SUB_SPRING = posterSpring(0.8, 0.85)
export const POSTER_BTN_IN_SPRING = posterSpring(0.55, 0.75)
export const POSTER_PRESS_DOWN_SPRING = posterSpring(0.22, 0.7)
export const POSTER_PRESS_UP_SPRING = posterSpring(0.3, 0.45)
export const POSTER_POP_SETTLE_SPRING = posterSpring(0.4, 0.6)

export function samplePosterSpring(spec: PosterSpringSpec, from: number, to: number, sec = 0.72, steps = 36): number[] {
  const dt = sec / steps
  let x = from
  let v = 0
  const out = [x]
  for (let i = 1; i < steps; i++) {
    const h = dt / 4
    for (let s = 0; s < 4; s++) {
      const a = (-spec.stiffness * (x - to) - spec.damping * v) / spec.mass
      v += a * h
      x += v * h
    }
    out.push(x)
  }
  out.push(to)
  return out
}

export function posterBurstWave(distancePx: number, elapsedSec: number): number {
  if (elapsedSec < 0 || elapsedSec >= POSTER_BURST_SEC) return 0
  const z = (distancePx - elapsedSec * POSTER_BURST_SPEED) / 110.0
  return Math.exp(-z * z) * (1 - elapsedSec / POSTER_BURST_SEC)
}
