import { computed,inject,onScopeDispose,provide,watch,type InjectionKey } from 'vue'
import { request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import { badgeSnapshot,type BadgeSummary } from './badgeSnapshot'
import { provideChatLive } from './realtime'
import type { ChatActor } from './api'

const key:InjectionKey<ReturnType<typeof makeShellUnread>>=Symbol('shell-unread')
// 角标读取当前聊天身份的工作台汇总，切换角色或凭据时不沿用上一身份的计数。
function makeShellUnread(actor:()=>ChatActor,token:()=>string){
  const scope=()=>token()?actor()+':'+token():''
  let lastRead=0
  const source=useScopedResource(scope,signal=>{
    lastRead=Date.now()
    return request<BadgeSummary>('/workbench/summary',{role:actor(),token:token(),signal})
  })
  let timer:ReturnType<typeof setTimeout>|undefined
  function clear(){clearTimeout(timer);timer=undefined}
  watch(scope,clear,{flush:'sync'})
  // A write acknowledgement supersedes even an in-flight pre-write read.
  function reload(){clear();if(token())return source.reload()}
  provideChatLive(actor,token,(_hint,reason)=>{
    if(reason==='initial-connect' && !source.error.value && Date.now()-lastRead<1000)return
    if(token() && timer===undefined)timer=setTimeout(()=>void reload(),160)
  })
  // Time alone can expire an invitation. Recheck even with a healthy socket.
  if(!import.meta.env.SSR){
    const periodic=setInterval(()=>{if(token() && document.visibilityState==='visible' && navigator.onLine && !source.pending.value)void reload()},45000)
    onScopeDispose(()=>clearInterval(periodic))
  }
  onScopeDispose(clear)
  const badges=computed(()=>badgeSnapshot(actor(),source.data.value))
  const loaded=computed(()=>source.data.value!==undefined)
  return {actor,token,badges,loaded,system:computed(()=>badges.value.system),chat:computed(()=>badges.value.chat),reload}
}
export function provideShellUnread(actor:()=>ChatActor,token:()=>string){
  const result=makeShellUnread(actor,token);provide(key,result);return result
}
export function useShellUnread(role:ChatActor|(()=>ChatActor),token?:()=>string){
  const source=inject(key)!
  const who=()=>typeof role==='function'?role():role
  const active=()=>who()===source.actor()&&!!source.token()&&(!token||source.token()===token())
  const badges=computed(()=>active()?source.badges.value:badgeSnapshot(who()))
  return {badges,loaded:computed(()=>active()&&source.loaded.value),system:computed(()=>badges.value.system),chat:computed(()=>badges.value.chat),
    reload:()=>{if(active())return source.reload()}}
}
