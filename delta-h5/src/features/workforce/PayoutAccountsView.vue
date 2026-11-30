<script setup lang="ts">
import { choice as vChoice } from "../../shared/choice"
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,ref,watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { accountLabel,dropPayout,payoutAccounts,savePayout,uploadPlayerImage,type PayoutAccount } from './finance'
const route=useRoute(),router=useRouter(),session=useSession()
const editing=computed(()=>route.name==='player-account-edit'),id=computed(()=>typeof route.query.id==='string'?route.query.id:'')
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.player,s=>payoutAccounts(session.tokens.player,s))
const selected=computed(()=>data.value?.find(row=>String(row.id)===id.value))
const busy=ref(false),issue=ref(''),remove=ref<PayoutAccount>()
const form=ref<{type:string;accountNo:string;accountName:string;qrcodeUrl:string;isDefault:number}>({type:'ALIPAY',accountNo:'',accountName:'',qrcodeUrl:'',isDefault:0})
watch([selected,id,()=>session.tokens.player],()=>{
  const row=selected.value
  form.value={type:row?.type??'ALIPAY',accountNo:row?.accountNo??'',accountName:row?.accountName??'',qrcodeUrl:row?.qrcodeUrl??'',isDefault:row?.isDefault===1?1:0}
  remove.value=undefined;issue.value=''
},{immediate:true})
async function image(event:Event) {
  const el=event.target as HTMLInputElement,file=el.files?.item(0)
  el.value=''
  const token=session.tokens.player
  if(!file||!token||busy.value)return
  await action(async()=>{
    const url=await uploadPlayerImage(token,file)
    if(!/^\/file\/[a-zA-Z0-9/_\-.]+$/.test(url)||url.includes('..'))throw new Error('上传返回无效')
    if(token===session.tokens.player&&editing.value)form.value.qrcodeUrl=url
  })
}
async function save(){
  const token=session.tokens.player, row=form.value
  if(!token||!data.value||busy.value||(id.value&&!selected.value)||!row.accountName.trim()||!row.accountNo.trim())return
  if(row.type!=='BANK'&&!row.qrcodeUrl){issue.value='请上传收款码';return}
  await action(async()=>{
    await savePayout(token,{...row,id:selected.value?.id,accountName:row.accountName.trim(),accountNo:row.accountNo.trim(),qrcodeUrl:row.type==='BANK'?'':row.qrcodeUrl})
    if(token===session.tokens.player&&editing.value)await router.replace({name:'player-accounts'})
  })
}
async function drop(){
  const token=session.tokens.player,target=remove.value
  if(!token||!target||busy.value)return
  remove.value=undefined
  await action(async()=>{await dropPayout(token,target.id);if(token===session.tokens.player)await reload()})
}
async function action(fn:()=>Promise<void>){
  if(busy.value)return
  busy.value=true;issue.value=''
  try{await fn()}catch(err){issue.value=err instanceof Error?err.message:'操作未确认'}finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <LoadFeedback v-else :pending="pending" :error="error" @retry="reload" />
  <template v-if="data && !editing">
    <RouterLink class="button primary" :to="{name:'player-account-edit'}">新增收款账户</RouterLink>
    <article v-for="row in data" :key="row.id" class="card stack">
      <header class="heading"><h2 class="title">{{ accountLabel(row) }}</h2><strong v-if="row.isDefault===1">默认</strong></header>
      <p v-if="row.identityMatched===true" class="muted">收款姓名已匹配</p><p v-else-if="row.identityMatched===false"><strong>收款姓名未匹配</strong></p>
      <nav class="cards" aria-label="账户操作">
        <RouterLink class="button" :to="{name:'player-account-edit',query:{id:row.id}}">编辑</RouterLink>
        <button v-if="remove?.id!==row.id" class="button" :disabled="busy" @click="remove=row">移除</button>
        <template v-else><button class="button" :disabled="busy" @click="remove=undefined">保留账户</button>
        <button class="button" :disabled="busy" @click="drop">确认移除</button></template>
      </nav>
    </article>
  </template>
  <p v-if="data && editing && id && !selected" role="alert">此收款账户不存在。</p>
  <form v-if="data && editing && (!id || selected)" class="card stack" @submit.prevent="save">
    <h2>{{ selected ? '编辑收款账户' : '新增收款账户' }}</h2>
    <label class="control">收款方式<select v-choice v-model="form.type" :disabled="busy"><option value="ALIPAY">支付宝</option><option value="WECHAT">微信</option><option value="BANK">银行卡</option></select></label>
    <label class="control">收款账号<input v-model="form.accountNo" maxlength="256" autocomplete="off" :disabled="busy" required></label>
    <label class="control">收款姓名<input v-model="form.accountName" maxlength="128" autocomplete="off" :disabled="busy" required></label>
    <label v-if="form.type!=='BANK'" class="control">收款码{{ form.qrcodeUrl?'（已上传）':'' }}<input type="file" accept="image/jpeg,image/png,image/webp" :disabled="busy" @change="image"></label>
    <label class="check"><input type="checkbox" v-model="form.isDefault" :true-value="1" :false-value="0" :disabled="busy">设为默认</label>
    <button class="button primary" :disabled="busy">保存账户</button>
  </form>
  <p v-if="issue" role="alert">{{ issue }}</p>
</template>
