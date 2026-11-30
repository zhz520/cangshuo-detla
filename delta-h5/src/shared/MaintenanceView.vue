<script setup lang="ts">
import { onScopeDispose,ref } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { request } from '../integrations/http'
import RecoveryPanel from './RecoveryPanel.vue'
const router=useRouter(),route=useRoute(),busy=ref(false),message=ref('')
let active:AbortController|undefined
onScopeDispose(()=>active?.abort())
async function check(){
  if(busy.value)return
  const check=new AbortController()
  active=check
  busy.value=true;message.value=''
  try {
    const status=await request<{suspended:boolean;updating:boolean}>('/system/maintenance/status',{signal:check.signal})
    if(check.signal.aborted || route.name!=='maintenance')return
    if(status.suspended===false && status.updating===false)await router.replace('/')
    else message.value='服务暂未恢复'
  }catch{if(!check.signal.aborted)message.value='未能读取服务状态，请重试'}
  finally{if(!check.signal.aborted)busy.value=false}
}
</script>
<template>
  <RecoveryPanel title="服务暂时停止" icon="svc-info">
    <button class="button primary" :disabled="busy" :aria-busy="busy" @click="check">{{ busy?'正在检查…':'检查是否恢复' }}</button>
    <template #feedback><p role="status" aria-live="polite">{{ message }}</p></template>
  </RecoveryPanel>
</template>
