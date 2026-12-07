import { describe, expect, it } from 'vitest'
import { orderCard } from '../src/features/workforce/orderCard'

const base = { id:1, status:'PAID', amount:'10.05', commissionRate:'0.1000', requiredPlayerCount:1 }
describe('打手列表只展示快照，不把团队收益当作个人分配', () => {
  it('先把抽佣按分四舍五入，再从总额扣除', () => {
    expect(orderCard(base,true)).toMatchObject({income:'9.04',label:'预计到手',percent:'10%'})
  })
  it('指定、协同、高额可同时表达；大厅不均分，记录不把整单结算当作本人的钱', () => {
    const team={...base,amount:1250,designatedPlayerId:'7',requiredPlayerCount:3,settleAmount:1125}
    expect(orderCard(team,true)).toMatchObject({income:'1125.00', label:'团队预计 · 待分配', tags:['指定单','3 人协同','千元高额单']})
    expect(orderCard(team,false)).toMatchObject({income:'1125.00',label:'订单结算'})
  })
  it.each([null, '', '1.1', -1, 'broken'])('不猜缺失或无效的抽佣快照 %s', commissionRate => {
    expect(orderCard({...base,commissionRate:commissionRate??undefined},true)).toMatchObject({income:'',percent:''})
  })
  it('不把空金额、未结算或缺失分成显示成零', () => {
    expect(orderCard({...base,amount:''},true).income).toBe('')
    expect(orderCard(base,false).income).toBe('')
    expect(orderCard({...base,requiredPlayerCount:undefined},true).label).toBe('订单预计合计')
    expect(orderCard({...base,commissionRate:1},true).income).toBe('0.00')
  })
  it('撤回指定后重新投影为普通大厅单，不保留原指定标签或改变订单金额', () => {
    const designated = { ...base, designatedPlayerId: '7' }
    expect(orderCard(designated, true)).toMatchObject({ tone: 'designated', tags: ['指定单'] })
    expect(orderCard({ ...designated, designatedPlayerId: null }, true)).toMatchObject({
      tone: 'normal', tags: ['普通大厅单'], amount: '10.05', income: '9.04'
    })
  })
})
