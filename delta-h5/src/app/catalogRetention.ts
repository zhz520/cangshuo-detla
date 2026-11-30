import { onScopeDispose, ref } from 'vue'
import type { RouteLocationNormalized,Router } from 'vue-router'

// One anonymous, parameter-free public catalog instance. Never cache search, personalized
// prices, checkout, identity, auth redirects or other page instances. This is not a data cache.
export const catalogLifetimeMs=15_000
const plainPublic=(r:RouteLocationNormalized)=>
  ['home','catalog','players'].includes(String(r.name)) && !r.hash && !r.redirectedFrom && !Object.keys(r.query).length

// Inspect the outgoing screen once, before Vue detaches it. Only one settled first page
// is eligible. A failed, pending, expanded or overlaid page always re-enters normally.
function canDetach(){
  const view=document.querySelector('#content > [data-catalog-screen]')
  if(!view || view.querySelector('[aria-busy=true],[role=alert],[role=status],[role=dialog],button:disabled') ||
      document.querySelector('#store-header-actions > *'))return false
  const cards=view.querySelectorAll('[data-shared-end=card]')
  return cards.length>0 && cards.length<=24
}
export function useCatalogRetention(router:Router,anonymous:()=>boolean) {
  const retained=ref(false),generation=ref(0)
  let expires=0,timer=0,externalIdentityChange=false
  const current=()=>router.currentRoute.value
  function forget(){clearTimeout(timer);retained.value=false;expires=0}
  function start(route:RouteLocationNormalized){
    forget()
    if(route.name==='catalog' && plainPublic(route) && !externalIdentityChange && anonymous())expires=Date.now()+catalogLifetimeMs
  }
  function identityChanged(){
    forget();generation.value++
    if(!document.hidden)start(current())
  }
  // Cross-tab storage is not a router event. Do not read or retain the credential values.
  function storage(e:StorageEvent){if(e.key===null||e.key.startsWith('delta-h5:session:')){externalIdentityChange=true;identityChanged()}}
  function visible(){
    if(document.hidden){if(current().name!=='catalog')forget();return}
    if(current().name==='catalog' && expires && Date.now()>=expires)identityChanged()
  }
  start(current())
  const remove=router.afterEach((to,from,failure)=>{
    if(failure)return
    const fresh=!externalIdentityChange && anonymous() && plainPublic(to) && Date.now()<expires
    if(to.name==='catalog'){
      if(from.name==='catalog'){
        // Once a live page has carried search / assignment state, it cannot become a retained page.
        if(!plainPublic(to))forget()
      } else {
        if(!retained.value || !fresh){generation.value++;start(to)}
        else {clearTimeout(timer);retained.value=false}
      }
    } else if(fresh && (retained.value || (from.name==='catalog' && canDetach()))){
      retained.value=true
      clearTimeout(timer)
      timer=window.setTimeout(forget,Math.max(0,expires-Date.now()))
    } else forget()
  })
  if(!import.meta.env.SSR)addEventListener('storage',storage)
  if(!import.meta.env.SSR)document.addEventListener('visibilitychange',visible)
  onScopeDispose(()=>{
    remove();forget()
    removeEventListener('storage',storage);document.removeEventListener('visibilitychange',visible)
  })
  return {retained,generation,identityChanged}
}
