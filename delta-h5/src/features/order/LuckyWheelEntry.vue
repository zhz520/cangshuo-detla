<script setup lang="ts">
import { computed,onScopeDispose,ref,shallowRef,useId,watch } from 'vue'
import { useScopedResource } from '../../shared/useScopedResource'
import UiIcon from '../../shared/UiIcon.vue'
import MediaImage from '../../shared/MediaImage.vue'
import { ApiError,positiveId } from '../../integrations/http'
import { drawOrderWheel,getOrderWheel,wheelResultLabel,wheelRotation,type WheelResult } from './luckyWheel'

const props=defineProps<{id:string;token:string}>()
const scope=()=>props.id&&props.token?JSON.stringify([props.id,props.token]):''
const {data,pending,error,reload}=useScopedResource(scope,s=>getOrderWheel(props.id,props.token,s))
const panel=ref<HTMLDialogElement>(), heading=useId()
const localResult=shallowRef<WheelResult>(), result=computed(()=>localResult.value??data.value?.result)
const busy=ref(false),spinning=ref(false),retry=ref(false),needsRecheck=ref(false),problem=ref('')
const angle=ref(0)
let job:AbortController|undefined
let timer:ReturnType<typeof setTimeout>|undefined
const prizes=computed(()=>data.value?.prizes??[])
const chances=computed(()=>data.value?.availableChances??0)
const available=computed(()=>chances.value>0 || !!result.value || retry.value || needsRecheck.value)
const sectors=computed(()=>{
  const n=prizes.value.length
  if (!n) return 'var(--ui-subtle)'
  const stops=prizes.value.map((_,i)=>{
    const tone=i%2===0?'var(--ui-subtle)':'color-mix(in srgb,var(--text) 16%,var(--surface))'
    return tone+' '+i*360/n+'deg '+(i+1)*360/n+'deg'
  })
  return 'conic-gradient('+stops.join(',')+')'
})
const restingRotation=computed(()=>result.value?wheelRotation(prizes.value,result.value.prizeId):undefined)
const landingAngle=computed(()=>restingRotation.value===undefined?0:angle.value || restingRotation.value%360)
const face=computed(()=>prizes.value.map((prize,index)=>{
  const radians=(index+.5)*2*Math.PI/prizes.value.length
  return {prize,index,left:(50+34*Math.sin(radians))+'%',top:(50-34*Math.cos(radians))+'%'}
}))
function finishSpin() { clearTimeout(timer);spinning.value=false }
function dismiss() {
  if (!busy.value && !spinning.value) panel.value?.close()
}
function open() {
  const el=panel.value
  if (available.value && el && !el.open) el.showModal()
}
function reset() {
  job?.abort();finishSpin();panel.value?.close()
  localResult.value=undefined;busy.value=false;retry.value=false;needsRecheck.value=false;angle.value=0;problem.value=''
}
watch(scope,reset,{flush:'sync'})
onScopeDispose(reset)
// 抽奖结果以服务端回执为准，转盘动画只展示已返回的奖品，不在前端决定中奖。
async function draw() {
  if (!panel.value?.open || !props.token || busy.value || spinning.value || result.value || needsRecheck.value || !chances.value) return
  const {signal}=job=new AbortController()
  busy.value=true;problem.value=''
  try {
    const response=await drawOrderWheel(props.id,props.token,signal)
    if(signal.aborted)return
    positiveId(response.recordId)
    if (!response.prizeName || !['COUPON','PHYSICAL','NONE'].includes(response.type))
      throw new Error('Invalid draw receipt')
    localResult.value=response;retry.value=false
    const rotation=wheelRotation(prizes.value,response.prizeId)
    if(rotation!==undefined && !matchMedia('(prefers-reduced-motion: reduce)').matches){
      spinning.value=true
      angle.value=rotation
      timer=setTimeout(finishSpin,1500)
    }
    // The successful POST is the receipt. Keep the visible prize order intact
    // while landing; a new GET could replace it or clear it on error.
  } catch (e) {
    if(signal.aborted)return
    const unknown=!(e instanceof ApiError) || e.code===0 || e.code>=500
    await reconcile(signal,unknown,e instanceof Error ? e.message : '当前无法抽奖，请稍后重试。')
  } finally { if(!signal.aborted)busy.value=false }
}
async function reconcile(signal:AbortSignal,unknown:boolean,rejection='') {
  await reload()
  if(signal.aborted)return
  needsRecheck.value=!!error.value
  retry.value=unknown && !needsRecheck.value && !result.value && chances.value>0
  problem.value=result.value ? '' : needsRecheck.value
    ? '结果暂未确认，请先重新核对本单抽奖资格。'
    : retry.value ? '结果暂未确认。可重试本订单的同一次抽奖，不会重复消耗资格。'
    : !chances.value ? '本订单已无可用抽奖机会。' : rejection
}
async function recheck() {
  if(!needsRecheck.value || busy.value)return
  const {signal}=job=new AbortController()
  busy.value=true
  try { await reconcile(signal,true) }
  finally { if(!signal.aborted)busy.value=false }
}
</script>

