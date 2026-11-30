<script setup lang="ts">
import UiIcon from "../../shared/UiIcon.vue"
import { computed,ref } from 'vue'
import { useRoute } from 'vue-router'
import { request,positiveId } from '../../integrations/http'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
const props=defineProps<{id:string;collection:'favorites'|'follows';compact?:boolean}>()
const session=useSession(),route=useRoute(),busy=ref(false),issue=ref('')
const endpoint=()=>'/user/'+props.collection+'/'+positiveId(props.id)
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.user&&/^[1-9]\d{0,18}$/.test(props.id)?JSON.stringify([session.tokens.user,props.id,props.collection]):'',
  signal=>request<{favorite?:boolean;favorited?:boolean;following?:boolean}>(endpoint()+'/status',{role:'user',token:session.tokens.user,signal}))
const selected=computed(()=>props.collection==='favorites'?data.value?.favorited===true:data.value?.following===true)
const label=computed(()=>props.collection==='favorites'?(selected.value?'取消收藏':'收藏商品'):(selected.value?'取消关注':'关注打手'))
async function toggle(){
  const token=session.tokens.user
  if(!token||busy.value||pending.value||!data.value)return
  busy.value=true;issue.value=''
  try{await request(endpoint(),{role:'user',token,method:selected.value?'DELETE':'POST'});if(token===session.tokens.user)await reload()}
  catch(err){issue.value=err instanceof Error?err.message:'操作未确认'}finally{busy.value=false}
}
</script>
<template>
  <button v-if="data && session.tokens.user" class="button" :disabled="busy||pending" :aria-pressed="selected" @click="toggle"><UiIcon v-if="compact" :name="selected?'menu-heart':'svc-heart'"/><span :class="{'visually-hidden':compact}">{{ label }}</span></button>
  <button v-else-if="error && session.tokens.user" class="button" @click="reload">重试读取{{ collection==='favorites'?'收藏':'关注' }}</button>
  <RouterLink v-else-if="!session.tokens.user" class="button" :to="{name:'login',query:{redirect:route.fullPath}}">
    <UiIcon v-if="compact" name="svc-heart"/><span :class="{'visually-hidden':compact}">{{ collection==='favorites'?'收藏商品':'关注打手' }}</span>
  </RouterLink>
  <p v-if="issue&&session.tokens.user" role="alert">{{ issue }}</p>
</template>
