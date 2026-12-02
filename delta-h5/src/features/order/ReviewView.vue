<script setup lang="ts">
import { choice as vChoice } from "../../shared/choice"
import AccessEntry from '../../shared/AccessEntry.vue'
import { onScopeDispose,ref,watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { useSession } from '../../integrations/session'
import { ApiError,positiveId,request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import { uploadPublicImage } from '../../shared/publicImage'
import { getOrder } from './api'
import { profile } from '../workforce/api'
import {markReviewed} from './reviewNotice'
import OrderPhotos from './OrderPhotos.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
const route=useRoute(),router=useRouter(),session=useSession()
const creator=route.name==='review-create',name=route.name,role=creator?'user':'player'
onScopeDispose(session.observeAccount(role))
const orderId=String(route.query.orderId??''),page=ref(1)
type Review={id:number|string;orderId?:number|string;content:string;rating:number;createdAt?:string;images?:string;reply?:string}
const {data,pending,error,reload}=useScopedResource(()=>session.tokens[role]&&route.name===name&&(!creator||String(route.query.orderId)===orderId)?JSON.stringify([session.tokens[role],page.value]):'',
  async signal=>{
    const token=session.tokens[role]
    if(creator)return {order:await getOrder(orderId,token,signal)}
    const player=await profile(token,signal)
    return {page:await request<{records:Review[];pages:number|string}>('/order/review/player/'+positiveId(player.id),
      {role,token,signal,query:{pageNum:page.value,pageSize:20}})}
  })
const rating=ref(5),content=ref(''),images=ref<string[]>([]),busy=ref(false),issue=ref(''),unknown=ref(false)
const anonymous=ref(false)
let generation=0
watch(()=>[session.tokens[role],route.fullPath],()=>{
  generation++;anonymous.value=false;content.value='';images.value=[];rating.value=5;issue.value='';unknown.value=false;busy.value=false
},{flush:'sync'})
async function attach(event:Event){
  const el=event.target as HTMLInputElement,files=Array.from(el.files??[]),token=session.tokens.user
  el.value=''
  const run=generation
  if(!token||!creator||busy.value||unknown.value)return
  busy.value=true;issue.value=''
  try{
    for(const file of files.slice(0,6-images.value.length)){
      const result=await uploadPublicImage('user',token,file)
      if(run!==generation||token!==session.tokens.user||route.name!==name)return
      images.value.push(result)
    }
  }catch(err){if(run===generation)issue.value=err instanceof Error?err.message:'图片上传失败'}
  finally{if(run===generation)busy.value=false}
}
async function save(){
  const token=session.tokens.user,run=generation
  if(!token||busy.value||unknown.value||!content.value.trim()||data.value?.order?.status!=='CONFIRMED')return
  busy.value=true;issue.value=''
  try{
    await request('/order/review',{role:'user',token,method:'POST',body:{
      orderId:positiveId(orderId),rating:rating.value,content:content.value.trim(),images:images.value.join(','),anonymous:anonymous.value,
    }})
    if(run===generation&&token===session.tokens.user&&route.name===name){markReviewed(orderId,token);await router.replace({name:'order',params:{id:orderId}})}
  }catch(err){
    if(run!==generation)return
    unknown.value=!(err instanceof ApiError)||err.code===0||err.code>=500
    issue.value=unknown.value?'评价结果未确认，请先核对订单。':err instanceof Error?err.message:'评价失败'
    await reload()
  }finally{if(run===generation)busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens[role]" :to="creator?{name:'login',query:{redirect:route.fullPath}}:{name:'player-home'}">登录后继续</AccessEntry>
  <LoadFeedback v-else :pending="pending" :error="error" :empty="data?.page?.records.length===0" @retry="reload" />
  <form v-if="data?.order?.status==='CONFIRMED'" class="card ord-sheet ord-fields" @submit.prevent="save">
    <header class="review-grade"><h2>{{ data.order.productName }}</h2>
    <label class="control">评分<select v-choice v-model="rating" :disabled="busy"><option v-for="n in 5" :key="n" :value="n">{{ n }} 分</option></select></label></header>
    <label class="control">评价内容<textarea v-model="content" maxlength="500" rows="4" required :disabled="busy||unknown"></textarea></label>
    <div class="review-identity">
      <label class="check"><input v-model="anonymous" type="checkbox" aria-describedby="review-anonymous-hint" :disabled="busy||unknown">匿名发布</label>
      <p id="review-anonymous-hint" class="ord-metadata">勾选后，不显示你的昵称、头像、会员等级或主页链接。</p>
    </div>
    <label class="control">评价图片（{{ images.length }}/6）<input type="file" multiple accept="image/jpeg,image/png,image/webp" :disabled="busy||unknown||images.length>=6" @change="attach"></label>
    <button v-for="(_,i) in images" :key="i" type="button" class="button" :disabled="busy||unknown" @click="images.splice(i,1)">移除图片 {{ i+1 }}</button>
    <button class="button primary" :disabled="busy||unknown||!content.trim()">提交评价</button>
  </form>
  <p v-else-if="data?.order">订单当前不可评价。</p>
  <p v-if="issue" role="alert">{{ issue }}</p>
  <article v-for="row in data?.page?.records" :key="row.id" class="card stack">
    <header class="heading"><h2>{{ row.rating }} 分</h2><time v-if="row.createdAt" class="muted">{{ row.createdAt }}</time></header>
    <p v-if="row.orderId" class="muted">订单 ID：{{ row.orderId }}</p>
    <p>{{ row.content }}</p>
    <OrderPhotos :images="row.images" label="评价图片"/>
    <p v-if="row.reply" class="ord-note"><strong>回复：</strong>{{ row.reply }}</p>
  </article>
  <div v-if="data?.page && (page>1||Number(data.page.pages)>1)" class="heading">
    <button class="button" :disabled="pending||page<=1" @click="page--">上一页</button>
    <button class="button" :disabled="pending||page>=Number(data.page.pages)" @click="page++">下一页</button>
  </div>
</template>
<style scoped>
article{overflow-wrap:anywhere}
.review-grade{display:grid;grid-template-columns:minmax(0,1fr) minmax(5rem,auto);align-items:center;gap:var(--ui-space-3)}
.review-identity .check{min-block-size:var(--ui-touch)}
</style>
<style src="./order-layout.css"></style>
