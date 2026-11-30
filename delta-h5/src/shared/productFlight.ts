// Only public editorial fields may bridge a card click. Never seed a price, SKU or purchase state.
export type ProductTeaser = { id?: number|string; name?: string; subtitle?: string; coverImage?: string }
type TextFrame = { node: HTMLElement; box: DOMRect; text: string; font: string; size:string; line:string; color:string }
type Part = 'title'|'subtitle'
export type TextFrames = Partial<Record<Part,TextFrame>>

export function settledBox(node:HTMLElement) {
  const rect=node.getBoundingClientRect()
  const screen=node.closest('.navigation-screen:is([data-motion=detail],[data-motion=back])')
  const dx=screen ? parseFloat(getComputedStyle(screen).left)||0 : 0
  return dx ? new DOMRect(rect.x-dx,rect.y,rect.width,rect.height) : rect
}
export function readProductText(media:HTMLElement,settled=false) {
  const product=media.closest('[data-product-presentation]'), frames:TextFrames={}
  for(const part of ['title','subtitle'] as const){
    const node=product?.querySelector<HTMLElement>(`[data-product-text="${part}"]`)
    if(!node?.textContent)continue
    const box=settled?settledBox(node):node.getBoundingClientRect(),style=getComputedStyle(node)
    if(!box.width||!box.height||box.bottom<=0||box.top>=innerHeight)continue
    frames[part]={node,box,text:node.textContent,font:style.font,size:style.fontSize,line:style.lineHeight,color:style.color}
  }
  return frames
}
export function flyProductText(key:string,from:TextFrames,to:TextFrames,duration:number) {
  const cleanup:Array<()=>void>=[]
  for(const part of ['title','subtitle'] as const){
    const a=from[part],b=to[part]
    if(!a||!b||a.text!==b.text)continue
    const layer=document.createElement('div')
    layer.dataset.productTextFlight=key+':'+part; layer.setAttribute('aria-hidden','true')
    layer.textContent=a.text
    Object.assign(layer.style,{position:'fixed',zIndex:'40',pointerEvents:'none',overflow:'hidden',
      overflowWrap:'anywhere',font:b.font,color:b.color,margin:'0',padding:'0'})
    const frame=(f:TextFrame)=>({left:f.box.x+'px',top:f.box.y+'px',width:f.box.width+'px',height:f.box.height+'px',fontSize:f.size,lineHeight:f.line})
    document.body.append(layer)
    try {
      const effect=layer.animate([frame(a),frame(b)],{duration,easing:'cubic-bezier(.22,.8,.24,1)',fill:'both'})
      const nodes=[a.node,b.node].filter(n=>n.isConnected).map(node=>({node,was:node.style.visibility}))
      nodes.forEach(({node})=>node.style.visibility='hidden')
      cleanup.push(()=>{effect.cancel();layer.remove();nodes.forEach(({node,was})=>node.style.visibility=was)})
    }catch{layer.remove()}
  }
  return ()=>cleanup.forEach(fn=>fn())
}
