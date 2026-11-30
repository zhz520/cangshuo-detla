<script setup lang="ts">
import UiIcon from './UiIcon.vue'
import {initialHomeKey} from '../ssr/initialHome'
import { inject,onMounted,onUnmounted,ref,watch } from 'vue'
import PendingSkeleton from './PendingSkeleton.vue'
import { takeEntryPolicy,takePreparedDisabledHome } from '../app/entryPolicy'
const key='delta-h5:age-confirmed-until'
const validFor=30*86400000
const alreadyOpen=inject(initialHomeKey,undefined)?.takeGate()||takePreparedDisabledHome()
const stage=ref<'loading'|'confirm'|'blocked'|'error'|'open'>(alreadyOpen?'open':'loading')
const emit=defineEmits<{stage:[value:typeof stage.value]}>()
watch(stage,value=>emit('stage',value),{immediate:true,flush:'sync'})
const heading=ref<HTMLElement>()
const panel=ref<HTMLDialogElement>()
let presented=false
let pending=false,policy:boolean|undefined=alreadyOpen?false:undefined,memoryExpiry=0,job:AbortController|undefined
function confirmed(){
  let saved=0
  try{saved=Number(localStorage.getItem(key)||0)}catch{}
  const now=Date.now()
  return Math.max(memoryExpiry,saved)>now
}
function enter(){
  memoryExpiry=Date.now()+validFor
  try{localStorage.setItem(key,String(memoryExpiry))}catch{}
  stage.value='open'
}
async function load(){
  if(pending)return
  pending=true
  const operation=job=new AbortController()
  if(policy===undefined)stage.value='loading'
  try{
    const result=await takeEntryPolicy(operation.signal)
    if(operation.signal.aborted)return
    policy=result?.age_confirmation_enabled==='true'
    if(!policy||confirmed())stage.value='open'
    else if(stage.value!=='blocked')stage.value='confirm'
  }catch{if(!operation.signal.aborted&&policy===undefined)stage.value='error'}
  finally{pending=false}
}
function visible(){if(!document.hidden)void load()}
onMounted(()=>{if(!alreadyOpen)void load();document.addEventListener('visibilitychange',visible)})
onUnmounted(()=>{job?.abort();document.removeEventListener('visibilitychange',visible)})
watch(stage,value=>{
  if(value==='open'){
    if(presented)document.getElementById('content')?.focus({preventScroll:true})
    presented=false
  }else if(panel.value){
    presented=true
    if(!panel.value.open)panel.value.showModal()
    heading.value?.focus({preventScroll:true})
  }
},{flush:'post'})
</script>
<template>
  <slot v-if="stage==='open'" />
  <main v-else class="entry-gate">
    <PendingSkeleton v-if="stage==='loading'" entry class="entry-loading" label="正在加载"/>
    <dialog v-else ref="panel" class="entry-panel" data-presentation="center" aria-labelledby="age-question" @cancel.prevent>
      <header class="entry-heading">
      <UiIcon name="ui-age" :size="24"/>
      <h1 id="age-question" ref="heading" tabindex="-1">{{ stage==='blocked'?'未满 18 岁暂不可进入':stage==='error'?'暂时无法加载，请重试':'您是否已满 18 岁？' }}</h1>
      </header>
      <div class="entry-actions">
        <template v-if="stage==='confirm'">
          <button class="button" type="button" @click="stage='blocked'">未满 18 岁</button>
          <button class="button primary" type="button" @click="enter">已满 18 岁</button>
        </template>
        <button v-else-if="stage==='blocked'" class="button" type="button" @click="stage='confirm'">返回</button>
        <button v-else class="button primary" type="button" @click="load">重新加载</button>
      </div>
    </dialog>
  </main>
</template>
<style scoped>
.entry-gate{min-height:100vh;min-height:100dvh;display:grid;place-items:center;background:var(--bg);padding:var(--ui-gutter)}
.entry-gate:has(.entry-loading){display:block;padding:0}
.entry-panel{overflow:auto;padding:var(--ui-space-5)}
.entry-panel::backdrop{background:var(--bg)}
.entry-heading{display:flex;align-items:center;gap:var(--ui-space-3)}
.entry-panel svg{width:25px;height:25px;flex:none}
.entry-panel h1{font-size:1.3rem;outline:none}
.entry-actions{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,7rem),1fr));gap:var(--ui-space-2);margin-top:var(--ui-space-5)}
.entry-actions button{min-height:46px;font-size:.9375rem;padding-inline:var(--ui-space-2)}
.entry-actions button:only-child{grid-column:1/-1}
</style>
