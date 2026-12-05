/** Geometry is read only on an explicit mode switch, never on scroll/append. */
export type LayoutMode = 'grid' | 'list'
export const springs = { flight:[102.7,15], control:[246.7,25.1], press:[584,33.8] } as const
// Three physical springs from the interaction study (unit mass). Cache the
// trajectories; each visible card still gets its own measured endpoints.
const trajectories = new Map<keyof typeof springs, number[]>()
export function sampled(kind:keyof typeof springs, fn:(p:number)=>Keyframe):Keyframe[] {
  const [k,c]=springs[kind], w=Math.sqrt(k-c*c/4), count=kind==='flight'?64:36
  let points=trajectories.get(kind)
  if(!points){points=Array.from({length:count+1},(_,i)=>{
    const t=i/60
    return i===count?1:1-Math.exp(-c*t/2)*(Math.cos(w*t)+c/(2*w)*Math.sin(w*t))
  });trajectories.set(kind,points)}
  return points.map(fn)
}
export function createLayoutMorph(container:HTMLElement) {
  const visible=new Set<HTMLElement>(), running=new Set<Animation>()
  const media=matchMedia('(prefers-reduced-motion: reduce)')
  let version=0,dead=false
  const stop=()=>{for(const a of running)a.cancel();running.clear()}
  const markVisible=(entries:IntersectionObserverEntry[])=>{for(const e of entries) {
    const el=e.target as HTMLElement
    if(e.isIntersecting && container.contains(el))visible.add(el);else visible.delete(el)
  }}
  const io=new IntersectionObserver(markVisible,{rootMargin:'160px 0px'})
  const visit=(node:Node,add:boolean)=>{
    if(!(node instanceof HTMLElement))return
    const track=(el:HTMLElement)=>{if(add)io.observe(el);else {io.unobserve(el);visible.delete(el)}}
    if(node.hasAttribute('data-morph-key'))track(node)
    else node.querySelectorAll<HTMLElement>('[data-morph-key]').forEach(track)
  }
  container.querySelectorAll<HTMLElement>('[data-morph-key]').forEach(el=>io.observe(el))
  const observer=new MutationObserver(records=>{for(const r of records){r.removedNodes.forEach(n=>visit(n,false));r.addedNodes.forEach(n=>visit(n,true))}})
  observer.observe(container,{childList:true,subtree:true})
  media.addEventListener('change',stop)
  function capture(el:HTMLElement){
    const cover=el.querySelector<HTMLElement>('[data-morph-cover]')
    const label=el.querySelector<HTMLElement>('[data-morph-label], [data-product-text=title], h3, strong')
    return {el,r:el.getBoundingClientRect(),cover,c:cover?.getBoundingClientRect(),label}
  }
  function play(el:HTMLElement,frames:Keyframe[],delay:number){
    const a=el.animate(frames,{duration:64000/60,delay,fill:'backwards',easing:'linear'})
    running.add(a);a.onfinish=a.oncancel=()=>running.delete(a)
  }
  return {
    async switchTo(mode:LayoutMode,apply:()=>void|Promise<void>){
      markVisible(io.takeRecords())
      const ticket=++version
      const batch=dead||media.matches?[]:[...visible].filter(el=>el.isConnected).slice(0,32)
      const before=batch.map(capture)
      // Capture current presentation before cancelling interrupted flights.
      stop();await apply()
      if(dead||version!==ticket||media.matches)return
      const after=batch.map(capture)
      const order=before.map((v,i)=>i).sort((i,j)=>before[i].r.top-before[j].r.top||before[i].r.left-before[j].r.left)
      if(mode==='grid')order.reverse()
      for(const [index,i] of order.entries()){
        const a=before[i],b=after[i],r=a.r,s=b.r
        if(!a.el.isConnected||!r.width||!s.width||!r.height||!s.height)continue
        const dx=r.left+r.width/2-s.left-s.width/2,dy=r.top+r.height/2-s.top-s.height/2
        const dir=i%2?-1:1, delay=Math.min(index,3)*55
        const scales=(p:number)=>[(1+(r.width/s.width-1)*(1-p)),(1+(r.height/s.height-1)*(1-p))]
        play(b.el,sampled('flight',p=>{
          const [x,y]=scales(p), arc=Math.sin(Math.PI*p)
          return {transformOrigin:'center',transform:`translate3d(${dx*(1-p)+dir*15*arc}px,${dy*(1-p)-7*arc}px,0) rotate(${dir*3.2*arc}deg) scale(${x*(1+.05*arc)},${y*(1+.05*arc)})`}
        }),delay)
        // Let text breathe at mid-flight without blurring an entire scroll layer.
        if(b.label && b.label!==b.cover)play(b.label,sampled('flight',p=>({
          opacity:1-.42*Math.min(1,Math.abs(Math.sin(Math.PI*p)))
        })),delay)
        if(a.c && b.c && b.cover && b.c.width && b.c.height){
          const c=a.c,d=b.c
          play(b.cover,sampled('flight',p=>{
            const [x,y]=scales(p),q=1-p
            const ox=(c.left-r.left+c.width/2-r.width/2)/Math.max(.01,x)-(d.left-s.left+d.width/2-s.width/2)
            const oy=(c.top-r.top+c.height/2-r.height/2)/Math.max(.01,y)-(d.top-s.top+d.height/2-s.height/2)
            return {transformOrigin:'center',transform:`translate3d(${q*ox}px,${q*oy}px,0) scale(${(1+(c.width/d.width-1)*q)/Math.max(.01,x)},${(1+(c.height/d.height-1)*q)/Math.max(.01,y)})`}
          }),delay)
        }
      }
    },
    dispose(){dead=true;version++;stop();io.disconnect();observer.disconnect();visible.clear();media.removeEventListener('change',stop)}
  }
}
