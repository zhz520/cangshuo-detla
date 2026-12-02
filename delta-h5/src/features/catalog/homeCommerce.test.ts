import { describe, expect, it } from 'vitest'
import type { HomeFlashSale } from './api'
import { countdown, flashPrice, saleRows, stockPercent } from './flashPresentation'
import { publicPurchases, purchaseLabel } from './purchaseFeed'

const paid = {nickname:'测**', product_name:'训练服务',productId:'9223372036854775806',purchasedAtMs:180_000}
const sale: HomeFlashSale = {id:'7',name:'专场',productId:'17',productName:'服务',state:'LIVE',published:true,
  startsAtMs:10_000,endsAtMs:12_000,price:92,originalPrice:100,soldCount:2,totalStock:7,remainingStock:5}

describe('purchase projection', () => {
  it('requires enabled, a real product, valid timestamp and non-empty public text', () => {
    expect(publicPurchases({enabled:false, items:[paid]})).toEqual([])
    expect(publicPurchases({enabled:true, items:[]})).toEqual([])
    expect(publicPurchases({enabled:true,items:[{...paid,productId:'../account'},{...paid,productId:1e18},
      {...paid,nickname:' '},{...paid,purchasedAtMs:NaN},paid]})).toEqual([paid])
  })
  it('describes the actual purchase minute without assuming every record is new', () => {
    for (const [delta,label] of [[-1,'刚刚'],[59_999,'刚刚'],[60_000,'1分钟前'],[3_600_000,'1小时前'],[86_400_000,'1天前']] as const)
      expect(purchaseLabel(paid,paid.purchasedAtMs+delta)).toBe('测** '+label+'购买了训练服务')
  })
})
describe('flash sale projection', () => {
  it('counts down with ceiling, never wraps long durations and closes at the exclusive end', () => {
    expect(countdown(90061000,0)).toBe('25:01:01')
    expect(countdown(1000,999)).toBe('00:00:01')
    expect(countdown(1000,1001)).toBe('00:00:00')
    expect(saleRows([sale],9_999)[0]?.state).toBe('UPCOMING')
    expect(saleRows([sale],10_000)[0]?.state).toBe('LIVE')
    expect(saleRows([{...sale,remainingStock:0}],11_100)[0]?.state).toBe('SOLD_OUT')
    expect(saleRows([sale],12_000)).toEqual([])
    expect(saleRows([{...sale,state:'DISABLED'}],10_000)).toEqual([])
  })
  it('uses only server stock and real comparable prices', () => {
    expect(stockPercent(7,20)).toBe(35)
    expect(stockPercent(21,20)).toBe(100)
    expect(stockPercent(-1,20)).toBe(0)
    expect(stockPercent(0,0)).toBeUndefined()
    expect(flashPrice('46.00','50.00')).toEqual({current:'46.00',original:'50.00',discount:'9.2折'})
    for (const original of [null,0,'invalid',45,46])
      expect(flashPrice('46.00',original)).toEqual({current:'46.00'})
  })
})
