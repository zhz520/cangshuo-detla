<script setup lang="ts">
import UiIcon from "../../shared/UiIcon.vue"
import { computed,onScopeDispose,ref,watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { useSession } from '../../integrations/session'
import { positiveId } from '../../integrations/http'
import { useStorefrontSite } from '../../app/site'
import { contactURL } from '../order/checkout'
import { getCustomerService } from './api'
const props=defineProps<{productId?:string;label?:string;iconOnly?:boolean;withIcon?:boolean;siteRouting?:boolean;chevron?:boolean}>()
const session=useSession(),router=useRouter(),route=useRoute()
const site=useStorefrontSite(()=>!!props.siteRouting)
const external=computed(()=>props.siteRouting?contactURL(site.data.value):undefined)
const busy=ref(false),issue=ref('')
let job:AbortController|undefined
watch(()=>session.tokens.user,()=>{job?.abort();issue.value='';busy.value=false},{flush:'sync'})
onScopeDispose(()=>job?.abort())
async function contact(){
  if(!session.tokens.user||busy.value)return
  const {signal}=job=new AbortController()
  busy.value=true;issue.value=''
  try{
    const current=await getCustomerService(session.tokens.user,signal,props.productId?{productId:positiveId(props.productId)}:{})
    if(!signal.aborted)await router.push({name:'conversation',params:{id:positiveId(current.id)}})
  }catch(err){if(!signal.aborted)issue.value=err instanceof Error?err.message:'连接客服失败'}
  finally{if(!signal.aborted)busy.value=false}
}
</script>
<template>
  <a v-if="external" class="button" :href="external" rel="noreferrer" :aria-label="label || '联系客服'"><UiIcon v-if="iconOnly||withIcon" name="header-headset"/><span :class="{'visually-hidden':iconOnly}">{{ label || '联系客服' }}</span><i v-if="chevron" class="row-chevron" aria-hidden="true"><UiIcon name="ui-next" :size="16"/></i></a>
  <button v-else-if="siteRouting && !site.data.value" class="button" type="button" :disabled="site.pending.value" @click="site.refresh">{{ site.pending.value?'读取客服入口…':'重试客服入口' }}</button>
  <RouterLink v-else-if="!session.tokens.user" class="button" :aria-label="label || '登录后联系客服'" :to="{name:'login',query:{redirect:route.fullPath}}"><UiIcon v-if="iconOnly||withIcon" name="header-headset"/><span :class="{'visually-hidden':iconOnly}">{{ label || '登录后联系客服' }}</span><i v-if="chevron" class="row-chevron" aria-hidden="true"><UiIcon name="ui-next" :size="16"/></i></RouterLink>
  <button v-else class="button" type="button" :disabled="busy" @click="contact" :aria-label="busy?'连接客服中…':label||'联系客服'"><UiIcon v-if="iconOnly||withIcon" name="header-headset"/><span :class="{'visually-hidden':iconOnly}">{{ busy?'连接客服中…':(label || '联系客服') }}</span><i v-if="chevron" class="row-chevron" aria-hidden="true"><UiIcon name="ui-next" :size="16"/></i></button>
  <p v-if="issue" role="alert">{{ issue }}</p>
</template>
