<script setup lang="ts">
import { onScopeDispose,ref } from 'vue'
import { useRouter } from 'vue-router'
import { useSession } from '../../integrations/session'
import { lookupGuest,bindGuest,validGuest } from './guest'
const router=useRouter(),session=useSession()
const phone=ref(''),lookupCode=ref(''),busy=ref(false),issue=ref('')
let active=true
onScopeDispose(()=>{active=false;phone.value='';lookupCode.value=''})
async function submit(){
  const proof={phone:phone.value.trim(),lookupCode:lookupCode.value.trim()}, user=session.tokens.user
  if(!validGuest(proof)||busy.value)return
  busy.value=true;issue.value=''
  try{
    if(user){
      await bindGuest(user,proof)
      if(!active||session.tokens.user!==user)return
      session.setToken('guest','')
    }else{
      const result=await lookupGuest(proof)
      if(!active||session.tokens.user!==user)return
      if(!result?.token)throw new Error('未取得游客查单凭据')
      session.setToken('guest',result.token)
    }
    await router.replace({name:'orders'})
  }catch(err){if(active)issue.value=err instanceof Error?err.message:'游客订单查询失败'}
  finally{busy.value=false}
}
</script>
<template>
  <form class="card ord-sheet ord-fields" aria-label="订单查找凭证" @submit.prevent="submit">
    <fieldset class="stack lookup-fields"><legend>查单凭证</legend>
    <label class="control">下单手机号<input v-model="phone" type="tel" maxlength="11" autocomplete="off" :disabled="busy" required></label>
    <label class="control">查单码<input v-model="lookupCode" type="password" maxlength="12" autocomplete="off" :disabled="busy" required></label>
    </fieldset>
    <button class="button primary" :disabled="busy||!validGuest({phone,lookupCode})">{{ session.tokens.user?'绑定游客订单到当前账号':'查看游客订单' }}</button>
    <p v-if="issue" role="alert">{{ issue }}</p>
  </form>
</template>
<style scoped>
.lookup-fields{border:0;padding:0;margin:0;min-inline-size:0}
.lookup-fields legend{font-size:var(--ui-font-section);font-weight:700;padding:0 0 var(--ui-space-3)}
</style>
<style src="./order-layout.css"></style>
