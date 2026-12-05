// Detents are visible heights in CSS pixels. The source demo is a 340-point card;
// closing, viewport changes and short-content coalescing are modal adaptations.
export function sheetStops(full:number, viewport:number) {
  const stops=[98,216].map(n=>Math.min(full,viewport*n/340))
  return [...new Set([...stops,full])].filter((n,i,a)=>i===a.length-1||a[i+1]-n>=44)
}
const unit=(x:number)=>Math.min(1,Math.max(0,x))
export function bindSpringSheet(el:HTMLElement, close:()=>void) {
  const ac=new AbortController(), opts={signal:ac.signal}
  const reduced=matchMedia('(prefers-reduced-motion: reduce)')
  const body=()=>el.querySelector<HTMLElement>('.ui-overlay-body,.choice-list,.el-drawer__body')
  const mask=el.closest<HTMLElement>('.h5-sheet-overlay')||el
  const original=el.style.height
  let frame=0,h=0,v=0,full=0,stops:number[]=[],target=0,raw=0,animating=false
  let contact:{id:number;x:number;y:number;last:number;time:number;speed:number;drag:boolean;scroll:HTMLElement|null;grip:boolean}|undefined
  const busy=()=>el.getAttribute('aria-busy')==='true'
  const viewport=()=>window.visualViewport?.height||window.innerHeight
  function measure(){
    el.style.height=original
    full=el.offsetHeight
    stops=sheetStops(full,viewport())
  }
  function paint(){
    el.style.transform='translate3d(0,'+(full-h)+'px,0)'
    // A modal needs a visible base scrim even at Peek; add the demo's two ramps.
    const s=viewport()/340
    mask.style.setProperty('--sheet-alpha',String(unit(h/Math.min(full,98*s))*(.55+.035*unit((h/s-98)/118)+.18*unit((h/s-216)/74))))
  }
  function finish(){
    animating=false;h=target;v=0;frame=0
    el.style.height=target<full-1?target+'px':original
    el.style.removeProperty('transform')
    el.dataset.detent=String(stops.indexOf(target))
    delete el.dataset.moving
  }
  function snap(to:number,speed=0){
    cancelAnimationFrame(frame);target=to;v=speed;animating=true
    el.dataset.moving='';delete el.dataset.detent
    el.style.height=original;paint()
    if(reduced.matches){h=to;paint();finish();return}
    const low=to===stops[0], w=2*Math.PI/(low ? .44 : .42), z=low ? .86 : .84
    const a=z*w,b=w*Math.sqrt(1-z*z)
    const initial=h-to, sine=(v+a*initial)/b,start=performance.now()
    function tick(now:number){
      const t=(now-start)/1000,e=Math.exp(-a*t),c=Math.cos(b*t),s=Math.sin(b*t)
      h=to+e*(initial*c+sine*s)
      v=e*((-a*initial+b*sine)*c+(-a*sine-b*initial)*s)
      paint()
      if(Math.abs(h-to)<.3&&Math.abs(v)<4){finish();return}
      frame=requestAnimationFrame(tick)
    }
    frame=requestAnimationFrame(tick)
  }
  function rescale(){
    if(contact?.drag)return
    const wasFull=target===full
    measure()
    if(full>0){
      // A keyboard/viewport resize is a layout update, not a new entrance.
      // Clamp immediately so search, cancel and focused controls do not drift.
      cancelAnimationFrame(frame);target=wasFull?full:nearest(target);h=target;paint();finish()
    }
  }
  function nearest(value:number){return stops.reduce((a,b)=>Math.abs(b-value)<Math.abs(a-value)?b:a)}
  function begin(id:number,x:number,y:number,node:EventTarget|null){
    if(!(node instanceof Element)||busy()||contact)return
    const grip=!!node.closest('header,.el-drawer__header')||node===el
    const scroll=body()
    if(node.closest('input,textarea,select,[contenteditable=true]')||(!scroll?.contains(node)&&node.closest('button,a'))||(!grip&&!scroll?.contains(node)))return
    contact={id,x,y,last:y,time:performance.now(),speed:0,drag:false,grip,scroll}
  }
  function move(id:number,x:number,y:number,event:Event){
    const g=contact;if(!g||id!==g.id)return
    const dy=y-g.y
    if(!g.drag){
      if(Math.abs(x-g.x)>Math.max(8,Math.abs(dy))){contact=undefined;return}
      if(!g.grip && g.scroll && g.scroll.scrollTop>0 && dy>0){
        // Native pan takes exclusive ownership after the first uncancelled move.
        // Consume only the distance to the top; feed the remainder to the sheet.
        if(!event.cancelable){g.y=g.last=y;return}
        event.preventDefault()
        const used=Math.min(dy,g.scroll.scrollTop)
        g.scroll.scrollTop-=used;g.y+=used;g.last=g.y
        if(y-g.y<3)return
      }
      if(!g.grip && ((dy<0&&(h>=full-1||(g.scroll?.scrollTop||0)>0))||(!g.scroll||g.scroll.scrollHeight<=g.scroll.clientHeight+1)&&stops.length===1)){g.y=y;return}
      if(Math.abs(dy)<3)return
      el.dataset.dragging='true';delete el.dataset.detent
      cancelAnimationFrame(frame);animating=false;raw=h;el.style.height=original;g.drag=true
    }
    if(event.cancelable)event.preventDefault()
    const now=performance.now(),delta=g.last-y
    g.speed=.45*g.speed+.55*(1000*delta/Math.max(8,now-g.time))
    g.last=y;g.time=now;raw+=delta
    h=raw>full?full+.22*(raw-full):raw<stops[0]?stops[0]+.22*(raw-stops[0]):raw
    paint()
  }
  let suppressUntil=0
  function end(id:number,cancel=false){
    const g=contact;if(!g||g.id!==id)return
    contact=undefined;if(!g.drag)return
    delete el.dataset.dragging;suppressUntil=performance.now()+300
    const speed=performance.now()-g.time<90?g.speed:0
    if(!cancel&&!busy()&&raw<=stops[0]-64){snap(stops[0]);close();return}
    snap(cancel?nearest(h):nearest(raw+.2*speed),cancel?0:speed)
  }
  // Touch events retain the contact across a native scroll boundary. Do not
  // steal taps, horizontal gestures, text editing, or a scroll above its top.
  el.addEventListener('touchstart',e=>{if(e.touches.length!==1){if(contact)end(contact.id,true);return}const t=e.touches[0];begin(t.identifier,t.clientX,t.clientY,e.target)},{...opts,passive:true})
  el.addEventListener('touchmove',e=>{const t=e.touches[0];if(t&&e.touches.length===1)move(t.identifier,t.clientX,t.clientY,e)},{...opts,passive:false})
  for(const type of ['touchend','touchcancel'] as const)el.addEventListener(type,e=>{for(const t of e.changedTouches)end(t.identifier,type==='touchcancel')},opts)
  el.addEventListener('pointerdown',e=>{if(e.pointerType!=='touch'&&e.button===0)begin(e.pointerId,e.clientX,e.clientY,e.target)},opts)
  window.addEventListener('pointermove',e=>{if(e.pointerType!=='touch')move(e.pointerId,e.clientX,e.clientY,e)},opts)
  window.addEventListener('pointerup',e=>{if(e.pointerType!=='touch')end(e.pointerId)},opts)
  window.addEventListener('pointercancel',e=>{if(e.pointerType!=='touch')end(e.pointerId,true)},opts)
  el.addEventListener('click',e=>{if(e.detail&&performance.now()<suppressUntil){e.preventDefault();e.stopImmediatePropagation()}},{...opts,capture:true})
  // At rest focusable controls remain inside the visible scroll region.
  const resize=new ResizeObserver(()=>{if(!animating&&!contact&&target===full&&el.offsetHeight!==full)rescale()})
  el.dataset.springSheet='';measure();snap(full);resize.observe(el)
  window.visualViewport?.addEventListener('resize',rescale,opts)
  reduced.addEventListener('change',()=>{if(animating)snap(target)},opts)
  return ()=>{ac.abort();resize.disconnect();cancelAnimationFrame(frame);el.style.height=original;el.style.removeProperty('transform');mask.style.removeProperty('--sheet-alpha');for(const key of ['springSheet','moving','dragging','detent'])delete el.dataset[key]}
}
