<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { nextTick,ref,watch } from 'vue'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { applyDepositRefund,cancelDepositRefund,refundContext,statusName,type DepositPayment,type Refund } from './finance'
const session=useSession()
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.player,s=>refundContext(session.tokens.player,s))
const chosen=ref<DepositPayment>(),cancel=ref<Refund>(),reason=ref(''),busy=ref(false),issue=ref('')
watch(()=>session.tokens.player,()=>{chosen.value=undefined;cancel.value=undefined;reason.value='';issue.value=''})
let trigger:HTMLButtonElement|undefined
async function startRefund(payment:DepositPayment,event:MouseEvent){
  if(chosen.value?.paymentId===payment.paymentId){dismiss();return}
  trigger=event.currentTarget as HTMLButtonElement
  chosen.value=payment;reason.value=''
  await nextTick()
  document.getElementById('deposit-refund-reason')?.focus()
}
function dismiss(){chosen.value=undefined;reason.value='';trigger?.focus()}
async function submit(){
  const payment=chosen.value,message=reason.value.trim()
  if(!payment || message.length<5 || !data.value?.payments.some(p=>p.eligible&&p.paymentId===payment.paymentId))return
  chosen.value=undefined;reason.value=''
  await mutate(token=>applyDepositRefund(token,payment.paymentId,message))
}
async function revoke(){
  const item=cancel.value
  if(!item || !data.value?.history.some(p=>p.status==='PENDING'&&p.id===item.id))return
  cancel.value=undefined
  await mutate(token=>cancelDepositRefund(token,item.id))
}
async function mutate(fn:(token:string)=>Promise<unknown>){
  const token=session.tokens.player
  if(!token||busy.value||pending.value)return
  busy.value=true;issue.value=''
  try{await fn(token)}
  catch(err){if(token===session.tokens.player)issue.value=err instanceof Error?err.message:'结果未确认，请查看最新退款记录'}
  finally{if(token===session.tokens.player)await reload();busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <LoadFeedback v-else :pending="pending&&!data" :error="error" @retry="reload" />
  <template v-if="data">
    <section class="card stack">
      <h2>可申请的押金支付单</h2>
      <p>应缴 ¥{{ data.requiredAmount }} · 已缴 ¥{{ data.paidAmount }}</p>
      <p v-if="data.outstandingAmount!=null">待补缴 ¥{{ data.outstandingAmount }}</p>
      <p v-if="!data.payments.length" class="muted">暂无押金支付记录</p>
      <article v-for="p in data.payments" :key="p.paymentId" class="stack">
        <div class="heading"><h3 class="price">¥{{ p.amount }}</h3><span class="muted title">{{ p.paymentNo }}</span></div>
        <p v-if="p.paidAt" class="muted">支付时间：{{ p.paidAt }}</p>
        <p v-if="p.blockReason">{{ p.blockReason }}</p>
        <button v-if="p.eligible" class="button" :aria-expanded="chosen?.paymentId===p.paymentId" :disabled="busy||pending" @click="startRefund(p,$event)">{{ chosen?.paymentId===p.paymentId?'收起退款申请':'申请原路退款' }}</button>
      <form v-if="chosen && chosen.paymentId===p.paymentId && p.eligible" :aria-label="'申请退回支付单 '+p.paymentNo" class="refund-editor stack" @submit.prevent="submit">
        <p>申请退回 ¥{{ chosen.amount }}。客服审核后按原支付渠道退回。</p>
        <label class="control">退款原因<textarea id="deposit-refund-reason" v-model="reason" minlength="5" maxlength="500" rows="3" required></textarea></label>
        <button class="button primary" :disabled="busy||pending||reason.trim().length<5">提交退款申请</button>
        <button class="button" type="button" :disabled="busy" @click="dismiss">取消</button>
      </form>
      </article>

    </section>
    <section class="card stack">
      <h2>退款申请记录</h2>
      <p v-if="!data.history.length" class="muted">暂无申请</p>
      <article v-for="item in data.history" :key="item.id" class="stack">
        <div class="heading"><h3 class="price">¥{{ item.amount }}</h3><span>{{ statusName(item.status) }}</span></div>
        <p v-if="item.refundNo" class="muted">退款申请号：{{ item.refundNo }}</p>
        <p v-if="item.createdAt" class="muted">申请时间：{{ item.createdAt }}</p>
        <p v-if="item.status==='REFUNDED' && item.completedAt" class="muted">退款完成时间：{{ item.completedAt }}</p>
        <p>{{ item.reason }}</p><p v-if="item.reviewNote" class="muted">审核意见：{{ item.reviewNote }}</p>
        <button v-if="item.status==='PENDING' && cancel?.id!==item.id" class="button" :disabled="busy||pending" @click="cancel=item">取消申请</button>
        <div v-if="cancel?.id===item.id" class="cards">
          <button class="button primary" :disabled="busy||pending" @click="revoke">确认取消退款</button>
          <button class="button" :disabled="busy" @click="cancel=undefined">保留申请</button>
        </div>
      </article>
    </section>
    <button class="button" :disabled="busy||pending" @click="reload">刷新退款状态</button>
  </template>
  <p v-if="issue" role="alert">{{ issue }}</p>
</template>
<style scoped>
.refund-editor{border-inline-start:3px solid var(--accent);padding-inline-start:var(--ui-space-3)}
article{min-width:0;overflow-wrap:anywhere}
article+article{padding-block-start:var(--ui-space-3)}
</style>
