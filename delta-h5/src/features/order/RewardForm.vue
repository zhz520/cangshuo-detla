<script setup lang="ts">
import {computed,onScopeDispose,ref,shallowRef,watch} from 'vue'
import {ApiError} from '../../integrations/http'
import {useScopedResource} from '../../shared/useScopedResource'
import {checkAmount,giftOptions,options,quickNotes,rewardIntent,sendReward,type Receipt,type RewardIntent} from './reward'
import RewardReceipt from './RewardReceipt.vue'
const props=defineProps<{id:string;token:string}>()
const {data,error,pending,reload}=useScopedResource(()=>props.token?JSON.stringify([props.token,props.id]):'',s=>options(props.id,props.token,s))
const open=ref(false),busy=ref(false),amount=ref(''),note=ref(''),feedback=ref('')
const uncertain=shallowRef<RewardIntent>(),paid=shallowRef<Receipt>()
const receipt=computed(()=>data.value?.reward??paid.value)
const amountState=computed(()=>data.value?checkAmount(amount.value,data.value):'range')
let job:AbortController|undefined
watch(()=>[props.id,props.token],()=>{job?.abort();open.value=false;busy.value=false;amount.value='';note.value='';feedback.value='';uncertain.value=undefined;paid.value=undefined},{flush:'sync'})
onScopeDispose(()=>job?.abort())
// 未确认打赏结果时保留原请求编号、金额和留言；允许重试的是同一笔打赏意图。
async function pay(){
  if(!props.token||busy.value||pending.value||receipt.value||!data.value?.eligible||(!uncertain.value&&amountState.value!=='ok'))return
  const {signal}=job=new AbortController(),token=props.token,id=props.id
  busy.value=true;feedback.value=''
  let body=uncertain.value
  try{
    body??=await rewardIntent(id,token,amount.value,note.value)
    if(signal.aborted)return
    const result=await sendReward(id,token,body,signal)
    if(signal.aborted)return
    if(!result||String(result.orderId)!==id||!result.status)throw new Error('打赏回执待核对')
    paid.value=result;uncertain.value=undefined;open.value=false
    await reload()
  }catch(err){
    if(signal.aborted)return
    if(body&&(!(err instanceof ApiError)||err.code===0||err.code===408||err.code>=500)){
      uncertain.value=body;feedback.value='打赏结果未确认。请先刷新账单，或按原金额和留言重试。'
    }else{uncertain.value=undefined;feedback.value=err instanceof Error?err.message:'打赏未确认'}
    await reload()
  }finally{if(!signal.aborted)busy.value=false}
}
</script>
<template>
  <section v-if="receipt||data?.eligible||data?.reason||error||feedback" class="card stack reward-form" aria-label="打赏">
    <RewardReceipt v-if="receipt" :receipt="receipt" role="user"/>
    <template v-else>
      <p v-if="data&&!data.eligible" role="status">{{ data.reason }}</p>
      <button v-if="data?.eligible&&!open" type="button" class="button" @click="open=true;amount=String(data.minAmount)">打赏打手</button>
      <form v-if="open&&data?.eligible&&!uncertain" class="stack ord-confirm" aria-label="打赏金额确认" @submit.prevent="pay">
        <p>可用余额 <strong>¥{{ data.balance }}</strong> · 单笔 ¥{{ data.minAmount }}–{{ data.maxAmount }}</p>
        <small v-if="Number(data.feePercent)>0" class="muted">打手收入扣除 {{ data.feePercent }}% 服务费</small>
        <div v-if="giftOptions(data).length" class="choices" role="group" aria-label="礼物金额">
          <button v-for="gift in giftOptions(data)" :key="gift.value" class="button" type="button" :disabled="busy" :aria-pressed="Number(amount)===gift.value" @click="amount=String(gift.value)">{{ gift.name }} ¥{{ gift.value }}</button>
        </div>
        <label class="control">打赏金额（元）<input v-model.trim="amount" inputmode="decimal" maxlength="10" required :disabled="busy"></label>
        <p v-if="amountState==='range'" class="muted">请输入限额内的金额，最多两位小数。</p>
        <div class="choices" role="group" aria-label="快捷留言">
          <button v-for="phrase in quickNotes" :key="phrase" type="button" class="button" :disabled="busy" @click="note=phrase">{{ phrase }}</button>
        </div>
        <label class="control">留言（选填）<textarea v-model="note" maxlength="100" :disabled="busy"/></label>
        <RouterLink v-if="amountState==='balance'" class="button" to="/wallet/recharge">余额不足，去充值</RouterLink>
        <div class="ord-actions">
          <button class="button primary" :disabled="amountState!=='ok'||busy||pending">确认余额打赏</button>
          <button type="button" class="button" :disabled="busy" @click="open=false">取消</button>
        </div>
      </form>
      <p v-if="feedback" role="status">{{ feedback }}</p>
      <p v-if="error" role="alert">{{ error }}</p>
      <button v-if="uncertain||error" type="button" class="button" :disabled="busy||pending" @click="reload">刷新打赏账单</button>
      <button v-if="uncertain&&data?.eligible" type="button" class="button" :disabled="busy||pending" @click="pay">按原请求重试 ¥{{ uncertain.amount }}</button>
    </template>
  </section>
</template>
<style scoped>
.reward-form{min-width:0;overflow-wrap:anywhere}.choices{display:flex;gap:var(--ui-space-2);flex-wrap:wrap}
.choices [aria-pressed=true]{border-color:var(--accent);color:var(--accent);font-weight:700}
</style>
