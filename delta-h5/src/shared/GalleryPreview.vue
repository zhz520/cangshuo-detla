<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import UiIcon from './UiIcon.vue'
import { safeImage } from './media'

const props=defineProps<{urls:string[];label:string}>()
const dialog=ref<HTMLDialogElement>(), closeButton=ref<HTMLButtonElement>(), stage=ref<HTMLElement>()
const index=ref(0), viewing=ref(false), image=ref<HTMLImageElement>()
const sources=computed(()=>props.urls.map(url=>safeImage(url)))
const photos=computed(()=>sources.value.filter(Boolean))
const current=computed(()=>photos.value[index.value])
const imageState=ref<'loading'|'ready'|'failed'>('loading')
let opener:HTMLElement|null=null
let press:{id:number;x:number;y:number;surround:boolean}|undefined
let surroundTap=false
function cancelPress(){press=undefined;surroundTap=false}

watch(current,()=>{imageState.value='loading'}, {flush:'sync'})
function settle(event:Event){
  const img=image.value
  if(!viewing.value || !img || event.currentTarget!==img || img.getAttribute('src')!==current.value)return
  imageState.value=event.type==='load' && img.naturalWidth>0?'ready':'failed'
}
function retryImage(){
  imageState.value='loading'
  closeButton.value?.focus({preventScroll:true})
}
function open(n:number,trigger?:EventTarget|null){
  const el=dialog.value
  const slot=Math.max(0,Math.min(n,sources.value.length-1))
  if(!el || !sources.value[slot])return
  // open(index) indexes the caller's array, even if an earlier URL was rejected.
  index.value=sources.value.slice(0,slot).filter(Boolean).length
  if(imageState.value==='failed')imageState.value='loading'
  viewing.value=true
  if(el.open)return
  opener=trigger instanceof HTMLElement?trigger:document.activeElement instanceof HTMLElement?document.activeElement:null
  // Pointer activation does not focus buttons in every browser. Native close should
  // return to the actual thumbnail, not whichever control last had keyboard focus.
  if(opener?.isConnected && opener!==document.activeElement)opener.focus({preventScroll:true})
  cancelPress()
  el.showModal()
}
function closed(){
  // A queued close from an earlier opening must not clear the new session.
  if(dialog.value?.open)return
  viewing.value=false;imageState.value='loading';cancelPress()
  if(opener?.isConnected && document.activeElement===document.body)opener.focus({preventScroll:true})
  opener=null
}
function step(by:number){index.value=Math.max(0,Math.min(photos.value.length-1,index.value+by))}
function begin(e:PointerEvent){
  cancelPress()
  if(!e.isPrimary || e.button!==0)return
  const surround=e.target===dialog.value
  if(!surround){
    if(photos.value.length<2 || (e.target!==image.value && e.target!==stage.value))return
    stage.value?.setPointerCapture(e.pointerId)
  }
  press={id:e.pointerId,x:e.clientX,y:e.clientY,surround}
}
function release(e:PointerEvent){
  if(!press || press.id!==e.pointerId)return
  const {x,y,surround}=press,dx=e.clientX-x,dy=e.clientY-y
  press=undefined
  if(surround){
    surroundTap=e.target===dialog.value && Math.hypot(dx,dy)<8
  }else if(Math.abs(dx)>44 && Math.abs(dx)>1.5*Math.abs(dy))step(dx<0?1:-1)
}
function backgroundClick(e:MouseEvent){
  // A synthesized click after a drag can target the common ancestor (the dialog).
  // Only dismiss for a press and release on the surround; consume the click here.
  if(surroundTap && e.target===dialog.value && e.detail>0)dialog.value?.close()
  surroundTap=false
}
watch(photos,(next,previous)=>{
  if(!viewing.value)return
  if(!next.length){dialog.value?.close();return}
  if(next[index.value]===previous[index.value])return
  const keep=next.indexOf(previous[index.value])
  index.value=keep>=0?keep:Math.min(index.value,next.length-1)
})
onBeforeUnmount(()=>{opener=null;cancelPress();if(dialog.value?.open)dialog.value.close()})
defineExpose({open})
</script>

<template>
  <dialog ref="dialog" class="lightbox gallery-preview" data-presentation="media" :aria-label="label+'预览'"
    @close="closed" @keydown.left.prevent="step(-1)" @keydown.right.prevent="step(1)"
    @pointerdown="begin" @pointerup="release" @pointercancel="cancelPress" @click="backgroundClick">
    <header><strong>{{ label }}</strong><form method="dialog">
      <button ref="closeButton" type="submit" class="icon-button ui-overlay-close" aria-label="关闭预览" autofocus><UiIcon name="ui-close" :size="20"/></button>
    </form></header>
    <div ref="stage" class="stage">
      <div v-if="viewing && imageState==='failed'" class="image-recovery">
        <p role="status">原图暂时无法显示</p><button class="button" type="button" @click="retryImage">重新加载图片</button>
      </div>
      <img v-else-if="viewing && current" :key="current" ref="image" :src="current" :alt="label+(index+1)"
        :class="{loaded:imageState==='ready'}" draggable="false" @load="settle" @error="settle">
    </div>
    <div v-if="photos.length>1" class="controls">
      <button type="button" :aria-disabled="index===0" class="button" @click="step(-1)">上一张</button>
      <span aria-live="polite" aria-atomic="true">{{ index+1 }} / {{ photos.length }}</span>
      <button type="button" :aria-disabled="index===photos.length-1" class="button" @click="step(1)">下一张</button>
    </div>
  </dialog>
</template>

<style scoped>
.lightbox{width:min(calc(100% - 2 * var(--ui-gutter)),600px);height:min(78dvh,680px);max-height:calc(100dvh - 2 * var(--ui-gutter));overflow:auto;margin:auto;border:0;border-radius:var(--ui-radius-lg);padding:var(--ui-space-3);background:var(--surface);color:var(--text)}
.lightbox[open]{display:flex;flex-direction:column;gap:var(--ui-space-2)}
.lightbox::backdrop{background:var(--ui-overlay)}
.lightbox header,.controls{display:flex;align-items:center;justify-content:space-between;gap:var(--ui-space-2);flex:none}
.lightbox header strong{overflow-wrap:anywhere}
.stage{display:grid;grid-template:minmax(0,1fr) / minmax(0,1fr);place-items:center;min-height:0;min-width:0;flex:1;background:var(--bg);border-radius:var(--ui-radius-sm);overflow:hidden;touch-action:pan-y pinch-zoom}
.stage img{display:block;width:100%;height:100%;object-fit:contain;user-select:none}
.image-recovery{display:grid;justify-items:center;gap:var(--ui-space-2);max-height:100%;overflow:auto;padding:var(--ui-space-3);text-align:center}
.controls{flex-wrap:wrap}
.controls span{font-variant-numeric:tabular-nums;color:var(--muted)}
.controls [aria-disabled=true]{opacity:.45;cursor:default}
@media (max-width:640px){
  .lightbox{width:100%;max-width:100%;height:100dvh;max-height:100dvh;margin:0 auto;border-radius:0;
    padding:calc(env(safe-area-inset-top) + var(--ui-space-3)) calc(env(safe-area-inset-right) + var(--ui-space-3)) calc(env(safe-area-inset-bottom) + var(--ui-space-3)) calc(env(safe-area-inset-left) + var(--ui-space-3))}
}
</style>
