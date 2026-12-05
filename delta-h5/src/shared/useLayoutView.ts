import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { createLayoutMorph, type LayoutMode } from '../../../contracts/grid-list-morph'
import { useSession } from '../integrations/session'

// Claims namespace two display bits only; they never establish identity or grant a style.
// Keeping the account ID (not the rotating credential) also preserves a choice on renewal.
function preferenceOwner(token:string) {
  if (!token) return 'visitor'
  try {
    const claims = JSON.parse(atob(token.split('.')[1]!.replace(/-/g,'+').replace(/_/g,'/')))
    if ((typeof claims.userId==='string' || Number.isSafeInteger(claims.userId)) && /^[1-9]\d{0,18}$/.test(String(claims.userId))) {
      return JSON.stringify([claims.tenantId ?? '', String(claims.userId)])
    }
  } catch { /* Unknown credentials: allow an in-view choice, never use visitor storage. */ }
  return ''
}

let hydrated = false

export function useLayoutView(surface:()=>string, defaultMode:()=>LayoutMode, allowed:()=>boolean=()=>true) {
  const session=useSession(), mounted=ref(typeof window!=='undefined' && (hydrated || !document.getElementById('delta-home-state'))), container=ref<HTMLElement>()
  const manual=ref<LayoutMode>()
  onMounted(()=>{hydrated=true;mounted.value=true})
  const owner=computed(()=>mounted.value ? preferenceOwner(session.tokens.user) : '')
  const key=computed(()=>owner.value ? JSON.stringify(['delta-h5:layout',location.host,owner.value,surface()]) : '')
  watch([key,()=>owner.value?'':session.tokens.user],()=>{
    manual.value=undefined
    if(key.value)try{
      const saved=sessionStorage.getItem(key.value)
      if(saved==='grid'||saved==='list')manual.value=saved
    } catch { /* optional tab storage */ }
  },{immediate:true,flush:'sync'})
  let morph:ReturnType<typeof createLayoutMorph>|undefined
  watch(container,(element,_,cleanup)=>{
    if(!element || typeof IntersectionObserver==='undefined')return
    const instance=createLayoutMorph(element)
    morph=instance
    cleanup(()=>{instance.dispose();morph=undefined})
  },{flush:'post'})
  const mode=computed<LayoutMode>(()=>allowed() ? manual.value ?? defaultMode() : 'grid')
  async function select(next:LayoutMode) {
    if(!allowed() || mode.value===next)return
    const apply=async()=>{
      manual.value=next
      if(key.value)try{sessionStorage.setItem(key.value,next)}catch{ /* memory only */ }
      await nextTick()
    }
    if(morph)await morph.switchTo(next,apply)
    else await apply()
  }
  return {container,mode,select}
}
