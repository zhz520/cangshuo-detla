<script setup lang="ts">
import { nextTick, onScopeDispose, ref, watch } from 'vue'
import UiIcon from '../../shared/UiIcon.vue'
import { useScopedResource } from '../../shared/useScopedResource'
import { withdrawalProof } from './finance'

const props=defineProps<{id:string;token:string;active:boolean}>()
const load=useScopedResource(()=>props.active&&props.token?JSON.stringify([props.id,props.token]):'',
  signal=>withdrawalProof(props.token,props.id,signal))
const url=ref(''), preview=ref<HTMLDialogElement>(), thumb=ref<HTMLButtonElement>(), retryButton=ref<HTMLButtonElement>()
const viewing=ref(false), zoom=ref(1), broken=ref(false)
function clear(){
  viewing.value=false
  if(preview.value?.open)preview.value.close()
  if(url.value)URL.revokeObjectURL(url.value)
  url.value='';zoom.value=1;broken.value=false
}
// The thumbnail and the open viewer share one URL, owned only by this scoped read.
watch(load.data,value=>{clear();if(value)url.value=URL.createObjectURL(value)},{flush:'sync'})
onScopeDispose(clear)
function retry(){broken.value=false;void load.reload()}
function imageError(event:Event){
  const img=event.currentTarget as HTMLImageElement
  if(!img.isConnected || !url.value || img.getAttribute('src')!==url.value)return
  const wasInspecting=viewing.value || document.activeElement===thumb.value
  clear();broken.value=true
  if(wasInspecting)void nextTick(()=>retryButton.value?.focus({preventScroll:true}))
}
function open(){
  const el=preview.value
  if(!props.active || !url.value || !el || el.open)return
  thumb.value?.focus({preventScroll:true})
  viewing.value=true;zoom.value=1;el.showModal()
}
function closed(){
  if(preview.value?.open || !viewing.value)return
  viewing.value=false;zoom.value=1
  if(thumb.value?.isConnected && document.activeElement===document.body)thumb.value.focus({preventScroll:true})
}
</script>
<template>
  <section class="card stack" aria-labelledby="withdraw-proof">
    <h2 id="withdraw-proof">打款凭证</h2>
    <p v-if="load.pending.value" role="status" class="proof-pending">正在加载凭证…</p>
    <div v-else-if="load.error.value||broken" class="stack">
      <p role="alert">{{ load.error.value || '打款凭证暂不可预览，请重试或联系客服' }}</p>
      <button type="button" ref="retryButton" class="button" @click="retry">重试加载凭证</button>
    </div>
    <button v-else-if="url" ref="thumb" type="button" class="proof-thumb" aria-haspopup="dialog" aria-label="预览打款凭证" @click="open">
      <img :src="url" alt="打款凭证缩略图" @error="imageError">
    </button>
    <dialog ref="preview" aria-label="打款凭证预览" class="proof-dialog" data-presentation="media" @close="closed">
      <div class="heading">
        <h2>打款凭证</h2>
        <button type="button" class="icon-button ui-overlay-close" aria-label="关闭打款凭证预览" autofocus @click="preview?.close()"><UiIcon name="ui-close" :size="20"/></button>
      </div>
      <div v-if="viewing && url" class="proof-viewport" tabindex="0" role="region" aria-label="凭证原图滚动区">
        <img :src="url" alt="打款凭证原图" draggable="false" @error="imageError" :style="{width:(zoom*100)+'%'}" />
      </div>
      <div class="proof-zoom" role="group" aria-label="缩放">
        <button type="button" class="button" :disabled="zoom<=1" @click="zoom=Math.max(1,zoom-.5)">缩小</button>
        <span aria-live="polite">{{ Math.round(zoom*100) }}%</span>
        <button type="button" class="button" :disabled="zoom>=3" @click="zoom=Math.min(3,zoom+.5)">放大</button>
      </div>
    </dialog>
  </section>
</template>
<style scoped>
.proof-thumb,.proof-pending{width:100%;border-radius:var(--ui-radius-md);background:var(--ui-subtle)}
.proof-thumb{display:block;border:0;padding:0;overflow:hidden}
.proof-thumb img,.proof-pending{display:block;width:100%;height:clamp(152px,48vw,220px);object-fit:contain}
.proof-pending{display:grid;place-items:center}
.proof-dialog{width:min(620px,calc(100% - var(--ui-space-6)));max-height:min(92dvh,calc(100dvh - env(safe-area-inset-top) - env(safe-area-inset-bottom)));margin:auto;overflow:auto;padding:var(--ui-space-4)}
.proof-dialog[open]{display:flex;flex-direction:column;gap:var(--ui-space-3)}
.proof-dialog .heading,.proof-zoom{flex:none}
.proof-viewport{min-height:0;max-height:62dvh;overflow:auto;overscroll-behavior:contain;background:var(--bg)}
.proof-viewport img{display:block;max-width:none}
.proof-zoom{display:flex;align-items:center;justify-content:center;gap:var(--ui-space-3);flex-wrap:wrap;font-variant-numeric:tabular-nums}
</style>
