<script setup lang="ts">
import { computed,onBeforeUnmount,ref,watch } from 'vue'
import type { Order } from '../../../../contracts/api-types'
import { useOrderActor } from '../../integrations/session'
import { ApiError } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'
import type { Refund } from './afterSales'
import OrderPhotos from './OrderPhotos.vue'
import { displayPrice } from '../../shared/displayPrice'
import { cancelRefund,mayComplain,orderAction,orderRefunds,orderTimeline,refundLabels } from './afterSales'
const props=defineProps<{order:Order;orderId:string;disabled:boolean}>()
const emit=defineEmits<{refresh:[]}>(),{role,token:actorToken}=useOrderActor()
const scope=()=>actorToken.value ? JSON.stringify([role.value,actorToken.value,props.orderId,props.order.status]) : ''
const history=useScopedResource(scope,s=>orderTimeline(actorToken.value,props.orderId,s,role.value))
const refunds=useScopedResource(scope,s=>orderRefunds(actorToken.value,props.orderId,s,role.value))
type Action='cancel'|'confirm'|'replace'|'refunds'
const selected=ref<Action>(),reason=ref(''),busy=ref(false),unknown=ref(false),issue=ref(''),done=ref('')
const labels={cancel:'取消订单',confirm:'确认服务完成',replace:'申请换人',refunds:'申请退款'}
const eligibleRefund=computed(()=>['PAID','ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED','CONFIRMED','REVIEWED','DISPUTED','ARBITRATED'].includes(props.order.status??'')
  && Array.isArray(refunds.data.value) && !refunds.pending.value && !refunds.error.value &&
  !refunds.data.value.some(item=>['REQUESTED','CS_REVIEWING','CS_REVIEWED','ADMIN_APPROVED','PROCESSING','FAILED'].includes(item.status)))
