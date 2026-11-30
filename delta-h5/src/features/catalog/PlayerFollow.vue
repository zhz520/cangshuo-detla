<script setup lang="ts">
import {ref,watch,onScopeDispose} from 'vue'
import {useRoute} from 'vue-router'
import {useSession} from '../../integrations/session'
import {positiveId,request} from '../../integrations/http'
import {useScopedResource} from '../../shared/useScopedResource'
import UiIcon from '../../shared/UiIcon.vue'
const props=defineProps<{id:string;count?:number}>()
const route=useRoute(),session=useSession(),busy=ref(false),issue=ref(''),updated=ref<number>()
const scope=()=>session.tokens.user&&props.id?JSON.stringify([props.id,session.tokens.user]):''
const path=()=>'/user/follows/'+positiveId(props.id)
const {data,error,pending,reload}=useScopedResource(scope,signal=>request<{following:boolean}>(path()+'/status',{role:'user',token:session.tokens.user,signal}))
let job:AbortController|undefined
watch(scope,()=>{job?.abort();updated.value=undefined;issue.value='';busy.value=false},{flush:'sync'})
onScopeDispose(()=>job?.abort())
async function toggle(){
  if(!data.value||!session.tokens.user||busy.value||pending.value)return
  const {signal}=job=new AbortController()
  busy.value=true;issue.value=''
  try{
    const result=await request<{following:boolean;followerCount?:number}>(path(),{role:'user',token:session.tokens.user,signal,method:data.value.following?'DELETE':'POST'})
    if(!signal.aborted && Number.isSafeInteger(result?.followerCount))updated.value=result.followerCount
  }catch(e){if(!signal.aborted)issue.value=e instanceof Error?e.message:'关注状态未确认'}
  finally{if(!signal.aborted){await reload();if(!signal.aborted)busy.value=false}}
}
</script>
<template>
  <div class="follow">
    <span v-if="(updated??count)!=null" class="follow-count"><UiIcon name="svc-heart" :size="15"/>{{updated??count}} 人关注</span>
    <RouterLink v-if="!session.tokens.user" class="follow-action" :to="{name:'login',query:{redirect:route.fullPath}}"><UiIcon name="svc-heart" :size="18"/><span>关注打手</span></RouterLink>
    <button v-else-if="error" class="button" @click="reload">重试读取关注</button>
    <button v-else class="follow-action" :class="{active:data?.following===true}" :disabled="busy||pending||!data" :aria-pressed="data?.following===true" @click="toggle"><UiIcon name="svc-heart" :size="18"/><span>{{data?.following?'取消关注':'关注打手'}}</span></button>
    <p v-if="issue" role="alert">{{issue}}</p>
  </div>
</template>
<style scoped>
.follow{display:flex;flex-wrap:wrap;gap:var(--ui-space-3);align-items:center}
.follow-count{display:inline-flex;align-items:center;gap:var(--ui-space-1);color:var(--muted);font-size:.8125rem}
.follow-action{display:inline-flex;align-items:center;gap:6px;min-height:var(--ui-touch);padding:0;border:0;background:none;color:var(--text);font-weight:650}
.follow-action.active{color:var(--muted)}
.follow p{flex-basis:100%;margin:0;color:var(--ui-error)}
</style>
