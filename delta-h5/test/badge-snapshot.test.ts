import { describe,expect,it } from 'vitest'
import { badgeSnapshot,badgeText } from '../src/features/chat/badgeSnapshot'
const categories=[
  {kind:'ACCEPT',pending:3,unread:0},{kind:'RELAY_ACCEPT',pending:2,unread:0},
  {kind:'INVITE',pending:'1',unread:0},{kind:'PAY',pending:4,unread:2},{kind:'GRAB_RISK',pending:190,unread:190},
]
describe('role-scoped badge projections',()=>{
  it('keeps actionable items after reading; ordinary and relay assignments are disjoint',()=>{
    const p=badgeSnapshot('player',{categories,chatUnread:'125',systemUnread:2})
    expect([p.assigned,p.total,p.unread,p.pending('INVITE'),p.pending('PAY')]).toEqual([5,6,0,1,0])
    expect([p.system,badgeText(p.chat)]).toEqual([2,'99+'])
  })
  it('ignores staff and other-role categories including their aggregate',()=>{
    const u=badgeSnapshot('user',{categories})
    expect([u.total,u.unread,u.assigned,u.pending('INVITE')]).toEqual([4,2,0,0])
  })
  it.each([null,-5,0.5,'4x',Infinity,true])('rejects malformed counts: %s',pending=>{
    const p=badgeSnapshot('player',{categories:[{kind:'ACCEPT',pending,unread:1}]})
    expect([p.total,p.unread,p.assigned]).toEqual([0,0,0])
  })
  it('clears absent summaries instead of borrowing previous-role counts',()=>{
    expect(badgeSnapshot('user').total).toBe(0)
    expect(badgeSnapshot('player').chat).toBe(0)
  })
})
