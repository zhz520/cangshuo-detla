import {afterEach,expect,it,vi} from 'vitest'
import {giftOptions,checkAmount,rewardIntent,rewardStatus,type RewardOptions} from './reward'
import {markReviewed,takeReviewNotice} from './reviewNotice'
const rule:RewardOptions={eligible:true,minAmount:1,maxAmount:18,balance:8,feePercent:5}
afterEach(()=>vi.unstubAllGlobals())
it('礼物按单笔限额筛选，但余额不足仍能给出充值指引',()=>{
  expect(giftOptions(rule).map(g=>g.value)).toEqual([6,18])
  expect(checkAmount('8',rule)).toBe('ok')
  expect(checkAmount('18',rule)).toBe('balance')
  for(const raw of ['','0.99','1e1','2.005','18.01','-1'])expect(checkAmount(raw,rule)).toBe('range')
  expect(rewardStatus('REVERSED')).toBe('已冲正退款')
})
it('同订单同凭据同请求体复用键；换留言、金额、账户、订单均不复用',async()=>{
  const cache=new Map<string,string>()
  vi.stubGlobal('location',{host:'test.local'})
  vi.stubGlobal('sessionStorage',{getItem:(k:string)=>cache.get(k),setItem:(k:string,v:string)=>cache.set(k,v)})
  const send=(token='test-customer-a',id='42',value='6',note='谢谢')=>rewardIntent(id,token,value,note)
  const a=await send()
  expect(await send(undefined,undefined,'6.00',' 谢谢 ')).toEqual(a)
  expect(a.requestId).toMatch(/^reward-[a-f0-9-]{36}$/)
  for(const attempt of [await send('test-customer-b'),await send(undefined,'43'),await send(undefined,undefined,'7'),await send(undefined,undefined,'6','另一个留言')])expect(attempt.requestId).not.toBe(a.requestId)
  expect(JSON.stringify([...cache])).not.toMatch(/test-customer|谢谢|另一个留言/)
})
it('评价成功回执只交给当前用户、订单且只读一次',()=>{
  markReviewed('42','a');expect(takeReviewNotice('42','b')).toBe(false)
  markReviewed('42','a');expect(takeReviewNotice('43','a')).toBe(false)
  markReviewed('42','a');expect(takeReviewNotice('42','a')).toBe(true);expect(takeReviewNotice('42','a')).toBe(false)
})
