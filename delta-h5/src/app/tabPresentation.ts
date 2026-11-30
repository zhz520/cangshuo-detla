import { observeScrollArea } from './observeScrollArea'
import { installSheetGesture } from './sheetGesture'
import contract from '../../../contracts/ui-motion.json'
import { nextTick, onScopeDispose, ref, shallowReactive } from 'vue'
import type { RouteLocationNormalized, Router } from 'vue-router'

const tokens=contract.tokens
export const navigationStyle={'--nav-tab':tokens.tab,'--nav-enter':tokens.enter,'--nav-back':tokens.back,'--nav-ease':tokens.ease,'--nav-distance':tokens.distance}
const rapidInterval=parseInt(tokens.tab,10)
type Tab = '/' | '/catalog' | '/players'
type Snapshot = { query: Record<string,string>; top: number }
const isPublicTab = (path:string):path is Tab => path==='/' || path==='/catalog' || path==='/players'

// No route objects, free text, query strings, page instances, credentials or responses.
function snapshot(route:RouteLocationNormalized):Snapshot {
  const query:Record<string,string> = {}
  for (const [key,value] of Object.entries(route.query)) {
    if(typeof value!=='string') continue
    if(route.path==='/catalog' && (
      (['category','parent'].includes(key) && /^[1-9]\d{0,18}$/.test(value)) ||
      (key==='sort' && ['price_asc','price_desc','sales','newest'].includes(value))
    )) query[key]=value
    if(route.path==='/players' && key==='level' && /^[1-9]\d{0,8}$/.test(value)) query[key]=value
  }
  // A different result set (e.g. a search or player-specific list) has no transferable position.
  const sameList=!route.hash && Object.keys(route.query).every(key=>Object.hasOwn(query,key))
  return {query,top:sameList ? Math.max(0, Math.round(window.scrollY)) : 0}
}

export function useTabPresentation(router:Router, playerSession:()=>boolean) {
  const sheets=installSheetGesture()
  const saved=shallowReactive<Partial<Record<Tab,Snapshot>>>({})
  const motion=ref('none')
  let requested:string|undefined
  let fallbackPath:string|undefined
  let navigating:RouteLocationNormalized|undefined, pendingTimer=0
  const pendingTab=ref(''), notice=ref('')
  function settle(){
    clearTimeout(pendingTimer);navigating=undefined;pendingTab.value='';notice.value=''
  }
  const removeStart=router.beforeEach((to,from)=>{
    sheets.cancel();settle()
    if(to.path===from.path)return
    navigating=to
    // Warm chunks need no extra UI. The old route remains interactive until commit.
    pendingTimer=window.setTimeout(()=>{
      if(navigating!==to)return
      pendingTab.value=to.path
      notice.value='正在打开'+String(to.meta.title??'页面')
    },160)
  })
  const removeError=router.onError((_err,to)=>{
    if(navigating!==to)return
    settle();requested=undefined
    notice.value='页面未打开，仍停留在当前页。'
    pendingTimer=window.setTimeout(settle,5000)
  })
  async function returnTo(path:string){
    fallbackPath=path
    try{await router.replace(path)}finally{if(fallbackPath===path)fallbackPath=undefined}
  }
  let stopRestore:(()=>void)|undefined
  let lastTabChange=-Infinity
  let historyPosition=Number(router.options.history.state.position)

  function tabTarget(path:string) {
    return path!==router.currentRoute.value.path && isPublicTab(path) && saved[path] ? {path,query:saved[path].query} : path
  }
  function selectTab(event:MouseEvent,path:string) {
    if(event.defaultPrevented||event.button!==0||event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return
    if(router.currentRoute.value.path===path){
      event.preventDefault()
      // A duplicate push invalidates Router's outstanding lazy navigation without
      // adding history. Keep the current query/hash rather than resetting a filter.
      if(navigating||requested)void router.push(router.currentRoute.value.fullPath)
      requested=undefined;settle();return
    }
    requested=path
  }
  function clear() {
    requested=undefined;settle()
    stopRestore?.()
    for(const path of Object.keys(saved) as Tab[]) delete saved[path]
  }

  // Only an explicit tab click restores scroll. Browser back/forward and deep links remain router-owned.
  function restore(top:number, path:Tab) {
    if(!top)return
    let frame=0,deadline=0,observer:ReturnType<typeof observeScrollArea>|undefined
    function stop() {
      cancelAnimationFrame(frame);clearTimeout(deadline);observer?.disconnect()
      window.removeEventListener('wheel',stop,true);window.removeEventListener('pointerdown',stop,true)
      window.removeEventListener('touchstart',stop,true);window.removeEventListener('keydown',stop,true)
      if(stopRestore===stop)stopRestore=undefined
    }
    function place() {
      if(router.currentRoute.value.path!==path){stop();return}
      if(document.documentElement.scrollHeight-innerHeight>=top) {
        window.scrollTo({top,behavior:'instant'});stop()
      }
    }
    stopRestore=stop
    for(const type of ['wheel','pointerdown','touchstart','keydown'])
      window.addEventListener(type,stop,{passive:true,capture:true})
    // Wait for Router's own top reset and, if necessary, for async list content to acquire its height.
    frame=requestAnimationFrame(()=>{
      const stack=document.getElementById('content')
      if(stack)observer=observeScrollArea(stack,place)
      place()
    })
    deadline=window.setTimeout(stop,900)
  }

  const remove=router.afterEach((to,from,failure)=>{
    if(failure){
      if(navigating===to){settle();if(requested===to.path)requested=undefined}
      return
    }
    settle()
    const clickedTab=requested
    requested=undefined
    stopRestore?.()
    const position=Number(history.state?.position),backward=position<historyPosition||to.path===fallbackPath
    historyPosition=position
    if(to.path===from.path)return // filters do not remount, replay motion or steal focus
    if(isPublicTab(from.path))saved[from.path]=snapshot(from)
    const now=performance.now()
    const playerTabs=playerSession() && typeof from.meta.playerTab==='number' && typeof to.meta.playerTab==='number'
    const left=playerTabs?from.meta.playerTab:from.meta.tab, right=playerTabs?to.meta.playerTab:to.meta.tab
    if(typeof left==='number' && typeof right==='number'){
      motion.value=now-lastTabChange<rapidInterval?'none':right>left?'next':'previous'
      lastTabChange=now
    } else {
      motion.value=backward?'back':'detail'
      lastTabChange=-Infinity
    }
    if(clickedTab===to.path && isPublicTab(clickedTab) && saved[clickedTab])restore(saved[clickedTab].top,clickedTab)
    const main=document.getElementById('content')
    if(main?.contains(document.activeElement)) void nextTick(()=>{
      if(document.activeElement===document.body && router.currentRoute.value===to)main.focus({preventScroll:true})
    })
  })
  onScopeDispose(()=>{sheets.dispose();remove();removeStart();removeError();clear()})
  return {motion,pendingTab,notice,returnTo,tabTarget,selectTab,clear}
}
