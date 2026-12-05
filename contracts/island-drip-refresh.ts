// Preserved from https://stringers.io/motion/code/expo/dynamic-island-drip-refresh.tsx
// Release physics: d=8.5, w=17.0 oscillation -> REST; RISE_DUR=0.5s with back-inOut c1=1.9 (c3=c1+1)
// Cancel retract: p * exp(-11 * dt) * cos(9 * dt) over 0.45s
// Pill jelly: exp(-7 * s) * cos(21 * s) + merge resonance exp(-6.2 * dt) * sin(19 * dt)
// Content settle: hold + (78 * pS - hold) * exp(-9 * s) * (cos(13 * s) + (9/13) * sin(13 * s))

export const DRIP_REST_OFFSET = 46
export const DRIP_REST_RADIUS = 16
export const DRIP_RISE_DUR_SEC = 0.5
export const DRIP_BACK_C1 = 1.9
export const DRIP_BACK_C3 = DRIP_BACK_C1 + 1
export const DRIP_SPRING_D = 8.5
export const DRIP_SPRING_W = 17.0
export const DRIP_RETRACT_DUR_SEC = 0.45

const clamp01 = (x: number) => Math.min(1, Math.max(0, x))
const smooth = (a: number, b: number, x: number) => {
  const t = clamp01((x - a) / (b - a))
  return t * t * (3 - 2 * t)
}

export function dripDropY(elapsedSec: number, hangY: number, restY: number, pillCenterY: number, merging: boolean, mergeElapsedSec: number): number {
  if (!merging) {
    const env = Math.exp(-DRIP_SPRING_D * elapsedSec) * (Math.cos(DRIP_SPRING_W * elapsedSec) + (DRIP_SPRING_D / DRIP_SPRING_W) * Math.sin(DRIP_SPRING_W * elapsedSec))
    return restY + (hangY - restY) * env
  }
  const u = clamp01(mergeElapsedSec / DRIP_RISE_DUR_SEC)
  const back = DRIP_BACK_C3 * u * u * u - DRIP_BACK_C1 * u * u
  return restY + (pillCenterY - restY) * back
}

export function dripCancelRetract(fromPull: number, dtSec: number): number {
  if (dtSec >= DRIP_RETRACT_DUR_SEC) return 0
  return Math.max(0, fromPull * Math.exp(-11 * dtSec) * Math.cos(9 * dtSec))
}

export function dripContentSettle(startPull: number, elapsedSec: number, merging: boolean, mergeElapsedSec: number): number {
  const hold = 26
  const dec = Math.exp(-9 * elapsedSec) * (Math.cos(13 * elapsedSec) + (9 / 13) * Math.sin(13 * elapsedSec))
  let off = hold + (78 * startPull - hold) * dec
  if (merging) {
    const closeT = clamp01(mergeElapsedSec / 0.55)
    off *= 1 - (1 - Math.pow(1 - closeT, 3))
  }
  return Math.max(0, off)
}

export function dripPillJelly(startPull: number, elapsedSec: number, mergeDtSec = -1) {
  const rel = startPull * Math.exp(-7 * elapsedSec) * Math.cos(21 * elapsedSec)
  let sx = 1 - 0.035 * rel
  let sy = 1 + 0.03 * rel
  if (mergeDtSec > 0) {
    const e = Math.exp(-6.2 * mergeDtSec)
    sx += 0.085 * e * Math.sin(19 * mergeDtSec)
    sy += 0.11 * e * Math.sin(19 * mergeDtSec + 0.9) * smooth(0, 0.05, mergeDtSec)
  }
  return { sx, sy }
}

/** Smooth SVG metaball neck joining bottom of island pill (y=pillBot, half-width=neckW) to droplet circle. */
export function dripNeckPath(cx: number, pillBot: number, dropY: number, dropRx: number, pull: number): string {
  const gap = dropY - pillBot
  if (gap <= 1 || pull <= 0.02) return ''
  const pinch = Math.max(2.2, dropRx * (1 - 0.55 * clamp01(pull)))
  const topW = Math.min(24, dropRx * 1.35)
  const midY = pillBot + gap * 0.52
  return [
    `M ${(cx - topW).toFixed(1)} ${pillBot.toFixed(1)}`,
    `Q ${(cx - pinch * 0.72).toFixed(1)} ${midY.toFixed(1)} ${(cx - dropRx * 0.85).toFixed(1)} ${dropY.toFixed(1)}`,
    `L ${(cx + dropRx * 0.85).toFixed(1)} ${dropY.toFixed(1)}`,
    `Q ${(cx + pinch * 0.72).toFixed(1)} ${midY.toFixed(1)} ${(cx + topW).toFixed(1)} ${pillBot.toFixed(1)} Z`,
  ].join(' ')
}
