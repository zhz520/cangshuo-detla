// Preserved from https://stringers.io/motion/code/expo/gooey-search-bar.tsx
// SwiftUI .spring(response, dampingFraction) -> k = (2*PI/r)^2, c = 4*PI*d/r, m = 1
//   Expand:   sR (0.46, 0.70), tL (0.68, 0.74), fieldDelay=160ms, fieldDur=340ms EASE_OUT
//   Collapse: tL (0.44, 0.72), sR (0.66, 0.72), fieldDur=140ms EASE_OUT
// Easings: EASE_OUT cubic-bezier(0,0,0.58,1), EASE_IN_OUT cubic-bezier(0.42,0,0.58,1)
// Metaball threshold: THRESH_GAIN = 34 (alpha' = 34*alpha - 16.5)

export const GOO_THRESH_GAIN = 34
export const GOO_COLOR_MATRIX = `1 0 0 0 0  0 1 0 0 0  0 0 1 0 0  0 0 0 ${GOO_THRESH_GAIN} ${-GOO_THRESH_GAIN / 2 + 0.5}`
export const GOO_EASE_OUT = 'cubic-bezier(0, 0, 0.58, 1)'
export const GOO_EASE_IN_OUT = 'cubic-bezier(0.42, 0, 0.58, 1)'
export const GOO_FIELD_DELAY_MS = 160
export const GOO_FIELD_IN_MS = 340
export const GOO_FIELD_OUT_MS = 140

export type GooSpringSpec = { mass: number; stiffness: number; damping: number }

export const gooSpring = (response: number, dampingFraction: number): GooSpringSpec => ({
  mass: 1,
  stiffness: Math.pow((2 * Math.PI) / response, 2),
  damping: (4 * Math.PI * dampingFraction) / response,
})

export const GOO_EXPAND_LEAD = gooSpring(0.46, 0.7)
export const GOO_EXPAND_TRAIL = gooSpring(0.68, 0.74)
export const GOO_COLLAPSE_LEAD = gooSpring(0.44, 0.72)
export const GOO_COLLAPSE_TRAIL = gooSpring(0.66, 0.72)

export function sampleGooSpring(spec: GooSpringSpec, from: number, to: number, seconds = 0.7, steps = 42): number[] {
  const dt = seconds / steps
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

export function gooLiquidStretch(width: number, height: number, gap: number, sR: number, tL: number) {
  const clampedSR = Math.min(Math.max(sR, 0), 1)
  const clampedTL = Math.min(Math.max(tL, 0), 1)
  const searchRight = height + (width - height * 2 - gap) * clampedSR
  const actionLeft = Math.min(height + gap + (width - height * 2 - gap) * clampedTL, width - height * 0.72)
  const pull = Math.min(Math.abs(sR - tL), 1)
  const transit = Math.sin(Math.PI * Math.min(Math.max((sR + tL) / 2, 0), 1))
  const thin = 3.2 * pull + 1.2 * transit
  const beadR = Math.max(0, 11 * transit)
  const beadX = (searchRight + actionLeft) / 2
  return { searchRight, actionLeft, pull, transit, thin, beadR, beadX }
}
