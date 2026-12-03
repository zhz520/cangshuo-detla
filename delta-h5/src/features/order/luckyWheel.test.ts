import { expect,it } from 'vitest'
import { wheelRotation,wheelResultLabel,type WheelPrize } from './luckyWheel'
const prizes:WheelPrize[]=[
  {id:1,name:'实物',type:'PHYSICAL'},
  {id:2,name:'优惠券',type:'COUPON'},
  {id:3,name:'谢谢参与',type:'NONE'},
]
it('lands on exactly the returned segment and leaves retired prizes unlabeled on the face',()=>{
  expect(prizes.map(p=>wheelRotation(prizes,p.id)!%360)).toEqual([300,180,60])
  expect(wheelRotation(prizes,'2')).toBe(wheelRotation(prizes,2))
  expect(wheelRotation(prizes,100)).toBeUndefined()
})
it('describes a server receipt without treating pending as fulfilled',()=>{
  const result={recordId:1,prizeId:1,type:'PHYSICAL',status:'PENDING',prizeName:'礼物'} as const
  expect(wheelResultLabel(result)).toBe('待核销')
  expect(wheelResultLabel({...result,status:'FULFILLED'})).toBe('已核销')
  expect(wheelResultLabel({...result,type:'COUPON',status:'FULFILLED'})).toBe('优惠券已发放')
  expect(wheelResultLabel({...result,type:'NONE'})).toBe('未中奖')
})
