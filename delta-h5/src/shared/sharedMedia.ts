import { attachCardPressFeedback } from '../../../contracts/card-expand'
import { picture,type End,type Pair,type Run } from './mediaFrame'
import { readProductText, type ProductTeaser } from './productFlight'
import { nextTick } from 'vue'
import type { Router,RouteLocationNormalized } from 'vue-router'

const mediaSelector='[data-shared-media]'
let clicked:{node:HTMLElement;key:string;teaser?:ProductTeaser}|undefined
let teaser:ProductTeaser|undefined
export function productTeaser(id:string){return String(teaser?.id)===id?teaser:undefined}

/** Let RouterLink retain all keyboard/modifier/middle-click behavior. */
export function rememberSharedMedia(event:MouseEvent,item?:ProductTeaser) {
  if(event.button!==0||event.altKey||event.ctrlKey||event.shiftKey||event.metaKey)return
  const link=event.currentTarget
  if(!(link instanceof HTMLElement))return
  const node=link.querySelector<HTMLElement>(mediaSelector), key=node?.dataset.sharedMedia
  if(node&&key)clicked={node,key,teaser:item&&key==='product:'+item.id?
    {id:item.id,name:item.name,subtitle:item.subtitle,coverImage:item.coverImage}:undefined}
}

function detail(route:RouteLocationNormalized):{kind:'player'|'product';id:string}|undefined{
  const id=route.params.id
  return (route.name==='product'||route.name==='player')&&typeof id==='string'&&/^[1-9]\d{0,18}$/.test(id)
    ?{kind:route.name,id}:undefined
}
function list(route:RouteLocationNormalized,kind:'player'|'product'){
  return kind==='player'?route.name==='players':['home','catalog'].includes(String(route.name))
}
function pair(from:RouteLocationNormalized,to:RouteLocationNormalized):Pair|undefined{
  const next=detail(to),previous=detail(from)
  if(next&&list(from,next.kind))return {key:next.kind+':'+next.id,from:'card',to:'hero'}
  if(previous&&list(to,previous.kind))return {key:previous.kind+':'+previous.id,from:'hero',to:'card'}
}
function findPicture(key:string,end:End,settled=false){
  // Both selector parts are generated internally from a validated numeric ID and a fixed enum.
  const candidates=document.querySelectorAll<HTMLElement>(`[data-shared-media="${key}"][data-shared-end="${end}"]`)
  for(const node of candidates){
    if(node.closest('[inert]'))continue
    const result=picture(node,settled)
    if(result)return result
  }
}
/**
 * Vue Router owns navigation; a single non-interactive overlay follows the
 * corresponding media once the destination mounts. Never wait for the effect
 * to finish before displaying the next page.
 */
export function installSharedMedia(router:Router) {
  type Flight = Run & { playback: Promise<typeof import('./mediaFlight')['animate'] | undefined> }
  let active:Flight|undefined
  const reduced=matchMedia('(prefers-reduced-motion: reduce)')
  function finish(run:Run|undefined=active){
    if(!run||active!==run)return
    active=undefined;run.stopSeeking?.();run.stopTracking?.();run.stopText?.()
    clearTimeout(run.timer)
    run.animation?.cancel()
    run.fade?.cancel()
    run.node?.remove()
    if(run.target)run.target.style.visibility=run.visibility??''
    if(run.sourceVisibility!==undefined)run.source.node.style.visibility=run.sourceVisibility
  }
  const stopBefore=router.beforeEach((to,from)=>{
    const selection=clicked;clicked=undefined
    finish()
    teaser=to.name==='product'&&selection?.key==='product:'+to.params.id?selection.teaser:undefined
    if(reduced.matches||document.hidden||typeof Element.prototype.animate!=='function')return
    const transition=pair(from,to)
    if(!transition)return
    const node=selection?.key===transition.key&&selection.node.isConnected&&transition.from==='card'
      ?selection.node:undefined
    const source=picture(node)??findPicture(transition.key,transition.from)
    if(source)active={playback:import('./mediaFlight').then(m=>m.animate,()=>undefined),path:to.path,pair:transition,source,text:transition.key.startsWith('product:')?readProductText(source.node):undefined}
  })
  const stopAfter=router.afterEach((to,_from,failure)=>{
    const run=active
    if(!run||run.path!==to.path)return
    if(failure){finish(run);return}
    // Fetch optional playback concurrently with the real destination. Never delay router commit.
    run.timer=window.setTimeout(()=>finish(run),420)
    void Promise.all([nextTick(),run.playback]).then(([,animate])=>{
      if(active!==run)return
      const root=document.getElementById('content')
      if(!root||!animate||reduced.matches||document.hidden){finish(run);return}
      let raf=0
      const seek=()=>{
        raf=0
        if(active!==run)return
        if(reduced.matches||document.hidden||router.currentRoute.value.path!==run.path){finish(run);return}
        const destination=findPicture(run.pair.key,run.pair.to,true)
        if(destination)animate(run,destination,reduced,finish)
      }
      // Async detail content / decoded image may arrive later. Coalesce signals, don't poll the DOM.
      const schedule=()=>{if(!raf)raf=requestAnimationFrame(seek)}
      const observer=new MutationObserver(schedule)
      observer.observe(root,{subtree:true,childList:true,attributes:true,attributeFilter:['src','srcset','data-shared-media','data-shared-end']})
      root.addEventListener('load',schedule,true)
      run.stopSeeking=()=>{
        observer.disconnect();root.removeEventListener('load',schedule,true)
        cancelAnimationFrame(raf);clearTimeout(run.timer);run.stopSeeking=undefined
      }
      schedule()
    })
  })
  function stopForViewport(){if(active?.node)finish()}
  function motionPreference(){if(reduced.matches||document.hidden)finish()}
  addEventListener('resize',stopForViewport)
  addEventListener('scroll',stopForViewport,{passive:true,capture:true})
  document.addEventListener('visibilitychange',motionPreference)
  reduced.addEventListener?.('change',motionPreference)
  const stopPress=attachCardPressFeedback(document.body)
  return ()=>{
    stopBefore();stopAfter();finish();clicked=undefined;teaser=undefined
    stopPress()
    removeEventListener('resize',stopForViewport)
    removeEventListener('scroll',stopForViewport,true)
    document.removeEventListener('visibilitychange',motionPreference)
    reduced.removeEventListener?.('change',motionPreference)
  }
}
