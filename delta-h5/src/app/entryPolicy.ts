import { maintenanceEvent,request } from '../integrations/http'
import {armDetailVisit} from './detailEntry'
import { isPlainHome, preparePublicHome } from './homeWindow'

const readPolicy=(signal?:AbortSignal)=>request<{age_confirmation_enabled?:string}>('/system/config/site',{
  query:{view:'age-confirmation'},signal,
})
// A single in-flight *initial* read, not a reusable permission cache. HTTP options,
// timeout, maintenance event and every later visibility/retry read remain unchanged.
let first:ReturnType<typeof readPolicy>|undefined
let prepared=false,maintenance=false,disabledReady=false
const remember=()=>{maintenance=true}
export function prepareEntryPolicy(){
  if(prepared)return
  prepared=true
  window.addEventListener(maintenanceEvent,remember)
  const job=first=readPolicy()
  armDetailVisit(job,()=>first===job&&!maintenance)
  // Never request business content on a slow, unavailable, required or ambiguous policy.
  // The actual gate still owns rendering, confirmation, hidden-to-visible checks and retry.
  void job.then(value=>{
    if(value?.age_confirmation_enabled==='false'){
      disabledReady=first===job
      preparePublicHome()
    }
  },()=>{})
}
export function finishEntryPolicy(mounted:boolean){
  window.removeEventListener(maintenanceEvent,remember)
  if(mounted&&maintenance)window.dispatchEvent(new Event(maintenanceEvent))
}
// Only a completed, unconsumed *disabled* policy can skip the first gate placeholder.
export function takePreparedDisabledHome(){
  if(!disabledReady || !first || !isPlainHome())return false
  disabledReady=false;first=undefined
  return true
}
export function takeEntryPolicy(signal:AbortSignal){
  disabledReady=false
  const job=first
  first=undefined
  return job??readPolicy(signal)
}
