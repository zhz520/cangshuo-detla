import {getProduct} from '../features/catalog/productRead'
import {getSkus} from '../features/catalog/sku'
import {maintenanceEvent} from '../integrations/http'

type Gate={age_confirmation_enabled?:string}
type Slot<T>={job:Promise<T>;controller:AbortController}
function slot<T>(read:(signal:AbortSignal)=>Promise<T>):Slot<T>{
  const controller=new AbortController(),job=read(controller.signal)
  void job.catch(()=>{}) // During the handoff there may not yet be a consumer.
  return {controller,job}
}
type Visit={id:string;dispose:()=>void;product?:Slot<Awaited<ReturnType<typeof getProduct>>>;skus?:Slot<Awaited<ReturnType<typeof getSkus>>>}
let visit:Visit|undefined
function eligible(){
  const match=/^\/products\/([1-9]\d{0,18})$/.exec(location.pathname)
  if(!match||location.search||location.hash||document.hidden||document.referrer!==location.origin+'/')return ''
  try{
    if(document.cookie||['user','player','cs','guest'].some(role=>
      (role==='guest'?sessionStorage:localStorage).getItem('delta-h5:session:'+location.host+':'+role)))return ''
  }catch{return ''}
  return match[1]
}
export function discardDetail(){
  if(!visit)return
  const old=visit;visit=undefined
  old.dispose();old.product?.controller.abort();old.skus?.controller.abort()
}
// A cold, plain navigation from our own storefront only. No hover/search/personalized prefetch.
// Never render information or enable a button here: the existing route and gate own the UI.
export function armDetailVisit(gate:Promise<Gate>,stillPending:()=>boolean){
  const id=eligible();if(!id||visit)return
  const listeners=new AbortController(),options={signal:listeners.signal}
  const timer=setTimeout(discardDetail,5000)
  const here:Visit={id,dispose:()=>{clearTimeout(timer);listeners.abort()}}
  visit=here
  for(const e of ['pagehide','popstate','hashchange','storage',maintenanceEvent])window.addEventListener(e,discardDetail,options)
  document.addEventListener('visibilitychange',discardDetail,options)
  void gate.then(v=>{
    if(visit!==here)return
    if(!stillPending()||eligible()!==id||v?.age_confirmation_enabled!=='false'){discardDetail();return}
    here.product=slot(s=>getProduct(id,s));here.skus=slot(s=>getSkus(id,s))
  },()=>{if(visit===here)discardDetail()})
}
function take<K extends 'product'|'skus'>(id:string,k:K,signal:AbortSignal):NonNullable<Visit[K]>['job']|undefined{
  const h=visit
  if(!h)return
  if(h.id!==id||eligible()!==id){discardDetail();return}
  const s=h[k]
  if(!s){discardDetail();return}
  delete h[k]
  if(!h.product&&!h.skus){h.dispose();visit=undefined}
  const abort=()=>s.controller.abort()
  if(signal.aborted)abort()
  else signal.addEventListener('abort',abort,{once:true})
  return s.job.finally(()=>signal.removeEventListener('abort',abort)) as NonNullable<Visit[K]>['job']
}
export const readEntryProduct=(id:string,signal:AbortSignal)=>take(id,'product',signal)??getProduct(id,signal)
export const readEntrySkus=(id:string,signal:AbortSignal)=>take(id,'skus',signal)??getSkus(id,signal)
