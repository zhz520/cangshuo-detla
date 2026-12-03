import { afterEach,expect,it,vi } from 'vitest'
import { inQuantityRange,MAX_QUANTITY,purchaseNotice,quantityBounds,salesToShow,stageNotice,useStagedNotice } from './purchaseRules'

afterEach(()=>vi.useRealTimers())
it('uses the server display count, preserves zero and honors the switch',()=>{
  expect(salesToShow({displaySales:0,salesCount:22})).toBe(0)
  expect(salesToShow({showSales:true,displaySales:'120',salesCount:20})).toBe(120)
  expect(salesToShow({showSales:false,displaySales:120})).toBeUndefined()
  expect(salesToShow({showSales:0,salesCount:20})).toBeUndefined()
})
it('constrains quantity by policy and stock without inventing an available SKU',()=>{
  expect(quantityBounds()).toEqual({min:1,max:MAX_QUANTITY,limit:0})
  const bounds=quantityBounds({minOrderQuantity:2,maxOrderQuantity:5},3)
  expect(bounds).toEqual({min:2,max:3,limit:5})
  expect([0,2,2.5,3,4].filter(n=>inQuantityRange(n,bounds))).toEqual([2,3])
  expect(inQuantityRange(2,quantityBounds({minOrderQuantity:2},1))).toBe(false)
})
it('hands off a matching revision only once, scoped to actor and exact navigation',()=>{
  const a=purchaseNotice({preOrderNotice:'<p>现行提示</p>',noticeRevision:'rev-one'})!
  stageNotice('/checkout/3?player=5','local-account',a)
  expect(useStagedNotice('/checkout/3?player=5','local-account',a)).toBe(true)
  expect(useStagedNotice('/checkout/3?player=5','local-account',a)).toBe(false)
  for(const [url,token,live] of [
    ['/checkout/3','local-account',a],
    ['/checkout/3?player=5','another-account',a],
    ['/checkout/3?player=5','local-account',{...a,revision:'rev-two'}],
  ] as const){
    stageNotice('/checkout/3?player=5','local-account',a)
    expect(useStagedNotice(url,token,live)).toBe(false)
  }
  vi.useFakeTimers()
  stageNotice('/checkout/3','local-account',a)
  vi.advanceTimersByTime(121000)
  expect(useStagedNotice('/checkout/3','local-account',a)).toBe(false)
})
