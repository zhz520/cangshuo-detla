import { describe, expect, it } from 'vitest'
import {
  buildStarMotes,
  roundedStarPath,
  SPRING_POP_LIFT,
  SPRING_POP_SCALE,
  SPRING_POP_TILT,
  starPopFrames,
  starRippleFrames,
} from '../../../contracts/star-rating-pop'
import { posterBurstWave, POSTER_LOOP_SEC, POSTER_TILT_RAD, samplePosterSpring, POSTER_BTN_IN_SPRING } from '../../../contracts/living-posters'
import { NEON_STEP_DUR, neonCardScale, neonEaseStep, neonSparkOffsets, stepNeonFreeSpring } from '../../../contracts/neon-card-carousel'
import { CARD_PRESS_SCALE, cardExpandFrames, CLOSE_SPRING, OPEN_SPRING, PRESS_SPRING } from '../../../contracts/card-expand'
import { PLANE_CX, PLANE_CY, PLANE_EX, PLANE_EY, PLANE_FLIGHT_MS, PLANE_TRAIL_DOTS, planeFlightKeyframes, planePoseAt } from '../../../contracts/paper-plane-flight'
import { buildHeartParticles, HEART_PARTICLE_COUNT, heartPopScaleAt, pillSquishAt, sampleHeartParticle } from '../../../contracts/heart-burst'
import { GOO_COLOR_MATRIX, GOO_THRESH_GAIN, gooLiquidStretch, sampleGooSpring, GOO_EXPAND_LEAD } from '../../../contracts/gooey-search'
import { DRIP_BACK_C1, dripCancelRetract, dripDropY, dripNeckPath, dripPillJelly } from '../../../contracts/island-drip-refresh'

describe('motion-pack 1.46.0 contracts', () => {
  it('preserves exact star rating springs and deterministic star/mote geometry', () => {
    expect(SPRING_POP_SCALE.stiffness).toBeCloseTo(Math.pow((2 * Math.PI) / 0.38, 2), 4)
    expect(SPRING_POP_TILT.damping).toBeCloseTo((4 * Math.PI * (1 - 0.6)) / 0.42, 4)
    expect(SPRING_POP_LIFT.mass).toBe(1)
    expect(roundedStarPath(47)).toMatch(/^M .* Z$/)
    expect(starPopFrames(4).keyframes.length).toBeGreaterThan(20)
    expect(starRippleFrames().keyframes.length).toBeGreaterThan(15)
    expect(buildStarMotes().length).toBe(24)
  })

  it('preserves living posters and 3d neon card carousel physics', () => {
    expect(POSTER_LOOP_SEC).toBe(5.5)
    expect(POSTER_TILT_RAD).toBe(-0.165)
    expect(samplePosterSpring(POSTER_BTN_IN_SPRING, 0, 1).at(-1)).toBe(1)
    expect(posterBurstWave(0, 0.2)).toBeGreaterThan(0)
    expect(NEON_STEP_DUR).toBe(1.375)
    expect(neonEaseStep(0.3)).toBe(0)
    expect(neonEaseStep(1)).toBe(1)
    expect(neonCardScale(0, 0)).toBe(1)
    const stepped = stepNeonFreeSpring(0.4, 1.2, 1, 1 / 60)
    expect(Number.isFinite(stepped.pos)).toBe(true)
    expect(neonSparkOffsets(0.3).length).toBe(22)
  })

  it('preserves shared-element card expand springs and keyframes', () => {
    expect(OPEN_SPRING).toEqual({ mass: 1, stiffness: 223.8, damping: 25.13 })
    expect(CLOSE_SPRING).toEqual({ mass: 1, stiffness: 273.4, damping: 28.44 })
    expect(PRESS_SPRING).toEqual({ mass: 1, stiffness: 815.7, damping: 45.7 })
    expect(CARD_PRESS_SCALE).toBe(0.972)
    const frames = cardExpandFrames(
      { left: 10, top: 20, width: 100, height: 100, radius: '12px' },
      { left: 0, top: 0, width: 320, height: 240, radius: '20px' },
      'open',
    )
    expect(frames.length).toBeGreaterThan(10)
    expect(frames.at(-1)).toMatchObject({ left: '0.00px', top: '0.00px', width: '320.00px', borderRadius: '20px' })
  })

  it('preserves paper plane flight path, heart burst PRNG, gooey search, and drip refresh', () => {
    expect([PLANE_CX, PLANE_CY, PLANE_EX, PLANE_EY, PLANE_FLIGHT_MS]).toEqual([40, -46, 52, -158, 720])
    expect(PLANE_TRAIL_DOTS.length).toBeGreaterThan(10)
    expect(planePoseAt(1)).toMatchObject({ x: 52, y: -158, fade: 0 })
    expect(planeFlightKeyframes(20).length).toBe(21)

    const p1 = buildHeartParticles(123456)
    const p2 = buildHeartParticles(123456)
    expect(p1).toHaveLength(HEART_PARTICLE_COUNT)
    expect(p1).toEqual(p2)
    expect(sampleHeartParticle(p1[0], 0.2)).not.toBeNull()
    expect(heartPopScaleAt(0.1, true)).toBeGreaterThan(1)
    expect(pillSquishAt(0.05)).toBeLessThan(1.01)

    expect(GOO_THRESH_GAIN).toBe(34)
    expect(GOO_COLOR_MATRIX).toContain('34 -16.5')
    expect(sampleGooSpring(GOO_EXPAND_LEAD, 0, 1).at(-1)).toBe(1)
    expect(gooLiquidStretch(320, 44, 8, 0.7, 0.2).thin).toBeGreaterThan(0)

    expect(DRIP_BACK_C1).toBe(1.9)
    expect(dripDropY(0.1, 80, 60, 18, false, 0)).toBeGreaterThan(60)
    expect(dripCancelRetract(0.5, 0.45)).toBe(0)
    expect(dripPillJelly(0.8, 0.1).sx).toBeLessThan(1.1)
    expect(dripNeckPath(80, 32, 58, 12, 0.8)).toContain('Q ')
  })
})