<template>
  <section v-if="available || error" class="card stack wheel-entry" aria-label="幸运大转盘">
    <template v-if="available">
      <div class="wheel-entry-copy">
        <UiIcon name="menu-coupon" />
        <div><h2>幸运大转盘</h2><p class="muted">{{ result ? '查看本单抽奖结果' : retry || needsRecheck ? '本单抽奖结果待确认' : '本订单有 '+chances+' 次抽奖机会' }}</p></div>
      </div>
      <button type="button" class="button primary" aria-haspopup="dialog" @click="open">{{ result ? '查看抽奖结果' : retry || needsRecheck ? '核对抽奖结果' : '去抽奖' }}</button>
    </template>
    <button v-else type="button" class="button" :disabled="pending" @click="reload">重试读取抽奖资格</button>
  </section>
  <dialog ref="panel" :aria-labelledby="heading" :aria-busy="busy || spinning || undefined" class="ui-overlay-frame wheel-dialog" data-presentation="center" @cancel.prevent="dismiss">
    <header class="ui-overlay-head">
      <h2 :id="heading" class="ui-overlay-title">{{ data?.activityName || '幸运大转盘' }}</h2>
      <button type="button" autofocus class="button ui-overlay-close" aria-label="关闭转盘" :disabled="busy || spinning" @click="dismiss"><UiIcon name="ui-close"/></button>
    </header>
    <div class="ui-overlay-body stack">
      <template v-if="prizes.length">
        <div class="wheel-display" aria-hidden="true">
          <span v-if="(!result || restingRotation!==undefined)" class="wheel-pointer"></span>
          <div class="wheel-face" :class="{ 'wheel-spinning':spinning }" :style="{ background:sectors, transform:'rotate('+landingAngle+'deg)' }" @transitionend.self="finishSpin">
            <span v-for="{prize,index,left,top} in face" :key="prize.id" class="wheel-index" :style="{left,top}">{{ index+1 }}</span>
            <span class="wheel-center"></span>
          </div>
        </div>
        <ol class="wheel-prizes" aria-label="活动奖品">
          <li v-for="prize in prizes" :key="prize.id">
            <MediaImage v-if="prize.icon" class="wheel-prize-icon" :src="prize.icon" alt="" />
            <span>{{ prize.name }}</span>
          </li>
        </ol>
      </template>
      <p v-if="data?.rules" class="wheel-rules muted">{{ data.rules }}</p>
      <p v-if="result && !spinning" class="wheel-result" role="status"><strong>{{ result.prizeName }}</strong><span>{{ wheelResultLabel(result) }}</span></p>
      <p v-else-if="busy || spinning" role="status">正在确认抽奖结果…</p>
      <p v-else-if="!retry && !needsRecheck && chances>0" class="muted" role="status">可用机会：{{ chances }} 次</p>
      <p v-if="problem" role="alert">{{ problem }}</p>
    </div>
    <footer class="ui-overlay-foot stack">
      <button v-if="needsRecheck" type="button" class="button primary" :disabled="busy" @click="recheck">重新核对抽奖资格</button>
      <button v-else-if="spinning || (!result && (busy || chances>0))" type="button" class="button primary" :disabled="busy || spinning" @click="draw">
        {{ busy || spinning ? '处理中…' : retry ? '重试本次抽奖' : '立即抽奖' }}
      </button>
      <RouterLink class="button" :aria-disabled="busy || spinning || undefined" :tabindex="busy || spinning ? -1 : undefined" :to="{name:'lucky-wheel-records'}"
        @click.capture="($event) => busy || spinning ? $event.preventDefault() : dismiss()">我的中奖记录</RouterLink>
    </footer>
  </dialog>
</template>

<style scoped>
.wheel-entry { min-inline-size:0; }
.wheel-entry-copy { display:flex;align-items:center;gap:var(--ui-space-3); }
.wheel-entry-copy > div { min-inline-size:0; }
.wheel-entry h2 { font-size:var(--ui-font-section); }
.wheel-entry p,.wheel-rules { font-size:var(--ui-font-caption); }
.wheel-dialog { inline-size:min(calc(100% - 2rem),26rem); }
.wheel-dialog .ui-overlay-foot { display:grid;gap:var(--ui-space-2); }
.wheel-dialog .button { min-block-size:var(--ui-touch); }
.wheel-display { display:grid;place-items:center;position:relative;padding-block-start:var(--ui-space-2); }
.wheel-face { inline-size:min(100%,13rem);aspect-ratio:1;position:relative;border:4px solid var(--text);border-radius:50%; }
.wheel-pointer { position:absolute;z-index:1;inset-block-start:0;inline-size:0;block-size:0;border:9px solid transparent;border-block-start:16px solid var(--text); }
.wheel-index,.wheel-center { display:grid;place-items:center;position:absolute;translate:-50% -50%;background:var(--accent);color:var(--on-accent);border-radius:50%; }
.wheel-index { inline-size:1.25rem;aspect-ratio:1;font-size:.6875rem;font-weight:700; }
.wheel-center { inline-size:17%;aspect-ratio:1;inset:50% auto auto 50%;box-shadow:0 0 0 3px var(--surface); }
.wheel-prizes { display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,7rem),1fr));gap:var(--ui-space-2);margin:0;padding-inline-start:1.5rem;font-size:var(--ui-font-caption);overflow-wrap:anywhere; }
.wheel-prize-icon { display:inline-block;vertical-align:middle;inline-size:1.25rem;block-size:1.25rem;margin-inline-end:var(--ui-space-1); }
.wheel-rules { white-space:pre-wrap;overflow-wrap:anywhere; }
.wheel-result { display:grid;gap:var(--ui-space-1);text-align:center;background:var(--ui-subtle);padding:var(--ui-space-3);border-radius:var(--ui-radius-md);overflow-wrap:anywhere; }
.wheel-result span { color:var(--muted);font-size:var(--ui-font-caption); }
[aria-disabled="true"] { opacity:.6;pointer-events:none; }
@media (prefers-reduced-motion:no-preference) {
  .wheel-spinning { transition:transform 1.4s cubic-bezier(.16,.72,.24,1); }
}
</style>
