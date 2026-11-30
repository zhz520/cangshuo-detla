import { flyProductText,readProductText } from './productFlight'
import { shown,picture,type Frame,type Run } from './mediaFrame'

const frame=(box:DOMRect,radius:string)=>({
  left:box.left+'px',top:box.top+'px',width:box.width+'px',height:box.height+'px',borderRadius:radius,
})
export function animate(run: Run, destination: Frame, reduced: MediaQueryList, finish: (run:Run)=>void){
  run.stopSeeking?.()
  const {node:target,box}=destination
  if(!shown(box)||reduced.matches||document.hidden){finish(run);return}
  const layer=document.createElement('div')
  layer.className='shared-media-flight'
  layer.dataset.sharedFlight=run.pair.key
  layer.dataset.sharedDirection=run.pair.to==='hero'?'forward':'back'
  layer.setAttribute('aria-hidden','true')
  const addImage=(media:Frame)=>{
    const img=document.createElement('img')
    img.alt='';img.src=media.url
    img.style.objectFit=media.fit;img.style.objectPosition=media.position
    layer.append(img)
    return img
  }
  const sourceImage=addImage(run.source)
  const painted=(f:Frame)=>{
    if(!['contain','cover'].includes(f.fit)||f.position!=='50% 50%'||!f.naturalWidth||!f.naturalHeight)return
    const scale=(f.fit==='cover'?Math.max:Math.min)(f.box.width/f.naturalWidth,f.box.height/f.naturalHeight)
    const w=f.naturalWidth*scale,h=f.naturalHeight*scale
    return {x:(f.box.width-w)/2,y:(f.box.height-h)/2,w,h}
  }
  const start=painted(run.source),end=painted(destination)
  const continuous=run.source.url===destination.url && start && end
  const differs=destination.url!==run.source.url||destination.fit!==run.source.fit||destination.position!==run.source.position
  const incoming=differs&&!continuous?addImage(destination):undefined
  Object.assign(layer.style,frame(run.source.box,run.source.radius))
  document.body.append(layer)
  run.node=layer;run.target=target;run.visibility=target.style.visibility
  target.style.visibility='hidden'
  if(run.source.node.isConnected){
    run.sourceVisibility=run.source.node.style.visibility
    run.source.node.style.visibility='hidden'
  }
  try {
    if(run.text){
      const textTarget=readProductText(target,true)
      run.stopText=flyProductText(run.pair.key,run.text,textTarget,380)
      // If a newer editorial response replaces the cover, text or layout during flight,
      // reveal the real page immediately rather than handing off to a stale position.
      const check=()=>{
        const next=picture(target,true),prior=destination.box
        if(!next || !target.isConnected || next.url!==destination.url ||
            (['x','y','width','height'] as const).some(k=>Math.abs(next.box[k]-prior[k])>1) ||
            Object.values(textTarget).some(f=>!f.node.isConnected||f.node.textContent!==f.text))finish(run)
      }
      const observer=new MutationObserver(check)
      observer.observe(target.closest('[data-product-presentation]')??target,{subtree:true,childList:true,characterData:true,attributes:true,attributeFilter:['src']})
      run.stopTracking=()=>observer.disconnect()
    }
    run.animation=layer.animate([
      frame(run.source.box,run.source.radius),
      frame(box,destination.radius),
    ],{duration:380,easing:'cubic-bezier(.22,.8,.24,1)',fill:'both'})
    // Blend different crops instead of snapping from a cropped card to a contained hero.
    if(continuous && start && end){
      Object.assign(sourceImage.style,{inset:'auto',left:'0',top:'0',width:end.w+'px',height:end.h+'px',maxWidth:'none',maxHeight:'none',objectFit:'fill',transformOrigin:'0 0'})
      const pose=(v:typeof start)=>'translate('+v.x+'px,'+v.y+'px) scale('+v.w/end.w+')'
      run.fade=sourceImage.animate([{transform:pose(start)},{transform:pose(end)}],{duration:380,easing:'cubic-bezier(.22,.8,.24,1)',fill:'both'})
    }else if(incoming)run.fade=incoming.animate([{opacity:0,offset:0},{opacity:0,offset:.28},{opacity:1}],{duration:380,fill:'both'})
    run.animation.finished.then(()=>finish(run),()=>{finish(run)})
    run.timer=window.setTimeout(()=>finish(run),500)
  } catch {finish(run)}
}
