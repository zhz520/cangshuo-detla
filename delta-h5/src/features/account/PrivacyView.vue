<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,ref,watch } from 'vue'
import { useSession } from '../../integrations/session'
import { ApiError,request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
const session=useSession(),auth=(token:string)=>({role:'user' as const,token})
type Kind='CLOSE_ACCOUNT'|'ERASE_IDENTITY'
type PrivacyRequest={id:number|string;kind:Kind;status:string;note?:string;review_note?:string}
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.user,
  signal=>request<PrivacyRequest[]>('/user/privacy/requests',{...auth(session.tokens.user),signal}))
const hasOpen=computed(()=>data.value?.some(row=>row.status==='PENDING')??true)
const kind=ref<Kind>(),note=ref(''),busy=ref(false),issue=ref(''),uncertain=ref(false)
const label=(type:Kind)=>type==='CLOSE_ACCOUNT'?'注销账号':'删除实名资料'
const labels:Record<string,string>={PENDING:'待处理',APPROVED:'已批准',REJECTED:'已驳回'}
watch(()=>session.tokens.user,()=>{kind.value=undefined;note.value='';issue.value='';uncertain.value=false})
async function submit(){
  const token=session.tokens.user, type=kind.value
  if(!type||!token||busy.value||pending.value||hasOpen.value||uncertain.value)return
  busy.value=true;issue.value=''
  try{await request('/user/privacy/requests',{...auth(token),method:'POST',body:{kind:type,note:note.value.trim()}})
    if(token===session.tokens.user){note.value='';kind.value=undefined;await reload()}}
  catch(err){if(token===session.tokens.user){
    uncertain.value=!(err instanceof ApiError)||err.code===0||err.code>=500
    issue.value=uncertain.value?'未确认结果，请核对申请记录。':err instanceof Error?err.message:'提交失败'
    await reload()
  }}finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" to="/login?redirect=/account/privacy">登录后管理隐私</AccessEntry>
  <LoadFeedback v-else :pending="pending&&!data" :error="error" @retry="reload" />
  <template v-if="data">
    <section class="card stack privacy-actions">
      <h2>隐私申请</h2><p>注销需先处理未完成的订单、余额、提现和售后。审核通过后退出登录，必要交易记录仍会保留。</p>
      <template v-if="!kind">
        <button class="button" :disabled="busy||pending||hasOpen||uncertain" @click="kind='ERASE_IDENTITY'">申请删除实名资料</button>
        <button class="button" :disabled="busy||pending||hasOpen||uncertain" @click="kind='CLOSE_ACCOUNT'">申请注销账号</button>
      </template>
      <form v-else class="stack" @submit.prevent="submit">
        <p>确认提交{{ label(kind) }}申请？平台审核后才会执行。</p>
        <label class="control">说明（选填）<textarea v-model="note" maxlength="500" rows="3" :disabled="busy"></textarea></label>
        <div class="cards">
          <button class="button" type="button" :disabled="busy" @click="kind=undefined">取消</button>
          <button class="button primary" :disabled="busy||pending||hasOpen||uncertain">确认提交申请</button>
        </div>
      </form>
      <p v-if="issue" role="alert">{{ issue }}</p>
    </section>
    <section class="card stack history">
      <div class="heading"><h2>申请记录</h2><button class="button" :disabled="busy||pending" @click="reload">刷新</button></div>
      <p v-if="!data.length" class="empty">暂无申请</p>
      <article v-for="row in data" :key="row.id" class="stack">
        <h3>{{ label(row.kind) }} · {{ labels[row.status] || row.status }}</h3>
        <p v-if="row.note">{{ row.note }}</p><p v-if="row.review_note">{{ row.review_note }}</p>
      </article>
    </section>
  </template>
</template>
<style scoped>
.privacy-actions > button { text-align:start; justify-content:start; color:var(--ui-error); background:var(--ui-subtle); border:0; border-radius:var(--ui-radius-md); }
.history article + article { padding-block-start:var(--ui-space-3); }
</style>
