<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,ref,watch } from 'vue'
import { useSession } from '../../integrations/session'
import { request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import { imageList,uploadPublicImage } from '../../shared/publicImage'
import { safeImage } from '../../shared/media'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MediaImage from '../../shared/MediaImage.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import VoicePlayerBar from '../../shared/VoicePlayerBar.vue'
import VoiceEditor from './VoiceEditor.vue'
const session=useSession(),auth=(token:string)=>({role:'player' as const,token})
type Homepage={id:number|string;status:string;nickname?:string;avatar?:string;coverImage?:string;introduction?:string;story?:string;albumImages?:string[];voiceUrl?:string;voiceDuration?:number}
type Revision={id:string;status:string;review_note?:string;risk_reason?:string}
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.player,async signal=>{
  const args={...auth(session.tokens.player),signal}
  const [profile,revisions]=await Promise.all([request<Homepage>('/player/profile',args),request<Revision[]>('/player/homepage/revisions',args)])
  return {profile,revisions}
})
const defaults=()=>({nickname:'',avatar:'',coverImage:'',introduction:'',story:'',albumImages:[] as string[],voiceUrl:'',voiceDuration:0})
const form=ref(defaults()),busy=ref(false),issue=ref(''),notice=ref('')
const submitted=ref(false),voiceBusy=ref(false)
const canSave=computed(()=>!!data.value&&!pending.value&&!busy.value&&!voiceBusy.value&&!submitted.value&&!!form.value.nickname.trim())
const statuses:Record<string,string>={PENDING_SYSTEM:'待系统检测',PENDING_REVIEW:'待人工审核',APPROVED:'已通过',REJECTED:'未通过'}
watch(data,value=>{
  const row=value?.profile
  form.value=row?{nickname:row.nickname??'',avatar:row.avatar??'',coverImage:row.coverImage??'',introduction:row.introduction??'',story:row.story??'',
    albumImages:imageList(row.albumImages),voiceUrl:row.voiceUrl??'',voiceDuration:row.voiceDuration??0}:defaults()
})
watch(()=>session.tokens.player,()=>{submitted.value=false;notice.value='';issue.value=''})
async function attach(dest:'avatar'|'coverImage'|'albumImages',event:Event){
  const el=event.target as HTMLInputElement,files=Array.from(el.files??[]),token=session.tokens.player
  el.value=''
  if(!token||!data.value||busy.value||submitted.value)return
  busy.value=true;issue.value=''
  try{
    for(const f of files.slice(0,dest==='albumImages'?9-form.value.albumImages.length:1)){
      const url=await uploadPublicImage('player',token,f)
      if(token!==session.tokens.player)return
      if(dest==='albumImages')form.value.albumImages.push(url)
      else form.value[dest]=url
    }
  }catch(err){issue.value=err instanceof Error?err.message:'上传失败'}finally{busy.value=false}
}
async function save(){
  const token=session.tokens.player
  if(!token||!canSave.value)return
  busy.value=true;issue.value='';notice.value=''
  try{
    await request('/player/homepage',{...auth(token),method:'PUT',body:{...form.value,nickname:form.value.nickname.trim()}})
    if(token===session.tokens.player){submitted.value=true;notice.value='已提交审核，当前主页保留原资料。';await reload()}
  }catch(err){issue.value=err instanceof Error?err.message:'未确认是否提交'}finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <LoadFeedback v-else :pending="pending&&!data" :error="error" @retry="reload" />
  <template v-if="data">
    <section v-if="data.revisions.length" class="card stack">
      <h2>最近审核</h2><article v-for="row in data.revisions.slice(0,3)" :key="row.id"><strong>{{ statuses[row.status] || row.status }}</strong><p>{{ row.review_note || row.risk_reason }}</p></article>
    </section>
    <form class="stack" @submit.prevent="save">
      <section class="card stack" aria-label="打手资料">
        <AvatarImage :src="form.avatar" alt="头像" class="avatar" />
        <label class="control">头像<input type="file" accept="image/jpeg,image/png,image/webp" :disabled="busy||submitted" @change="attach('avatar',$event)"></label>
        <label class="control">昵称<input v-model="form.nickname" maxlength="32" required :disabled="busy||submitted"></label>
      </section>
      <section class="card stack" aria-label="主页展示">
        <h2>主页展示</h2>
        <MediaImage v-if="form.coverImage" :src="form.coverImage" alt="封面" />
        <label class="control">主页封面<input type="file" accept="image/jpeg,image/png,image/webp" :disabled="busy||submitted" @change="attach('coverImage',$event)"></label>
        <label class="control">简介<textarea v-model="form.introduction" maxlength="1000" rows="3" :disabled="busy||submitted"></textarea></label>
        <label class="control">故事<textarea v-model="form.story" maxlength="5000" rows="4" :disabled="busy||submitted"></textarea></label>
        <label class="control">相册（{{ form.albumImages.length }}/9）<input type="file" multiple accept="image/jpeg,image/png,image/webp" :disabled="busy||submitted||form.albumImages.length>=9" @change="attach('albumImages',$event)"></label>
        <div class="cards" v-if="form.albumImages.length">
          <div v-for="(url,i) in form.albumImages" :key="i" class="stack">
            <MediaImage :src="url" :alt="'相册图片 '+(i+1)" />
            <button type="button" class="button" :disabled="busy||submitted" @click="form.albumImages.splice(i,1)">移除图片 {{ i+1 }}</button>
          </div>
        </div>
      </section>
      <VoicePlayerBar v-if="safeImage(form.voiceUrl)" :src="safeImage(form.voiceUrl)" :duration="form.voiceDuration" label="当前表单语音"/>
      <VoiceEditor :token="session.tokens.player" :disabled="busy||submitted||pending" :current="form.voiceUrl"
        @busy="voiceBusy=$event" @change="(url,duration)=>{form.voiceUrl=url;form.voiceDuration=duration}" />
      <button class="button primary" :disabled="!canSave">提交主页审核</button>
      <RouterLink v-if="data.profile.status==='ACTIVE'" class="button" :to="{name:'player',params:{id:data.profile.id}}">查看已发布主页</RouterLink>
      <p v-if="issue" role="alert">{{ issue }}</p><p v-if="notice" role="status">{{ notice }}</p>
    </form>
  </template>
</template>
<style scoped>
.avatar{width:5rem;aspect-ratio:1;border-radius:50%}
audio{max-inline-size:100%}
</style>
