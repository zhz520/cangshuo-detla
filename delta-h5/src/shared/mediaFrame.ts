import { settledBox, type TextFrames } from './productFlight'
export type End='card'|'hero'
export type Frame={node:HTMLElement;box:DOMRect; radius:string; fit:string; position:string; url:string; naturalWidth:number; naturalHeight:number}
export type Pair={key:string;from:End;to:End}
export type Run={text?:TextFrames;stopText?:()=>void;stopTracking?:()=>void;path:string;pair:Pair;source:Frame;timer?:number;stopSeeking?:()=>void;animation?:Animation;fade?:Animation;node?:HTMLElement;target?:HTMLElement;visibility?:string;sourceVisibility?:string}
export function shown(rect:DOMRect){
  return rect.width>0&&rect.height>0&&rect.right>0&&rect.bottom>0&&rect.left<innerWidth&&rect.top<innerHeight
}
export function picture(node?:HTMLElement,settled=false):Frame|undefined{
  if(!node)return
  let box=node.getBoundingClientRect()
  const img=node.querySelector('img')
  if(!shown(box)||!img?.complete||!img.naturalWidth||!img.currentSrc)return
  if(settled){
    box=settledBox(node)
  }
  const rectStyle=getComputedStyle(node),imgStyle=getComputedStyle(img)
  return {node,box,radius:rectStyle.borderRadius,fit:imgStyle.objectFit,position:imgStyle.objectPosition,url:img.currentSrc,naturalWidth:img.naturalWidth,naturalHeight:img.naturalHeight}
}
