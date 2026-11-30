<script setup lang="ts">
import { computed,onScopeDispose,ref,watch } from 'vue'
import { ApiError,positiveId,request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import { money } from './checkout'
type Options={eligible:boolean;minAmount:number;maxAmount:number;balance:number;reward?:{amount:number;status:string}}
const props=defineProps<{id:string;token:string}>()
const endpoint=()=>'/order/'+positiveId(props.id)+'/reward'
const auth=()=>({role:'user' as const,token:props.token})
const {data,error,reload}=useScopedResource(()=>props.token&&props.id,signal=>request<Options>(endpoint(),{...auth(),signal}))
const open=ref(false),busy=ref(false),amount=ref(''),note=ref(''),feedback=ref(''),unknown=ref(false)
const labels:Record<string,string>={PAID:'已到账',REVERSAL_PENDING:'冲正处理中',REVERSED:'已冲正退款'}
let job:AbortController|undefined
watch(()=>[props.id,props.token],()=>{job?.abort();open.value=false;feedback.value='';busy.value=false;unknown.value=false;amount.value='';note.value=''},{flush:'sync'})
onScopeDispose(()=>job?.abort())
const valid=computed(()=>{
  try{
    const value=Number(money(amount.value))
    return !!data.value?.eligible && value>=Number(data.value.minAmount) && value<=Number(data.value.maxAmount)
  }catch{return false}
})
const enough=computed(()=>valid.value&&Number(amount.value)<=Number(data.value?.balance))
async function pay(){
  if(!props.token||!valid.value||!enough.value||unknown.value||busy.value)return
  const {signal}=job=new AbortController()
  busy.value=true;feedback.value=''
  try{
    await request(endpoint(),{...auth(),method:'POST',signal,body:{amount:money(amount.value),remark:note.value.trim(),requestId:'reward-'+crypto.randomUUID()}})
    if(signal.aborted)return
    open.value=false;feedback.value='打赏已提交，正在核对账单';await reload()
  }catch(err){
    if(signal.aborted)return
    unknown.value=!(err instanceof ApiError)||err.code===0||err.code>=500
    feedback.value=unknown.value?'打赏结果未确认，请刷新账单，不要重复提交。':err instanceof Error?err.message:'打赏未确认'
    await reload()
  }finally{if(!signal.aborted)busy.value=false}
}
</script>
<template>
  <section v-if="data?.eligible||data?.reward||open||feedback" class="card stack" aria-label="打赏">
    <p v-if="data?.reward" class="price">打赏 ¥{{ data.reward.amount }} · {{ labels[data.reward.status] || data.reward.status }}</p>
    <button v-else-if="data?.eligible && !open && !unknown" type="button" class="button" @click="open=true;amount=String(data.minAmount)">打赏打手</button>
    <form v-if="open&&!data?.reward&&!unknown" class="stack ord-confirm" aria-label="打赏金额确认" @submit.prevent="pay">
      <label class="control">打赏金额（¥{{ data?.minAmount }}–{{ data?.maxAmount }}）<input v-model.trim="amount" inputmode="decimal" maxlength="10" :disabled="busy"></label>
      <label class="control">留言（选填）<textarea v-model="note" maxlength="100" :disabled="busy"></textarea></label>
      <RouterLink v-if="valid&&!enough" class="button" to="/wallet/recharge">余额不足，去充值</RouterLink>
      <div class="ord-actions">
        <button class="button primary" :disabled="!enough||busy">确认余额打赏</button>
        <button type="button" class="button" :disabled="busy" @click="open=false">取消</button>
      </div>
    </form>
    <button v-if="unknown||error" type="button" class="button" :disabled="busy" @click="reload">刷新打赏账单</button>
    <p v-if="feedback&&!data?.reward" role="status">{{ feedback }}</p>
  </section>
</template>
