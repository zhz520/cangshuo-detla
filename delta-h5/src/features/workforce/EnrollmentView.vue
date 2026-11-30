<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,ref,watch } from 'vue'
import { useRoute } from 'vue-router'
import QRCode from 'qrcode'
import { useSession } from '../../integrations/session'
import { request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import { uploadPublicImage } from '../../shared/publicImage'
import { getAccountSecurity } from '../account/api'
import { wechatAuthorizeUrl } from '../account/wechat'
import { getSitePayment } from '../order/api'
import { mobileH5Url,paymentChannel } from '../order/payment'
import LoadFeedback from '../../shared/LoadFeedback.vue'
const session=useSession(),route=useRoute(),auth=(token:string)=>({role:'user' as const,token})
type Enrollment={registered:boolean;status?:string;rejectReason?:string;depositSatisfied?:boolean}
const inviteKey='delta-h5:enrollment-invitation'
let invite=typeof route.query.invite==='string'?route.query.invite:''
if(!invite && route.query.depositReturn==='1'){
  try{invite=sessionStorage.getItem(inviteKey)??''}catch{}
}
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.user,async signal=>{
  const token=session.tokens.user
  if(invite&&!/^[A-Za-z0-9_-]{8,128}$/.test(invite))throw new Error('入驻邀请格式无效')
  const [state,security,invitation]=await Promise.all([
    request<Enrollment>('/player/apply/status',{...auth(token),signal}),getAccountSecurity(token,signal),
    invite?request<{name?:string}>('/player/invitations/'+invite,{signal}):undefined,
  ])
  return {state,security,invitation}
})
const form=ref({nickname:'',realName:'',gameLevel:'',serviceTypes:'',skillTags:''}),avatar=ref(''),images=ref<string[]>([])
const consent=ref(false),busy=ref(false),issue=ref(''),qr=ref(''),paymentSent=ref(false)
const editable=computed(()=>!!data.value?.security.phoneBound && (!data.value.state.registered || data.value.state.status==='REJECTED'))
const need=computed(()=>data.value?.state.depositSatisfied===false)
const active=(token:string)=>session.tokens.user===token&&route.name==='player-apply'
watch(()=>session.tokens.user,()=>{form.value={nickname:'',realName:'',gameLevel:'',serviceTypes:'',skillTags:''};avatar.value='';images.value=[];consent.value=false;qr.value='';paymentSent.value=false;issue.value=''})
async function attach(which:'avatar'|'proof',event:Event){
  const el=event.target as HTMLInputElement,files=Array.from(el.files??[]),token=session.tokens.user
  el.value=''
  if(!editable.value||need.value||!token||!files.length||busy.value)return
  busy.value=true;issue.value=''
  try{
    for(const file of files.slice(0,which==='avatar'?1:4-images.value.length)){
      const url=await uploadPublicImage('user',token,file)
      if(!active(token))return
      if(which==='avatar')avatar.value=url
      else images.value.push(url)
    }
  }catch(err){if(active(token))issue.value=err instanceof Error?err.message:'上传未确认'}
  finally{busy.value=false}
}
async function pay(){
  const token=session.tokens.user
  if(!token||!editable.value||!need.value||busy.value||paymentSent.value)return
  busy.value=true;issue.value=''
  try{
    const site=await getSitePayment(), channel=paymentChannel(site,navigator.userAgent)
    if(!active(token))return
    if(!channel)throw new Error('未启用可用的微信支付方式')
    paymentSent.value=true
    if(invite){try{sessionStorage.setItem(inviteKey,invite)}catch{}}
    if(channel==='h5'){
      const value=await request<{h5Url:string}>('/pay/player-deposit/h5',{...auth(token),method:'POST',body:{}})
      const back=new URL('/work/player/apply',location.origin);if(invite)back.searchParams.set('invite',invite)
      if(active(token))location.assign(mobileH5Url(value.h5Url,back))
    }else{
      const result=await request<{authorizeUrl:string}>('/pay/player-deposit/official',{...auth(token),method:'POST',body:{scene:'APPLY',invitationToken:invite||undefined}})
      const address=wechatAuthorizeUrl(result.authorizeUrl)
      if(!active(token))return
      if(channel==='official')location.assign(address)
      else{const image=await QRCode.toDataURL(address,{width:560,margin:4});if(active(token))qr.value=image}
    }
  }catch(err){if(active(token))issue.value=err instanceof Error?err.message:'押金支付未确认'}
  finally{busy.value=false}
}
async function update(){
  await reload()
  if(!need.value){qr.value='';paymentSent.value=false}
  else if(paymentSent.value)issue.value='押金尚未确认到账，请不要重复支付。'
}
let device=''
function getDevice(){
  if(device)return device
  try{device=localStorage.getItem('delta-h5:enrollment-device')??''}catch{}
  if(!/^device-[0-9a-f-]{36}$/.test(device)){
    device='device-'+crypto.randomUUID()
    try{localStorage.setItem('delta-h5:enrollment-device',device)}catch{}
  }
  return device
}
async function submit(){
  const token=session.tokens.user
  if(!token||!editable.value||need.value||busy.value||pending.value||!consent.value||!avatar.value||!form.value.nickname.trim()||!form.value.realName.trim())return
  busy.value=true;issue.value=''
  try{
    await request('/player/apply',{...auth(token),method:'POST',body:{...form.value,avatar:avatar.value,proofImages:images.value.join(','),
      invitationToken:invite||undefined,deviceId:getDevice(),privacyAccepted:true}})
    if(active(token)){try{sessionStorage.removeItem(inviteKey)}catch{};form.value.realName='';consent.value=false;await reload()}
  }catch(err){if(active(token)){issue.value=err instanceof Error?err.message:'提交结果未确认，请刷新申请状态';await reload()}}
  finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" :to="{name:'login',query:{redirect:route.fullPath}}">登录后申请入驻</AccessEntry>
  <LoadFeedback v-else :pending="pending&&!data" :error="error" @retry="reload" />
  <template v-if="data">
    <p v-if="data.invitation">入驻邀请：{{ data.invitation.name || '已通过校验' }}</p>
    <section v-if="data.state.registered && data.state.status!=='REJECTED'" class="card stack">
      <h2>{{ data.state.status==='PENDING'?'申请审核中':data.state.status==='ACTIVE'?'已通过审核':'当前账号不可申请' }}</h2>
      <RouterLink v-if="data.state.status==='ACTIVE'" class="button" to="/work/player">进入打手工作台</RouterLink>
      <button class="button" :disabled="busy||pending" @click="reload">刷新申请状态</button>
    </section>
    <template v-else>
      <p v-if="data.state.rejectReason">审核意见：{{ data.state.rejectReason }}</p>
      <RouterLink v-if="!data.security.phoneBound" class="button" to="/account/security">先绑定手机号</RouterLink>
      <section v-else-if="need" class="card stack">
        <h2>入驻押金待到账</h2><p>按微信收银台显示金额支付，到账后填写入驻资料。</p>
        <button v-if="!paymentSent" class="button primary" :disabled="pending||busy" @click="pay">微信缴纳押金</button>
        <img v-if="qr" :src="qr" alt="入驻押金二维码" class="qr">
        <button class="button" :disabled="pending||busy" @click="update">刷新押金状态</button>
      </section>
      <form v-else-if="editable" class="stack" @submit.prevent="submit">
        <section class="card stack" aria-label="入驻资料">
          <h2>入驻资料</h2>
          <label class="control">接单名<input v-model="form.nickname" maxlength="32" :disabled="busy" required></label>
          <label class="control">真实姓名<input v-model="form.realName" maxlength="50" autocomplete="off" :disabled="busy" required></label>
          <label class="control">头像{{ avatar?'（已上传）':'' }}<input type="file" accept="image/jpeg,image/png,image/webp" :disabled="busy" @change="attach('avatar',$event)"></label>
          <p class="muted">绑定手机号：{{ data.security.phone }}</p>
        </section>
        <section class="card stack" aria-label="服务资料">
          <h2>服务资料</h2>
          <label class="control">游戏 ID 或段位<input v-model="form.gameLevel" maxlength="100" :disabled="busy"></label>
          <label class="control">擅长服务<input v-model="form.serviceTypes" maxlength="160" :disabled="busy"></label>
          <label class="control">技能标签<input v-model="form.skillTags" maxlength="160" :disabled="busy"></label>
          <label class="control">证明截图（{{ images.length }}/4）<input type="file" multiple accept="image/jpeg,image/png,image/webp" :disabled="busy||images.length>=4" @change="attach('proof',$event)"></label>
          <button v-for="(_,i) in images" :key="i" type="button" class="button" :disabled="busy" @click="images.splice(i,1)">移除证明 {{ i+1 }}</button>
        </section>
        <div class="card stack">
          <label class="check"><input v-model="consent" type="checkbox" required :disabled="busy">我同意用户协议与隐私政策</label>
          <nav class="cards" aria-label="协议"><RouterLink class="button" to="/legal/terms">用户协议</RouterLink><RouterLink class="button" to="/legal/privacy">隐私政策</RouterLink></nav>
          <button class="button primary" :disabled="busy||pending||!consent||!avatar">提交审核</button>
        </div>
      </form>
    </template>
  </template>
  <p v-if="issue" role="alert">{{ issue }}</p>
</template>
<style scoped>.qr{width:min(100%,280px);justify-self:center}</style>
