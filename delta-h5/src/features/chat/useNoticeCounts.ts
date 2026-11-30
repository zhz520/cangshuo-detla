import { onScopeDispose } from 'vue'
import { useShellUnread } from './shellUnread'
import { useChatLive } from './realtime'
import type { ChatActor } from './api'

export function useNoticeCounts(role:ChatActor,token:()=>string){
  const summary=useShellUnread(role,token)
  let timer:ReturnType<typeof setTimeout>|undefined
  useChatLive(role,token,()=>{
    clearTimeout(timer);timer=setTimeout(()=>void summary.reload(),300)
  })
  onScopeDispose(()=>clearTimeout(timer))
  return summary
}
