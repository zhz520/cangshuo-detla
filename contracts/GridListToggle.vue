<script setup lang="ts">
import { ref,watch,onBeforeUnmount } from 'vue'
import { sampled,type LayoutMode } from './grid-list-morph'
const props=defineProps<{modelValue:LayoutMode}>()
const emit=defineEmits<{(e:'update:modelValue',v:LayoutMode):void}>()
const bar=ref<HTMLElement>()
let movement:Animation|undefined, pressure:Animation|undefined
function motionAllowed(el:HTMLElement){return !!el.animate && !matchMedia('(prefers-reduced-motion: reduce)').matches}
watch(()=>props.modelValue,(next,old)=>{
  const el=bar.value
  if(!el || !motionAllowed(el) || !el.offsetWidth){movement?.cancel();return}
  const transform=getComputedStyle(el).transform
  const from=movement && transform!=='none'?new DOMMatrix(transform).m41/el.offsetWidth:Number(old==='list')
  movement?.cancel()
  const end=Number(next==='list')
  movement=el.animate(sampled('control',p=>({transform:`translateX(${100*(from+(end-from)*p)}%)` })),600)
})
function press(e:PointerEvent,down:boolean){
  const el=e.currentTarget as HTMLElement
  if(!motionAllowed(el))return
  const scale=parseFloat(getComputedStyle(el).scale) || 1
  pressure?.cancel()
  pressure=el.animate(sampled('press',p=>({scale:String(scale+((down ? .94 : 1)-scale)*p)})),
    {duration:600,fill:down?'forwards':'none'})
}
onBeforeUnmount(()=>{movement?.cancel();pressure?.cancel()})
</script>
<template><span class="layout-switch" role="group" aria-label="列表显示方式" :data-mode="modelValue">
  <i ref="bar" aria-hidden="true"></i>
  <button v-for="m in (['grid','list'] as const)" :key="m" type="button" :aria-label="m==='grid'?'网格视图':'列表视图'" :aria-pressed="modelValue===m" @pointerdown="press($event,true)" @pointerup="press($event,false)" @pointerleave="press($event,false)" @pointercancel="press($event,false)" @click="modelValue!==m && emit('update:modelValue',m)">
    <svg v-if="m==='grid'" viewBox="0 0 20 20" aria-hidden="true"><path d="M3 3h5v5H3z M12 3h5v5h-5z M3 12h5v5H3z M12 12h5v5h-5z"/></svg>
    <svg v-else viewBox="0 0 20 20" aria-hidden="true"><path d="M3 5h2m3 0h9M3 10h2m3 0h9M3 15h2m3 0h9"/></svg>
  </button>
</span></template>
<style scoped>
.layout-switch{position:relative;display:inline-flex;isolation:isolate;border:1px solid color-mix(in srgb,currentColor 20%,transparent);border-radius:12px;vertical-align:middle;color:inherit}
.layout-switch i{position:absolute;inset:0 auto 0 0;width:50%;border-radius:11px;background:color-mix(in srgb,currentColor 13%,transparent);pointer-events:none}
.layout-switch[data-mode=list] i{transform:translateX(100%)}
.layout-switch button{position:relative;display:grid;place-items:center;min-width:42px;min-height:40px;color:inherit;background:none;border:0;border-radius:11px;cursor:pointer}
.layout-switch button:focus-visible{outline:2px solid currentColor;outline-offset:-3px}
.layout-switch svg{width:18px;height:18px;fill:none;stroke:currentColor;stroke-width:1.65;stroke-linecap:round;stroke-linejoin:round}
@media(pointer:coarse){.layout-switch button{min-width:44px;min-height:44px}}
</style>
