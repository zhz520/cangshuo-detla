<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,onScopeDispose,ref,watch } from 'vue'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { identity,identityImage,submitIdentity,validId } from './identity'
const session=useSession()
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.user,s=>identity(session.tokens.user,s))
const editable=computed(()=>!!data.value?.available && ['NOT_SUBMITTED','DRAFT','REJECTED'].includes(data.value.status))
const name=ref(''),number=ref(''),consent=ref(false),busy=ref(false),issue=ref(''),feedback=ref('')
const statusLabel:Record<string,string>={APPROVED:'已认证',PENDING:'审核中',DRAFT:'填写中',NOT_SUBMITTED:'未认证',REJECTED:'未通过',UNAVAILABLE:'功能未开通'}
function clear(){name.value='';number.value='';consent.value=false;issue.value='';feedback.value=''}
watch(()=>session.tokens.user,clear,{flush:'sync'})
onScopeDispose(clear)
const active=(token:string)=>session.tokens.user===token
async function upload(side:'front'|'back',event:Event){
  const input=event.target as HTMLInputElement, file=input.files?.item(0),token=session.tokens.user
  input.value=''
  if(!file||!token||busy.value||pending.value||!editable.value||data.value?.autoAvailable||!consent.value)return
  issue.value='';feedback.value='';busy.value=true
  try{
    if(!(await identityImage(token,side,file))?.uploaded)throw new Error('未确认照片已上传')
    if(active(token))await reload()
  }catch(err){if(active(token))issue.value=err instanceof Error?err.message:'上传失败'}
  finally{busy.value=false}
}
async function submit(){
  const token=session.tokens.user, config=data.value
  if(!editable.value||busy.value||pending.value||!token||!config||!consent.value)return
  if(!name.value.trim()||!validId(number.value)){issue.value='请填写姓名和有效的身份证号码';return}
  if(!config.autoAvailable&&(!config.hasFrontImage||!config.hasBackImage)){issue.value='请先上传证件正反面';return}
  busy.value=true;issue.value='';feedback.value=''
  try{
    await submitIdentity(token,!!config.autoAvailable,name.value.trim(),number.value.trim().toUpperCase())
    if(active(token)){
      number.value='';await reload()
      if(data.value?.status==='APPROVED')feedback.value='已完成实名认证'
      else if(data.value?.status==='PENDING')feedback.value='已提交人工审核'
    }
  }catch(err){if(active(token))issue.value=err instanceof Error?err.message:'实名请求未确认，请刷新状态'}
  finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" :to="{name:'login',query:{redirect:'/account/identity'}}">登录后实名认证</AccessEntry>
  <LoadFeedback v-else :pending="pending" :error="error" @retry="reload" />
  <section v-if="data" class="card stack">
    <div class="heading review-status">
      <h2>{{ statusLabel[data.status] || '状态待确认' }}</h2>
      <button class="button" :disabled="busy||pending" @click="reload">刷新审核状态</button>
    </div>
    <p v-if="data.reason">{{ data.reason }}</p>
    <dl v-if="data.idNumberMasked || data.reviewNote" class="review-details">
      <div v-if="data.idNumberMasked"><dt>证件号码</dt><dd>{{data.idNumberMasked}}</dd></div>
      <div v-if="data.reviewNote"><dt>审核说明</dt><dd>{{data.reviewNote}}</dd></div>
    </dl>
  </section>
  <form v-if="editable" class="card stack" @submit.prevent="submit">
    <label class="control">真实姓名<input v-model="name" autocomplete="off" maxlength="32" required :disabled="busy"></label>
    <label class="control">身份证号码<input v-model="number" type="password" autocomplete="off" maxlength="18" required :disabled="busy"></label>
    <label class="check"><input v-model="consent" type="checkbox" required :disabled="busy">同意仅为实名认证处理姓名及证件资料</label>
    <RouterLink to="/legal/privacy">隐私政策</RouterLink>
    <template v-if="!data?.autoAvailable">
      <p>人工审核 · 请上传证件两面。</p>
      <label class="control">人像面{{ data?.hasFrontImage?'（已上传）':'' }}<input type="file" accept="image/jpeg,image/png,image/webp" :disabled="!consent||busy||pending" @change="upload('front',$event)"></label>
      <label class="control">国徽面{{ data?.hasBackImage?'（已上传）':'' }}<input type="file" accept="image/jpeg,image/png,image/webp" :disabled="!consent||busy||pending" @change="upload('back',$event)"></label>
    </template>
    <button class="button primary" :disabled="!consent||busy||pending || (!data?.autoAvailable && (!data?.hasBackImage || !data?.hasFrontImage))">{{ data?.autoAvailable?'核验并完成实名':'提交人工审核' }}</button>
  </form>
  <p v-if="issue" role="alert">{{ issue }}</p><p v-if="feedback" role="status">{{ feedback }}</p>
</template>

<style scoped>
.review-details { margin:0; display:grid; gap:var(--ui-space-2); }.review-details div { display:grid; grid-template-columns:5em minmax(0,1fr); gap:var(--ui-space-3); padding-block:var(--ui-space-1); }.review-details dt { color:var(--muted); }.review-details dd { margin:0; overflow-wrap:anywhere; }
.review-status { flex-wrap: wrap; gap: var(--ui-space-2); }
</style>
