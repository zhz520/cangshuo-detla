import type { ChatActor } from './api'

const kinds={user:['PAY','CONFIRM','SET_PASSWORD','BIND_WECHAT_NOTICE'],player:['ACCEPT','RELAY_ACCEPT','INVITE','START','DEPOSIT']} as const
export type BadgeKind=typeof kinds[ChatActor][number]
export type BadgeSummary={systemUnread?:number;chatUnread?:number|string;categories?:{kind:string;pending:unknown;unread:unknown}[]}
const count=(v:unknown)=>{
  const n=typeof v==='string' && /^\d+$/.test(v)?Number(v):v
  return typeof n==='number' && Number.isSafeInteger(n) && n>0?n:0
}
export const badgeText=(n:number)=>n>99?'99+':String(n)
export function badgeSnapshot(role:ChatActor,summary?:BadgeSummary){
  const allowed:readonly string[]=kinds[role]
  const counts=new Map<string,{pending:number;unread:number}>()
  for(const c of Array.isArray(summary?.categories)?summary.categories:[]){
    if(c && allowed.includes(c.kind))counts.set(c.kind,{pending:count(c.pending),unread:Math.min(count(c.pending),count(c.unread))})
  }
  const pending=(kind:BadgeKind)=>counts.get(kind)?.pending??0
  const values=Array.from(counts.values())
  return {system:count(summary?.systemUnread),chat:count(summary?.chatUnread),pending,
    assigned:pending('ACCEPT')+pending('RELAY_ACCEPT'),
    total:values.reduce((n,c)=>n+c.pending,0),unread:values.reduce((n,c)=>n+c.unread,0)}
}
