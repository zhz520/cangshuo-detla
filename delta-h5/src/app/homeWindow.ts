import { request } from '../integrations/http'
import type { PublicBootstrap } from '../../../contracts/api-types'

type PublicHome = Required<PublicBootstrap>
async function read(signal:AbortSignal):Promise<PublicHome> {
  const value=await request<PublicBootstrap>('/public/bootstrap',{signal})
  if(!value || !value.site || typeof value.site!=='object'||Array.isArray(value.site)||
     !Array.isArray(value.banners)||!Array.isArray(value.categories)||!Array.isArray(value.products))
    throw new Error('首页内容暂时无法读取，请重试')
  return {site:value.site,banners:value.banners,categories:value.categories,products:value.products}
}
export const isPlainHome=()=>location.pathname==='/'&&!location.search&&!location.hash&&!document.hidden
// A single navigation handoff, not a cache: transfer ownership exactly once to the
// mounted home view. No storage, auth header, shared TTL or reuse across visits.
type Handoff={controller:AbortController;job:Promise<PublicHome>;ready?:PublicHome;expiry:ReturnType<typeof setTimeout>}
let handoff:Handoff|undefined
function forget(abort:boolean) {
  const h=handoff
  if(!h)return
  handoff=undefined
  clearTimeout(h.expiry)
  window.removeEventListener('pagehide',discard)
  document.removeEventListener('visibilitychange',hidden)
  if(abort)h.controller.abort()
}
function hidden(){if(document.hidden)discard()}
export function discard(){forget(true)}
export function preparePublicHome() {
  if(handoff || !isPlainHome())return
  const controller=new AbortController(), job=read(controller.signal)
  const next:Handoff={controller,job,expiry:setTimeout(discard,5000)}
  handoff=next
  // A resolved handoff can be consumed in the first real Vue render, not a second patch.
  // Never publish a completion after navigation/discard, including on a later visit.
  void job.then(value=>{if(handoff===next)next.ready=value},()=>{})
  window.addEventListener('pagehide',discard)
  document.addEventListener('visibilitychange',hidden)
}
export function takeReadyPublicHome():PublicHome|undefined{
  if(!handoff?.ready || !isPlainHome())return
  const value=handoff.ready
  forget(false)
  return value
}
export function takePublicHome(signal:AbortSignal):Promise<PublicHome>{
  if(!handoff || !isPlainHome()){discard();return read(signal)}
  const {controller,job}=handoff
  forget(false)
  const abort=()=>controller.abort()
  if(signal.aborted)abort()
  else signal.addEventListener('abort',abort,{once:true})
  return job.finally(()=>signal.removeEventListener('abort',abort))
}
