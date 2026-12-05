<script setup lang="ts">
import { onBeforeUnmount,ref,useId,watch,watchEffect } from 'vue'
const props=defineProps<{open:boolean;sheet?:boolean;hideTitle?:boolean;title:string;actionLabel:string;description?:string;notice?:string;error?:string;busy?:boolean;actionDisabled?:boolean;returnFocus?:HTMLElement|null}>()
const emit=defineEmits<{confirm:[];dismiss:[]}>()
const panel=ref<HTMLDialogElement>(), heading=useId(), detail=useId()
const snapshot=()=>({title:props.title,action:props.actionLabel,description:props.description,notice:props.notice,error:props.error})
const copy=ref(snapshot())
let opener:HTMLElement|null=null
watchEffect(()=>{if(props.open)copy.value=snapshot()})
watch([panel,()=>props.open],()=>{
  const el=panel.value
  if(!el)return
  if(props.open){
    if(el.open)return
    opener=props.returnFocus??(document.activeElement instanceof HTMLElement?document.activeElement:null)
    el.removeAttribute('aria-hidden');el.inert=false;el.showModal()
  }
  else {if(el.open)el.close();el.inert=true;el.setAttribute('aria-hidden','true')}
},{flush:'post',immediate:true})
function dismiss(){if(props.open&&!props.busy)emit('dismiss')}
function accept(){if(props.open&&!props.busy&&!props.actionDisabled)emit('confirm')}
function closed(){
  if(panel.value?.open)return
  if(opener?.isConnected && document.activeElement===document.body && !document.querySelector('dialog:modal'))opener.focus({preventScroll:true})
  opener=null
}
onBeforeUnmount(()=>{if(panel.value?.open)panel.value.close()})
</script>
<template>
  <dialog ref="panel" class="confirm-prompt ui-overlay-frame" :class="{ 'no-head': hideTitle }" :data-presentation="sheet?'sheet':'center'"
    :aria-labelledby="hideTitle ? undefined : heading" :aria-label="hideTitle ? copy.title : undefined"
    :aria-describedby="copy.description?detail:undefined" :aria-busy="busy || undefined" @cancel.prevent="dismiss" @close="closed">
    <header v-if="!hideTitle" class="ui-overlay-head"><h2 :id="heading" class="ui-overlay-title">{{ copy.title }}</h2></header>
    <div v-if="copy.description || copy.notice || copy.error || $slots.default" class="ui-overlay-body stack">
      <p v-if="copy.description" :id="detail">{{ copy.description }}</p>
      <slot />
      <p v-if="copy.notice" role="status">{{ copy.notice }}</p>
      <p v-if="copy.error" role="alert">{{ copy.error }}</p>
    </div>
    <footer class="ui-overlay-foot cards">
      <button type="button" class="button" :disabled="busy" autofocus @click="dismiss">取消</button>
      <button type="button" class="button primary" :disabled="busy || actionDisabled" @click="accept">{{ copy.action }}</button>
    </footer>
  </dialog>
</template>
<style scoped>
.confirm-prompt.no-head { grid-template-rows: minmax(0, 1fr) auto; }
.confirm-prompt.no-head .ui-overlay-body { grid-row: 1; padding-block: var(--ui-space-5) var(--ui-space-3); }
.confirm-prompt.no-head .ui-overlay-foot.cards { grid-row: 2; }
.confirm-prompt .ui-overlay-foot.cards { grid-row:3;grid-template-columns:minmax(0,.85fr) minmax(0,1.15fr) }
.confirm-prompt[open]:not(:has(.ui-overlay-body)) { grid-template-rows:auto auto }
.confirm-prompt:not(:has(.ui-overlay-body)) .ui-overlay-foot { grid-row:2 }
.confirm-prompt .button { min-height:var(--ui-touch);padding-inline:var(--ui-space-2);border-radius:var(--ui-radius-pill);white-space:normal }
</style>
