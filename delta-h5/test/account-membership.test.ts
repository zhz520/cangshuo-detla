import { describe, expect, it } from 'vitest'
import type { Membership } from '../src/features/account/accountSummary'
import { membershipPresentation } from '../src/features/account/membershipPresentation'

const membership:Membership = {
  enabled:true, tier:{ name:'测试等级', rank:3, minSpend:'100.00',discountRate:'0.985' },
  nextTier:{name:'下一测试等级',minSpend:'200.00'}, nextThreshold:'200.00',netSpend:'145.00',
}

describe('account membership summary uses service data', () => {
  it('shows discount and relative progress within the current spending interval', () => {
    expect(membershipPresentation(membership)).toMatchObject({
      tone:3,discount:'9.85 折',progress:45,remaining:'55.00',
    })
  })
  it('handles all visual tiers, including rank 6 and above, independently of the name', () => {
    expect([undefined,0,1,2,3,4,5,6,7,8,12].map(rank=>
      membershipPresentation({...membership,tier:{...membership.tier!,rank}})?.tone,
    )).toEqual([1,1,1,2,3,4,5,6,7,8,8])
  })
  it('clamps refunds and threshold overshoot without changing the assigned tier', () => {
    expect(membershipPresentation({...membership,netSpend:'-4'})).toMatchObject({tone:3,progress:0})
    expect(membershipPresentation({...membership,netSpend:'240'})).toMatchObject({tone:3,progress:100,remaining:'0.00'})
  })
  it('does not invent a tier, discount or progress for absent data', () => {
    expect(membershipPresentation({...membership,enabled:false})).toBeUndefined()
    expect(membershipPresentation({enabled:true,tier:null})).toBeUndefined()
    expect(membershipPresentation({...membership,nextTier:null})?.progress).toBeUndefined()
    expect(membershipPresentation({...membership,nextThreshold:'100'})?.progress).toBeUndefined()
    expect(membershipPresentation({...membership,netSpend:''})?.remaining).toBeUndefined()
    expect(membershipPresentation({...membership,tier:{name:'测试等级',discountRate:'-1'}})?.discount).toBeUndefined()
  })
})