const available=computed<Action[]>(()=>{
  const list:Action[]=[]
  if(props.order.status==='PENDING_PAYMENT')list.push('cancel')
  if(props.order.status==='COMPLETED')list.push('confirm')
  if(props.order.status==='IN_PROGRESS')list.push('replace')
  if(eligibleRefund.value)list.push('refunds')
  return list
})
watch([role,actorToken],()=>{selected.value=undefined;reason.value='';unknown.value=false;issue.value='';done.value=''})
const cancelTarget=ref<Refund>(), cancelError=ref('')
const mayWithdraw=(item:Refund)=>['REQUESTED','CS_REVIEWING','CS_REVIEWED'].includes(item.status) && item.canCancel===true
watch(scope,()=>{cancelTarget.value=undefined;cancelError.value=''}, {flush:'sync'})
let mounted=true
onBeforeUnmount(()=>{mounted=false;cancelTarget.value=undefined})
function openCancel(item:Refund){
  if(props.disabled || busy.value || refunds.pending.value || !mayWithdraw(item))return
  cancelError.value='';done.value='';issue.value='';cancelTarget.value=item
}
async function confirmCancel(){
  const item=cancelTarget.value, token=actorToken.value, as=role.value, key=scope()
  if(!item || !token || !mayWithdraw(item) || busy.value || props.disabled)return
  busy.value=true;cancelError.value='';done.value='';issue.value=''
  const current=()=>scope()===key && cancelTarget.value===item
  try{
    await refunds.reload()
    if(!current())return
    if(refunds.error.value){cancelError.value='无法核对退款状态，请重试。';return}
    const live=refunds.data.value?.find(v=>String(v.id)===String(item.id))
    if(!live || !mayWithdraw(live)){cancelTarget.value=undefined;issue.value='退款状态已变化，未提交撤销。';return}
    await cancelRefund(token,item.id,as)
    if(current()){cancelTarget.value=undefined;done.value='退款申请已撤销。'}
  }catch(error){
    if(current()){
      cancelTarget.value=undefined
      issue.value=error instanceof ApiError && error.code>0 && error.code<500
        ? error.message : '撤销结果未确认，请核对退款记录，不要重复提交。'
    }
  }finally{
    if(mounted && scope()===key && !cancelTarget.value){emit('refresh');await Promise.all([refunds.reload(),history.reload()])}
    busy.value=false
  }
}
async function submit(){
  const action=selected.value, token=actorToken.value, as=role.value, message=reason.value.trim()
  const active=()=>actorToken.value===token && role.value===as
  if(!action||!token||busy.value||unknown.value||props.disabled||!available.value.includes(action))return
  if(['replace','refunds'].includes(action)&&!message)return
  busy.value=true; issue.value='';done.value='';selected.value=undefined;reason.value=''
  try{
    await orderAction(token,props.orderId,action,message||undefined,as)
    if(active())done.value='操作已提交，请查看最新状态。'
  }catch(err){
    if(active()){
      unknown.value=!(err instanceof ApiError)||err.code===0||err.code>=500
      issue.value=unknown.value?'结果未确认，请先核对订单或售后记录，不要重复提交。':err instanceof Error?err.message:'操作失败'
    }
  }finally{
    if(active()){emit('refresh');await Promise.all([refunds.reload(),history.reload()])}
    busy.value=false
  }
}
</script>
<template>
  <section class="card stack ord-sheet" aria-label="售后服务">
    <h2>售后服务</h2>
    <div v-if="!selected" class="cards">
      <button v-for="key in available" :key="key" class="button" :disabled="busy||unknown||disabled" @click="selected=key;reason=''">{{ labels[key] }}</button>
      <RouterLink v-if="mayComplain(order.status)" class="button" :to="{name:'complaint-create',query:{orderId}}">提交投诉</RouterLink>
      <RouterLink class="button" :to="{name:'complaints'}">投诉记录</RouterLink>
    </div>
    <form v-else class="stack ord-confirm" aria-label="确认售后操作" @submit.prevent="submit">
      <p>{{ selected==='refunds'?'退款由工作人员审核，到账以退款记录为准。':labels[selected]+'？' }}</p>
      <label v-if="selected==='refunds'||selected==='replace'" class="control">原因<textarea v-model="reason" maxlength="500" rows="3" required></textarea></label>
      <div class="ord-actions"><button class="button primary" :disabled="busy||disabled">确认{{ labels[selected] }}</button>
      <button class="button" type="button" :disabled="busy" @click="selected=undefined">返回</button></div>
    </form>
    <p v-if="issue" role="alert">{{ issue }}</p><p v-if="done" role="status">{{ done }}</p>
    <LoadFeedback :pending="refunds.pending.value && !refunds.data.value" :error="refunds.error.value" @retry="refunds.reload" />
    <ol v-if="refunds.data.value?.length" class="ord-records ord-section" aria-label="退款申请记录">
    <li v-for="item in refunds.data.value" :key="item.id" class="stack">
      <strong>{{ refundLabels[item.status] || item.status }}<template v-if="item.amount!=null"> · ¥{{ displayPrice(item.amount) }}</template></strong>
      <time v-if="item.updatedAt || item.createdAt" class="muted">{{ item.updatedAt || item.createdAt }}</time>
      <p v-if="item.reason">申请原因：{{ item.reason }}</p>
      <p v-if="item.publicNote">{{ item.publicNote }}</p>
      <button v-if="mayWithdraw(item)" type="button" class="button" :disabled="disabled||busy||refunds.pending.value" @click="openCancel(item)">撤销退款申请</button>
    </li>
    </ol>
    <ConfirmPrompt :open="!!cancelTarget" title="撤销退款申请？" action-label="确认撤销"
      :description="cancelTarget ? '撤销订单 '+(order.orderNo || orderId)+' 的退款申请 '+(cancelTarget.refundNo || cancelTarget.id)+' 后，本次申请将不再审批。' : ''"
      :busy="busy" :action-disabled="disabled" :error="cancelError" @dismiss="cancelTarget=undefined" @confirm="confirmCancel" />
  </section>
  <section class="card stack ord-sheet">
    <h2>服务进度</h2>
    <LoadFeedback :pending="history.pending.value&&!history.data.value" :error="history.error.value" :empty="history.data.value?.length===0" @retry="history.reload" />
    <ol v-if="history.data.value?.length" class="ord-records" aria-label="服务进度记录">
    <li v-for="item in history.data.value" :key="item.id" class="progress-entry">
      <strong>{{ item.content || item.type }}</strong>
      <p class="muted">{{ item.createdAt }}</p>
      <OrderPhotos :images="item.images" label="进度图片"/>
    </li>
    </ol>
  </section>
</template>
<style scoped>
.progress-entry{position:relative;padding-inline-start:var(--ui-space-3);border-inline-start:2px solid var(--line);overflow-wrap:anywhere}
.progress-entry::before{content:"";position:absolute;inset-inline-start:-4px;top:1.25rem;width:6px;height:6px;border-radius:50%;background:var(--muted)}
</style>
