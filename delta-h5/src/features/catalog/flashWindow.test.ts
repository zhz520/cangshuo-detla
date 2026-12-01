import {describe, expect, it} from 'vitest'
import {flashWindowState, nextFlashBoundary} from './flashWindow'

const sale = {startsAtMs: 10_000, endsAtMs: 20_000, remainingStock: 2}
describe('flash-sale presentation window',()=>{
  it('uses an inclusive start, exclusive end and no extra second',()=>{
    expect([-1,0,9_999,10_000,11_000].map(delta=>flashWindowState(sale,10_000+delta)))
      .toEqual(['UPCOMING','LIVE','LIVE','ENDED','ENDED'])
    expect(flashWindowState({...sale,remainingStock:0},10_000)).toBe('SOLD_OUT')
    expect(flashWindowState({...sale,remainingStock:0},20_000)).toBe('ENDED')
  })

  it('uses one boundary for adjacent windows and progresses without zero-delay repeats',()=>{
    const windows=[sale,{...sale,startsAtMs:20_000,endsAtMs:25_000}]
    expect(nextFlashBoundary(windows,9_999)).toBe(10_000)
    expect(nextFlashBoundary(windows,10_000)).toBe(20_000)
    expect(nextFlashBoundary(windows,20_000)).toBe(25_000)
    expect(nextFlashBoundary(windows,25_000)).toBeUndefined()
  })
})
