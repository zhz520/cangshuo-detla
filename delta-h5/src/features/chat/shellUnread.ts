import { computed,inject,onScopeDispose,provide, type InjectionKey } from 'vue'
import { request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'

type Role='user'|'player'
type Summary={systemUnread?:number;messageUnread?:number}
const count=(n:unknown)=>Number.isSafeInteger(n)&&Number(n)>0?Math.min(Number(n),100):0
const key:InjectionKey<ReturnType<typeof makeShellUnread>>=Symbol('shell-unread')

function makeShellUnread(actor:()=>Role,token:()=>string){
  // Kept only for the visible role/credential. Never share via public cache or local storage.
  const source=useScopedResource(()=>token()?actor()+':'+token():'',signal=>
    request<Summary>('/message/remind',{role:actor(),token:token(),signal}))
  const reload=()=>{if(token()&&!source.pending.value)return source.reload()}
  const foreground=()=>{if(document.visibilityState==='visible'&&navigator.onLine)void reload()}
  const timer=import.meta.env.SSR?undefined:setInterval(foreground,45000)
  if(!import.meta.env.SSR)document.addEventListener('visibilitychange',foreground)
  onScopeDispose(()=>{clearInterval(timer);document.removeEventListener('visibilitychange',foreground)})
  return {actor,system:computed(()=>count(source.data.value?.systemUnread)),
    chat:computed(()=>count(source.data.value?.messageUnread)),reload}
}
export function provideShellUnread(actor:()=>Role,token:()=>string){
  const result=makeShellUnread(actor,token);provide(key,result);return result
}
export function useShellUnread(role:Role,token:()=>string){
  const source=inject(key)
  if(!source)throw new Error('Missing storefront unread provider')
  const active=()=>source.actor()===role&&!!token()
  return {system:computed(()=>active()?source.system.value:0),chat:computed(()=>active()?source.chat.value:0),
    reload:()=>{if(active())return source.reload()}}
}
