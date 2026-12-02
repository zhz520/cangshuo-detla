<script lang="ts">
let currentPlayer: HTMLAudioElement | undefined
</script>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'

const props=defineProps<{src:string;duration?:number;label:string}>()
const audio=ref<HTMLAudioElement>(), elapsed=ref(0), measured=ref(0), playing=ref(false), loading=ref(false), failed=ref(false)
const total=computed(()=>measured.value || (Number.isFinite(props.duration) && Number(props.duration)>0 ? Number(props.duration) : 0))
const clock=(n:number)=>Math.floor(n/60)+':'+String(Math.floor(n%60)).padStart(2,'0')
let generation=0, seekTarget:number|undefined
function stop(){
  ++generation
  const el=audio.value
  if(el){
    if(currentPlayer===el)currentPlayer=undefined
    el.pause();el.removeAttribute('src');el.load()
  }
  seekTarget=undefined;elapsed.value=0;measured.value=0;playing.value=false;loading.value=false;failed.value=false
}
watch(()=>props.src,stop,{flush:'sync'})
onBeforeUnmount(stop)
function sync(){
  const el=audio.value
  if(!el || !el.getAttribute('src'))return
  if(Number.isFinite(el.duration) && el.duration>0) measured.value=el.duration
  if(seekTarget!==undefined && el.readyState>=1){
    el.currentTime=Math.min(seekTarget,total.value);seekTarget=undefined
  }
  if(seekTarget===undefined && Number.isFinite(el.currentTime))elapsed.value=el.currentTime
}
async function toggle(){
  const el=audio.value
  if(!el)return
  if(playing.value || loading.value){++generation;el.pause();playing.value=false;loading.value=false;return}
  const mine=++generation
  if(currentPlayer!==el){currentPlayer?.pause();currentPlayer=el}
  if(failed.value)el.load()
  failed.value=false;loading.value=true
  try{await el.play()}
  catch{if(mine===generation){loading.value=false;playing.value=false;if(currentPlayer===el && !el.paused)el.pause();if(currentPlayer===el)failed.value=true}}
}
function seek(event:Event){
  const el=audio.value;if(!el||!total.value)return
  const to=Math.max(0,Math.min(total.value,Number((event.target as HTMLInputElement).value)))
  elapsed.value=to;seekTarget=to
  if(el.readyState>=1)sync()
  else if(el.networkState!==el.NETWORK_LOADING){el.preload='metadata';el.load()}
}
function onError(){if(audio.value?.getAttribute('src')){loading.value=false;playing.value=false;failed.value=true}}
</script>
<template>
  <div role="group" :aria-label="label" class="voice-bar" :class="{active:playing&&!loading}">
    <audio ref="audio" :src="src" preload="none" @loadedmetadata="sync" @durationchange="sync" @timeupdate="sync"
      @playing="playing=true;loading=false" @waiting="loading=Boolean(audio && !audio.paused)" @pause="playing=false;loading=false" @ended="playing=false;loading=false;sync()" @error="onError"/>
    <button class="voice-toggle" type="button" :aria-label="playing||loading?'暂停':'播放'" @click="toggle">
      <svg viewBox="0 0 24 24" aria-hidden="true">
        <circle v-if="loading" class="spin" cx="12" cy="12" r="7" fill="none" stroke="currentColor" stroke-width="2" stroke-dasharray="32 12"/>
        <path v-else-if="playing" fill="currentColor" d="M7 5h3.5v14H7zm6.5 0H17v14h-3.5z"/>
        <path v-else fill="currentColor" d="M8 4.8a1 1 0 0 1 1.5-.85l10 7.2a1 1 0 0 1 0 1.7l-10 7.2A1 1 0 0 1 8 19.2z"/>
      </svg>
    </button>
    <div class="wave-track">
      <div class="bars" aria-hidden="true"><i v-for="(h,i) in [28,48,36,68,84,53,73,99,66,42,82,60,36,48,75,94,59,40,68,55,31,47,64,34]" :key="i"
        :class="{played:total>0&&i/24<elapsed/total}" :style="{height:h+'%',animationDelay:-(i%7)*85+'ms'}"/></div>
      <input type="range" min="0" :max="total||1" step="0.1" :value="elapsed" :disabled="!total" aria-label="播放进度"
        :aria-valuetext="clock(elapsed)+' / '+(total?clock(total):'未知')" @input="seek">
    </div>
    <span class="time">{{clock(elapsed)}} / {{total?clock(total):'–:––'}}</span>
    <p v-if="failed" role="status">语音暂时无法播放，点播放可重试。</p>
  </div>
</template>
<style scoped>
.voice-bar{display:grid;grid-template-columns:44px minmax(0,1fr) auto;gap:8px;align-items:center;padding:6px 10px 6px 6px;color:var(--text);background:var(--ui-subtle);border:1px solid var(--line);border-radius:18px;min-width:0}
.voice-bar audio{display:none}.voice-toggle{display:grid;place-items:center;width:44px;height:44px;border:0;border-radius:50%;background:var(--accent);color:var(--on-accent);cursor:pointer}.voice-toggle svg{width:22px;height:22px;transition:transform .16s ease}.voice-toggle:active svg{transform:scale(.88)}
.wave-track{position:relative;height:44px;display:grid;align-items:center}.bars{display:flex;align-items:center;justify-content:space-between;gap:2px;height:23px;pointer-events:none}.bars i{flex:1;max-width:4px;border-radius:4px;background:var(--muted);opacity:.52}.bars i.played{opacity:1;background:var(--accent)}.active .bars i{animation:pulse .68s ease-in-out infinite alternate}.wave-track input{position:absolute;inset:0;opacity:0;width:100%;height:100%;margin:0;cursor:pointer}.wave-track:focus-within{outline:2px solid var(--accent);outline-offset:2px;border-radius:5px}
.time{font-size:.75rem;font-variant-numeric:tabular-nums;white-space:nowrap}.voice-bar p{grid-column:1/-1;margin:0;padding-inline:4px;font-size:.8125rem}
.spin{transform-origin:center;animation:spin .9s linear infinite}@keyframes spin{to{transform:rotate(360deg)}}@keyframes pulse{to{transform:scaleY(.5)}}
@media(prefers-reduced-motion:reduce){.active .bars i,.spin{animation:none}.voice-toggle svg{transition:none}}
</style>
