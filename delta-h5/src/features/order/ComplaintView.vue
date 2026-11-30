<script setup lang="ts">
import { choice as vChoice } from "../../shared/choice"
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,onScopeDispose,ref,watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { useOrderActor } from '../../integrations/session'
import { ApiError } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { getOrder } from './api'
import { displayPrice } from '../../shared/displayPrice'
import { mayComplain,appealComplaint,complaintDetail,complaints,createComplaint,readEvidence,uploadEvidence,type Evidence } from './afterSales'
const statusLabels=new Map([
  ['PENDING','待处理'],['PROCESSING','处理中'],['RESOLVED','已解决'],
  ['APPEALING','申诉中'],['APPEAL_RESOLVED','申诉处理完毕'],
])
const resultLabels=new Map([
  ['FULL_REFUND','全额退款'],['PARTIAL_REFUND','部分退款'],['REJECT','驳回投诉'],['REDO','重新服务'],
])
const penalties=new Map([['WARNING','警告'],['FREEZE','冻结账号'],['DEDUCT','扣款']])
const statusText=(code:string)=>statusLabels.get(code)??code
const {role,token:actorToken}=useOrderActor(),route=useRoute(),router=useRouter()
const mode=String(route.name),id=String(route.params.id??''),orderId=String(route.query.orderId??''),page=ref(1)
const creating=mode==='complaint-create',details=mode==='complaint-detail'
const scope=()=>route.name===mode?actorToken.value:''
const {data,pending,error,reload}=useScopedResource(()=>scope()?JSON.stringify([role.value,scope(),page.value]):'',async signal=>{
  const token=actorToken.value
  if(creating)return {order:await getOrder(orderId,token,signal,role.value)}
  if(details)return {detail:await complaintDetail(token,id,signal,role.value)}
  return {page:await complaints(token,page.value,signal,role.value)}
})
const proof=ref<string[]>([]),preview=ref<Record<string,string>>({}),readError=ref<Record<string,boolean>>({})
const appeal=ref(false),content=ref(''),kind=ref('服务质量'),desired=ref('')
const busy=ref(false),issue=ref(''),unknown=ref(false)
const list=computed(()=>[...(data.value?.detail?.attachments??[]),...(data.value?.detail?.appealAttachments??[])])
let reader:AbortController|undefined
const reading=new Set<string>()
function clearImages(){
  reader?.abort();reader=undefined;reading.clear()
  for(const url of Object.values(preview.value)) URL.revokeObjectURL(url)
  preview.value={};readError.value={}
}
function clear(){proof.value=[];content.value='';issue.value='';unknown.value=false;appeal.value=false;clearImages()}
watch(scope,clear,{flush:'sync'})
watch(list,clearImages)
onScopeDispose(clear)
async function view(att:Evidence){
  const token=scope(),key=att.token
  if(!key||!token||att.kind==='UNAVAILABLE'||preview.value[key]||reading.has(key))return
  reader??=new AbortController()
  const signal=reader.signal
  const abort=new AbortController()
  const cancel=()=>abort.abort()
  reading.add(key)
  signal.addEventListener('abort',cancel,{once:true})
  const timer=setTimeout(cancel,14000)
  try {
    const url=await readEvidence(token,att,abort.signal)
    if(signal.aborted||scope()!==token)URL.revokeObjectURL(url)
    else preview.value={...preview.value,[key]:url}
  }catch {if(!signal.aborted&&scope()===token)readError.value={...readError.value,[key]:true}}
  finally{signal.removeEventListener('abort',cancel);clearTimeout(timer);if(!signal.aborted)reading.delete(key)}
}
async function upload(event:Event){
  const token=scope(),as=role.value,input=event.target as HTMLInputElement,files=Array.from(input.files??[])
  input.value=''
  if(!files.length||!token||busy.value||unknown.value)return
  busy.value=true;issue.value=''
  const target=creating?orderId:data.value?.detail?.complaint.orderId
  try {
    if(!target)throw new Error('缺少所属订单')
    for(const file of files.slice(0,6-proof.value.length)){
      const result=await uploadEvidence(token,target,file,as)
      if(scope()!==token)return
      proof.value=[...new Set([...proof.value,result])]
    }
  }catch(err){if(scope()===token)issue.value=err instanceof Error?err.message:'附件上传未确认'}
  finally{busy.value=false}
}
async function submit(){
  const message=content.value.trim(),token=scope(),as=role.value
  if(!message||!token||busy.value||unknown.value||pending.value)return
  if(creating&&!mayComplain(data.value?.order?.status))return
  if(!creating&&(!appeal.value||data.value?.detail?.complaint.status!=='RESOLVED'))return
  busy.value=true;issue.value=''
  try{
    if(creating)await createComplaint(token,{orderId,type:kind.value,content:message,expectedResult:desired.value||null,attachmentIds:proof.value},as)
    else await appealComplaint(token,id,message,proof.value,as)
    if(scope()!==token)return
    clear()
    if(creating)await router.replace({name:'complaints'})
    else await reload()
  }catch(err){
    if(scope()===token){
      unknown.value=!(err instanceof ApiError)||err.code===0||err.code>=500
      issue.value=unknown.value?'结果未确认，请查看投诉记录后再操作。':err instanceof Error?err.message:'操作失败'
    }
  }finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!actorToken" :to="{name:'login',query:{redirect:route.fullPath}}">登录查看投诉</AccessEntry>
  <LoadFeedback v-else :pending="pending" :error="error" :empty="data?.page?.records.length===0" @retry="reload" />
  <template v-if="data?.page">
    <RouterLink v-for="entry in data.page.records" :key="entry.id" :to="{name:'complaint-detail',params:{id:entry.id}}" class="card complaint-row">
      <div class="ord-pair"><strong>{{ entry.type }}</strong><span class="muted">{{ statusText(entry.status) }}</span></div>
      <p>{{ entry.content }}</p><time v-if="entry.createdAt" class="muted">{{ entry.createdAt }}</time>
    </RouterLink>
    <div v-if="page>1 || Number(data.page.pages)>1" class="heading">
      <button class="button" :disabled="pending||page<=1" @click="page--">上一页</button>
      <button class="button" :disabled="pending||page>=Number(data.page.pages)" @click="page++">下一页</button>
    </div>
  </template>
  <section v-if="data?.detail" class="card stack ord-sheet">
    <header class="heading"><h2>{{ data.detail.complaint.type }}</h2><span class="muted">{{ statusText(data.detail.complaint.status) }}</span></header>
    <time v-if="data.detail.complaint.createdAt" class="muted">{{ data.detail.complaint.createdAt }}</time>
    <p class="rich-text">{{ data.detail.complaint.content }}</p>
    <p v-if="data.detail.complaint.expectedResult">期望处理方式：{{ data.detail.complaint.expectedResult }}</p>
    <section v-if="data.detail.complaint.result || data.detail.complaint.resultReason?.trim() || (data.detail.complaint.playerPenalty && data.detail.complaint.playerPenalty!=='NONE') || data.detail.complaint.resolvedAt" class="stack ord-note" aria-label="客服处理">
    <p v-if="data.detail.complaint.result"><strong>处理结果：</strong>{{ resultLabels.get(data.detail.complaint.result) ?? data.detail.complaint.result }}</p>
    <p v-if="data.detail.complaint.resultReason?.trim()" class="rich-text"><strong>处理说明：</strong>{{ data.detail.complaint.resultReason }}</p>
    <p v-if="data.detail.complaint.result && Number(data.detail.complaint.refundAmount)>0">退款金额：¥{{ displayPrice(data.detail.complaint.refundAmount) }}</p>
    <p v-if="data.detail.complaint.playerPenalty && data.detail.complaint.playerPenalty!=='NONE'">处罚措施：{{ penalties.get(data.detail.complaint.playerPenalty) ?? data.detail.complaint.playerPenalty }}</p>
    <p v-if="data.detail.complaint.resolvedAt" class="muted">处理时间：{{ data.detail.complaint.resolvedAt }}</p>
    </section>
    <section v-if="data.detail.complaint.appealResult || data.detail.complaint.appealResolvedAt || data.detail.complaint.appealReason" class="stack ord-section" aria-label="申诉进展">
    <p v-if="data.detail.complaint.appealResult">申诉结果：{{ resultLabels.get(data.detail.complaint.appealResult) ?? data.detail.complaint.appealResult }}</p>
    <p v-if="data.detail.complaint.appealResolvedAt" class="muted">申诉处理时间：{{ data.detail.complaint.appealResolvedAt }}</p>
    <p v-if="data.detail.complaint.appealReason"><strong>申诉原因：</strong>{{ data.detail.complaint.appealReason }}</p>
    </section>
    <article v-for="(att,i) in list" :key="i" class="stack">
      <p v-if="att.kind==='UNAVAILABLE' || !att.token">附件不可预览</p>
      <template v-else>
        <img v-if="preview[att.token]" :src="preview[att.token]" alt="私有投诉附件" class="evidence">
        <button v-else class="button" @click="view(att)">{{ readError[att.token]?'附件不可预览，重试':'查看附件 '+(i+1) }}</button>
      </template>
    </article>
    <button v-if="!appeal && data.detail.complaint.status==='RESOLVED'" class="button" @click="appeal=true">我要申诉</button>
  </section>
  <p v-if="data?.order && !mayComplain(data.order.status)">订单当前不可投诉。</p>
  <form v-if="(data?.order && mayComplain(data.order.status)) || (appeal && data?.detail)" class="card stack ord-fields" @submit.prevent="submit">
    <template v-if="data?.order">
      <h2>{{ data.order.productName }}</h2>
      <div class="complaint-prefs"><label class="control">投诉类型<select v-choice v-model="kind" :disabled="busy">
        <option v-for="item in ['服务质量','服务态度','代练质量','账号安全','违规操作','其他']" :key="item">{{ item }}</option>
      </select></label>
      <label class="control">期望处理方式<select v-choice v-model="desired" :disabled="busy">
        <option value="">未指定</option><option v-for="item in ['退款','重新服务','赔偿','道歉']" :key="item">{{ item }}</option>
      </select></label>
      </div>
    </template>
    <label class="control">{{ creating?'投诉内容':'申诉原因' }}<textarea v-model="content" maxlength="2000" rows="4" required :disabled="busy||unknown"></textarea></label>
    <label class="control">私有图片附件（{{ proof.length }}/6）<input type="file" accept="image/jpeg,image/png,image/webp" multiple :disabled="busy||unknown||proof.length>=6" @change="upload"></label>
    <button v-for="(_,i) in proof" :key="i" class="button" type="button" :disabled="busy||unknown" @click="proof.splice(i,1)">移除附件 {{ i+1 }}</button>
    <button class="button primary" :disabled="busy||unknown||!content.trim()">{{ creating?'提交投诉':'提交申诉' }}</button>
  </form>
  <p v-if="issue" role="alert">{{ issue }}</p>
  <RouterLink v-if="creating || details" :to="{name:'complaints'}" class="button">查看投诉记录</RouterLink>
</template>
<style scoped>
.card{overflow-wrap:anywhere}
.complaint-row{display:grid;gap:var(--ui-space-2)}
.complaint-row time{font-size:var(--ui-font-caption)}
.complaint-prefs{display:grid;gap:var(--ui-space-2);grid-template-columns:repeat(auto-fit,minmax(min(100%,8rem),1fr))}
.evidence{display:block;max-width:100%;max-height:340px;object-fit:contain}
</style>
<style src="./order-layout.css"></style>
