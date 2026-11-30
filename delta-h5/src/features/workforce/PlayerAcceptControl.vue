<script setup lang="ts">
import { computed,nextTick,onScopeDispose,ref,useId,watch } from 'vue'
import { actOrder,challenge,type Challenge,type Id } from './api'
const props=defineProps<{ id:Id;token:string;label?:string;disabled?:boolean }>()
const emit=defineEmits<{ resolved:[success:boolean,message:string];busy:[value:boolean] }>()
const dialog=ref<HTMLDialogElement>(),loading=ref(false),posting=ref(false),value=ref<Challenge>(),code=ref(''),issue=ref('')
const trigger=ref<HTMLButtonElement>()
const formId=useId()
const canAccept=computed(()=>!!props.token&&!props.disabled&&!posting.value&&!loading.value&&!!value.value
  &&(!value.value.required||/^\d{6}$/.test(code.value)))
let job:AbortController|undefined
let generation=0
function deviceId(){
  const key='delta-h5:grab-device'
  let value=''
  try{value=localStorage.getItem(key)??''}catch{}
  if(!/^device-[0-9a-f-]{36}$/.test(value)){
    value='device-'+crypto.randomUUID()
    try{localStorage.setItem(key,value)}catch{}
  }
  return value
}
let device=''
function clearChallenge(){
  job?.abort();job=undefined;loading.value=false
  value.value=undefined;code.value='';issue.value=''
}
function reset(){
  generation++;clearChallenge()
  if(posting.value){posting.value=false;emit('busy',false)}
  dialog.value?.close()
}
watch([()=>props.id,()=>props.token],reset,{flush:'sync'})
onScopeDispose(()=>{
  reset()
  // Refreshing the hall can remove the entire row, including the opener.
  if(trigger.value&&document.activeElement===trigger.value)trigger.value.closest<HTMLElement>('main[tabindex]')?.focus({preventScroll:true})
})
async function refresh(){
  if(!dialog.value?.open||!props.token||props.disabled||posting.value||loading.value)return
  const id=props.id,token=props.token
  job?.abort()
  const controller=job=new AbortController()
  loading.value=true;value.value=undefined;code.value='';issue.value=''
  try{
    device ||=deviceId()
    const result=await challenge(token,id,device,controller.signal)
    if(controller.signal.aborted)return
    if(typeof result.required!=='boolean'||(result.required&&(!result.captchaId||!/^data:image\/png;base64,[a-zA-Z0-9+/=]+$/.test(result.image??''))))
      throw new Error('接单验证码异常')
    value.value=result
  }catch(err){if(!controller.signal.aborted)issue.value=err instanceof Error?err.message:'接单验证失败'}
  finally{if(!controller.signal.aborted)loading.value=false}
}
function open(){
  const el=dialog.value
  if(!el||el.open||!props.token||props.disabled||posting.value)return
  clearChallenge()
  trigger.value?.focus({preventScroll:true})
  el.showModal()
  void refresh()
}
async function accept(){
  const proof=value.value,token=props.token,id=props.id
  if(!dialog.value?.open||!proof||!canAccept.value)return
  const mine=generation, attempted={deviceId:device,captchaId:proof.captchaId,captchaCode:proof.required?code.value:undefined}
  posting.value=true;value.value=undefined;code.value='';emit('busy',true)
  let success=false
  try{await actOrder(token,id,'accept',attempted);success=true}
  catch(err){if(mine===generation)issue.value=err instanceof Error?err.message:'接单结果未确认，请核对订单后重试'}
  finally{
    if(mine===generation&&id===props.id&&token===props.token){
      posting.value=false;emit('busy',false)
      // Re-enable the opener in the DOM before native close restores focus.
      await nextTick()
      if(mine!==generation)return
      dialog.value?.close()
      if(document.activeElement===document.body)trigger.value?.focus({preventScroll:true})
      emit('resolved',success,issue.value)
    }
  }
}
function close(){
  if(posting.value)return
  clearChallenge()
  dialog.value?.close()
}
function closed(){
  // A native close event may be delivered after the same dialog was reopened.
  if(!dialog.value?.open&&!posting.value)clearChallenge()
}
</script>
<template>
  <button ref="trigger" class="button primary" type="button" aria-haspopup="dialog" :disabled="disabled||posting" @click="open">{{ label || '接单' }}</button>
  <dialog ref="dialog" class="ui-overlay-frame" data-presentation="center" aria-label="接单验证"
    :aria-describedby="formId+'-order'" @cancel.prevent="close" @close="closed">
    <header class="ui-overlay-head"><h2 class="ui-overlay-title">确认接单</h2></header>
    <form :id="formId" class="ui-overlay-body stack" @submit.prevent="accept">
      <p :id="formId+'-order'">订单 ID：{{ id }}</p>
      <p v-if="loading" role="status">正在验证…</p>
      <p v-if="posting" role="status">正在接单…</p>
      <p v-if="issue" role="alert">{{ issue }}</p>
      <template v-if="value?.required">
        <img :src="value.image" alt="接单验证码" width="120" height="38">
        <label class="control">接单验证码<input v-model="code" maxlength="6" inputmode="numeric" pattern="[0-9]{6}" placeholder="6 位数字" required></label>
      </template>
      <button v-if="!loading&&!posting&&(!value||value.required)" type="button" class="button" @click="refresh">{{ value ? '换一张' : '重试验证' }}</button>
    </form>
    <footer class="ui-overlay-foot cards">
      <button type="button" class="button" autofocus :disabled="posting" @click="close">取消</button>
      <button type="submit" :form="formId" class="button primary" :disabled="!canAccept">确认接单</button>
    </footer>
  </dialog>
</template>
