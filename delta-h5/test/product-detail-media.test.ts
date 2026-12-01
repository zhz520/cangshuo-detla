import { describe, expect, it } from 'vitest'
import { detailMediaPresentation, parseDetailMedia } from '../src/features/catalog/detailMedia'

const custom = { mode: 'custom', ratio: '3:4', maxHeight: 192, fit: 'contain', align: 'bottom', radius: 14 }
const encode = JSON.stringify

describe('product detail media', () => {
  it('uses a valid override, then the tenant default, then 16:9 cover', () => {
    expect(detailMediaPresentation(null, encode({ mode: 'contain' })).mode).toBe('contain')
    expect(detailMediaPresentation(encode({ mode: 'original' }), encode({ mode: 'fill' })).mode).toBe('original')
    expect(detailMediaPresentation('invalid', 'invalid')).toEqual({ mode: 'cover', style: { '--detail-media-fit': 'cover' } })
  })

  it('creates style declarations from enum lookups and bounded integers only', () => {
    expect(detailMediaPresentation(encode(custom), null).style).toEqual({
      '--detail-media-fit': 'contain', '--detail-media-align': 'center bottom', '--detail-media-ratio': '3 / 4',
      '--detail-media-height': 'auto', '--detail-media-max-height': '192px', '--detail-media-radius': '14px'
    })
    const fixed = { ...custom, ratio: undefined, height: 128, maxHeight: undefined }
    expect(detailMediaPresentation(null, encode(fixed)).style['--detail-media-height']).toBe('128px')
    for (const invalid of [
      { mode: 'cover', style: 'background:url(x)' }, { ...custom, width: 10 }, { ...custom, height: 160 },
      { ...custom, ratio: '__proto__' }, { ...custom, ratio: 'calc(1)' }, { ...custom, maxHeight: '192' },
      { ...custom, radius: 14.5 }, { ...custom, radius: -1 }, { ...custom, align: '57% 20%' },
      { ...fixed, maxHeight: 100 }, { ...fixed, height: 999 }, { ...custom, fit: 'unset' }
    ]) expect(parseDetailMedia(encode(invalid))).toBeUndefined()
  })

  it('allows scale-down only as a custom fit and ignores invalid overrides', () => {
    const scaleDown = { ...custom, fit: 'scale-down' }
    expect(detailMediaPresentation(null, encode(scaleDown)).style['--detail-media-fit']).toBe('scale-down')
    expect(parseDetailMedia(encode({ mode: 'scale-down' }))).toBeUndefined()
    expect(detailMediaPresentation(encode({ ...scaleDown, align: 'initial' }), encode({ mode: 'original' })).mode).toBe('original')
  })
})
