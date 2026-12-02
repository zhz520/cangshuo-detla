<script setup lang="ts">
import {ref,watch} from 'vue'
import {useScopedResource} from '../../shared/useScopedResource'
import {playerReceipt,receipts,type RewardRole} from './reward'
import RewardReceipt from './RewardReceipt.vue'
const props=defineProps<{token:string;role:RewardRole;orderId?:string}>()
const expanded=ref(false),page=ref(1)
watch(()=>[props.token,props.role,props.orderId],()=>{expanded.value=false;page.value=1},{flush:'sync'})
const {data,error,pending,reload}=useScopedResource(()=>props.token&&(expanded.value||props.orderId)?JSON.stringify([props.token,props.role,props.orderId,page.value]):'',async signal=>{
  if(props.orderId){
    if(props.role!=='player')throw new Error('无权读取')
    const row=await playerReceipt(props.orderId,props.token,signal)
    return {records:row?[row]:[],more:false}
  }
  const result=await receipts(props.role,props.token,page.value,signal)
  return {records:result.records,more:result.current*result.size<result.total}
})
</script>
<template>
  <section v-if="token&&(!orderId||data?.records.length||error)" class="card stack" aria-label="打赏记录">
    <button v-if="!orderId" type="button" class="button" :aria-expanded="expanded" @click="expanded=!expanded">{{ role==='player'?'收到的打赏':'我的打赏支出' }}</button>
    <template v-if="expanded||orderId">
      <p v-if="pending" role="status">正在读取打赏记录</p>
      <button v-if="error" class="button" @click="reload">打赏记录读取失败，重试</button>
      <p v-if="!orderId&&data&&!data.records.length" class="muted">暂无打赏记录</p>
      <RewardReceipt v-for="row in data?.records" :key="row.id" :receipt="row" :role="role"/>
      <div v-if="!orderId&&(page>1||data?.more)" class="heading">
        <button class="button" :disabled="pending||page<=1" @click="page--">上一页打赏</button>
        <button class="button" :disabled="pending||!data?.more" @click="page++">下一页打赏</button>
      </div>
    </template>
  </section>
</template>
