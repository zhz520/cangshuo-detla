/** Stringers E35 physics (m, k, c). Sample the analytic underdamped response. */
export const quantityMotion = {
  settle: [1,246.7,25.13], roll: [1,273.4,27.12], layout: [1,304.6,30.02],
  pressMs:110, holdMs:420, repeatMs:170, distance:19,
} as const
type Spring=readonly [number,number,number]
export function response(s:Spring,seconds:number) {
  const [m,k,c]=s, a=c/(2*m), w=Math.sqrt(k/m-a*a)
  return 1-Math.exp(-a*seconds)*(Math.cos(w*seconds)+a/w*Math.sin(w*seconds))
}
const reduced=()=>matchMedia('(prefers-reduced-motion: reduce)').matches
function frames(s:Spring, map:(p:number)=>Keyframe) {
  return Array.from({length:37},(_,i)=>map(i===36?1:response(s,i/60)))
}
const clamp=(n:number)=>Math.min(1,Math.max(0,n))
function tilt(t:number){
  return 'translate('+t*2.5+'px,'+Math.abs(t)*1.2+'px) rotate('+t*3.2+'deg) perspective(276px) rotateY('+t*13+'deg) scale('+(1+.022*Math.abs(t))+','+(1-.012*Math.abs(t))+')'
}
/** Decorative layers only; never replace the native input, caret, label or output. */
export function attachQuantity(root:HTMLElement, display:HTMLElement, read:()=>string){
  let last=read(), layers:HTMLElement|null=null, lean:Animation|null=null, generation=0
  const restore=()=>{layers?.remove(); layers=null;display.classList.remove('elastic-ink-hidden')}
  const cancel=()=>{generation++;restore();lean?.cancel();lean=null}
  const media=matchMedia('(prefers-reduced-motion: reduce)')
  media.addEventListener('change',cancel)
  function press(side:number){
    if(reduced())return
    const start=getComputedStyle(root).transform
    lean?.cancel()
    lean=root.animate([{transform:start},{transform:tilt(side)}],{duration:110,easing:'cubic-bezier(.333333,.666667,.666667,1)',fill:'forwards'})
  }
  function release(side:number){
    if(reduced())return
    const progress=Number(lean?.effect?.getComputedTiming().progress??1)
    lean?.cancel()
    lean=root.animate(frames(quantityMotion.settle,p=>({transform:tilt(side*(1-p)*progress)})),600)
  }
  function update(animate=true){
    const next=read(), old=last;last=next
    if(old===next)return
    generation++;restore()
    if(!animate||reduced()||!/^[-]?\d+$/.test(old)||!/^[-]?\d+$/.test(next))return
    const current=generation, d=Number(next)>Number(old)?1:-1
    const box=display.getBoundingClientRect(),parent=root.getBoundingClientRect()
    const css=getComputedStyle(display)
    const wrap=document.createElement('span');wrap.ariaHidden='true';wrap.className='elastic-number-visual'
    Object.assign(wrap.style,{position:'absolute',pointerEvents:'none',overflow:'hidden',inset:'auto',left:(box.left-parent.left)+'px',top:(box.top-parent.top)+'px',width:box.width+'px',height:box.height+'px',font:css.font,color:css.color,fontVariantNumeric:'tabular-nums'})
    root.append(wrap);layers=wrap;display.classList.add('elastic-ink-hidden')
    for(const entering of [false,true]){
      const el=document.createElement('span');el.textContent=entering?next:old;Object.assign(el.style,{position:'absolute',inset:'0',display:'grid',placeItems:'center'});wrap.append(el)
      const animation=el.animate(frames(quantityMotion.roll,p=>({opacity:entering?clamp(p*1.7):clamp(1-p*1.9),transform:'translateY('+(entering?1-p:-p)*d*19+'px) scale('+(entering?.74+.26*clamp(p):1-.26*clamp(p))+')'})),{duration:600,fill:'both'})
      if(entering)animation.onfinish=()=>{if(current===generation)restore()}
    }
  }
  return {press,release,update,cancel,dispose(){cancel();media.removeEventListener('change',cancel)}}
}
