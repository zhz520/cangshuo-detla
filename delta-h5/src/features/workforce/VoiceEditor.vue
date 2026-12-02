<script setup lang="ts">
import { onScopeDispose,ref,watch } from 'vue'
import VoicePlayerBar from '../../shared/VoicePlayerBar.vue'
import { request } from '../../integrations/http'
import { isLocalImage } from '../../shared/publicImage'
const props=defineProps<{token:string;disabled:boolean;current:string}>()
const emit=defineEmits<{change:[url:string,duration:number];busy:[value:boolean]}>()
const preview=ref(''), issue=ref(''), phase=ref<'idle'|'permission'|'recording'|'ready'|'upload'>('idle')
const supported=!!navigator.mediaDevices?.getUserMedia && typeof MediaRecorder!=='undefined'
let media:MediaStream|undefined, recorder:MediaRecorder|undefined, sample:Blob|undefined
let duration=0, extension='', started=0, generation=0
let timer:ReturnType<typeof setTimeout>|undefined,job:AbortController|undefined
function status(next:typeof phase.value){phase.value=next;emit('busy',next!=='idle')}
function release(){clearTimeout(timer);media?.getTracks().forEach(track=>track.stop());media=undefined}
function discard(){
  generation++;job?.abort()
  if(recorder?.state==='recording')recorder.stop()
  recorder=undefined;release()
  if(preview.value)URL.revokeObjectURL(preview.value)
  preview.value='';sample=undefined;issue.value='';status('idle')
}
function prepare(blob:Blob,ext:string,seconds:number){
  if(blob.size===0 || blob.size>10*1024*1024 || !Number.isFinite(seconds) || seconds<=0 || seconds>60)
    throw new Error('请选择时长不超过 60 秒、体积不超过 10 MB 的语音')
  sample=blob;extension=ext;duration=Math.ceil(seconds);preview.value=URL.createObjectURL(blob);status('ready')
}
async function record(){
  if(!supported||props.disabled||!props.token||phase.value!=='idle')return
  const mine=++generation
  issue.value='';status('permission')
  try{
    const stream=await navigator.mediaDevices.getUserMedia({audio:true})
    if(mine!==generation){stream.getTracks().forEach(track=>track.stop());return}
    media=stream
    const kind=['audio/webm;codecs=opus','audio/mp4','audio/ogg;codecs=opus'].find(type=>MediaRecorder.isTypeSupported(type))
    if(!kind)throw new Error('当前浏览器不支持录音格式，请选择音频文件')
    const active=recorder=new MediaRecorder(stream,{mimeType:kind})
    const chunks:Blob[]=[]
    active.ondataavailable=e=>{if(e.data.size)chunks.push(e.data)}
    active.onstop=()=>{
      if(mine!==generation)return
      const elapsed=Math.min(60,(performance.now()-started)/1000)
      release();recorder=undefined
      try{prepare(new Blob(chunks,{type:kind}),kind.includes('mp4')?'m4a':kind.includes('ogg')?'ogg':'webm',elapsed)}
      catch(err){status('idle');issue.value=err instanceof Error?err.message:'录音不完整'}
    }
    active.onerror=()=>{if(mine===generation){discard();issue.value='录音失败，请重试'}}
    active.start();started=performance.now();status('recording')
    timer=setTimeout(stop,60000)
  }catch(err){if(mine===generation){discard();issue.value=err instanceof DOMException?'未取得麦克风权限，请改用音频文件':err instanceof Error?err.message:'录音失败'}}
}
function stop(){if(recorder?.state==='recording')recorder.stop()}
async function pick(event:Event){
  const input=event.target as HTMLInputElement,file=input.files?.[0]
  input.value=''
  if(!file||props.disabled||!props.token)return
  discard()
  const ext=file.name.split('.').at(-1)?.toLowerCase()??''
  if(!['mp3','m4a','wav','aac','ogg','webm'].includes(ext)||file.size>10*1024*1024){issue.value='请选择不超过 10 MB 的音频文件';return}
  const mine=generation,url=URL.createObjectURL(file)
  const audio=new Audio()
  status('permission')
  try{
    const length=await new Promise<number>((resolve,reject)=>{
      const expiry=setTimeout(()=>reject(new Error('读取音频时长超时')),5000)
      audio.onloadedmetadata=()=>{clearTimeout(expiry);resolve(audio.duration)}
      audio.onerror=()=>{clearTimeout(expiry);reject(new Error('无法播放该音频格式'))}
      audio.preload='metadata';audio.src=url
    })
    if(mine===generation)prepare(file,ext,length)
  }catch(err){if(mine===generation){status('idle');issue.value=err instanceof Error?err.message:'音频不可用'}}
  finally{audio.removeAttribute('src');audio.load();URL.revokeObjectURL(url)}
}
async function upload(){
  if(!sample||!props.token||phase.value!=='ready')return
  const mine=generation,{signal}=job=new AbortController()
  const form=new FormData()
  form.append('file',sample,'voice.'+extension)
  issue.value='';status('upload')
  try{
    const url=await request<unknown>('/common/file/profile-audio',{role:'player',token:props.token,method:'POST',body:form,signal})
    if(mine!==generation)return
    if(!isLocalImage(url))throw new Error('语音上传地址无效')
    emit('change',url,duration);discard()
  }catch(err){if(mine===generation){status('ready');issue.value=err instanceof Error?err.message:'语音上传失败'}}
}
watch(()=>props.token,discard,{flush:'sync'})
onScopeDispose(discard)
</script>
<template>
  <fieldset class="card stack">
    <legend>主页语音</legend>
    <template v-if="phase==='idle'">
      <button v-if="supported" type="button" class="button" :disabled="disabled" @click="record">开始录音</button>
      <label class="control">选择音频文件<input type="file" accept=".mp3,.m4a,.wav,.aac,.ogg,.webm" :disabled="disabled" @change="pick"></label>
      <button v-if="current" type="button" class="button" :disabled="disabled" @click="emit('change','',0)">移除主页语音</button>
    </template>
    <p v-if="phase==='permission'" role="status">正在准备音频…</p>
    <button v-if="phase==='recording'" type="button" class="button" @click="stop">结束录音</button>
    <template v-if="preview">
      <VoicePlayerBar :src="preview" :duration="duration" label="待上传语音试听"/>
      <button type="button" class="button primary" :disabled="phase==='upload'" @click="upload">{{ phase==='upload'?'上传中…':'使用这段语音' }}</button>
    </template>
    <button v-if="phase!=='idle'" type="button" class="button" @click="discard">取消语音操作</button>
    <p v-if="issue" role="alert">{{ issue }}</p>
  </fieldset>
</template>
<style scoped>
fieldset{margin:0}
</style>
