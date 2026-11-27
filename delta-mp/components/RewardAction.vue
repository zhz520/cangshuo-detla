<template>
  <view class="reward-action">
    <view v-if="options?.eligible" class="reward-button" @click="open">打赏打手</view>
    <view v-else-if="options?.reward" class="reward-status">打赏 ¥{{ Number(options.reward.amount).toFixed(2) }} · {{ statusText[options.reward.status] || options.reward.status }}</view>
    <view v-if="visible" class="reward-mask" @click="close"><view class="reward-dialog" @click.stop>
      <text class="title">打赏打手</text><text class="hint">余额支付 · 每单限一次 · {{ options.minAmount }}～{{ options.maxAmount }} 元</text>
      <view class="presets"><view v-for="value in presets" :key="value" :class="{selected:Number(amount)===value}" @click="setAmount(value)">¥{{ value }}</view></view>
      <input :value="amount" type="digit" maxlength="8" class="input" placeholder="自定义金额（元）" @input="onAmountInput" />
      <textarea v-model="remark" maxlength="200" class="remark" placeholder="说句感谢的话（选填）" />
      <text class="hint">可用余额 ¥{{ Number(options.balance||0).toFixed(2) }} · 打手实收 ¥{{ netAmount }}</text>
      <text v-if="error" class="error">{{ error }}</text>
      <view v-if="Number(amount)>Number(options.balance)" class="recharge" @click="recharge">余额不足，去充值</view>
      <view class="buttons"><button :disabled="busy" @click="close">取消</button><button class="confirm" :disabled="busy" @click="submit">{{ busy?'支付中...':'确认打赏' }}</button></view>
    </view></view>
  </view>
</template>
<script setup>
import { ref, computed, watch } from 'vue'
import { getRewardOptions, payReward } from '@/api/reward'
const props=defineProps({orderId:[Number,String],refreshKey:Number,autoOpen:Boolean})
const options=ref(null),visible=ref(false),busy=ref(false),amount=ref(''),remark=ref(''),error=ref('')
const statusText={PAID:'已到账',REVERSAL_PENDING:'冲正处理中',REVERSED:'已冲正退款'}
const presets=computed(()=>[5,10,20].filter(v=>v>=Number(options.value?.minAmount)&&v<=Number(options.value?.maxAmount)))
const netAmount=computed(()=>Math.max(0,Number(amount.value||0)*(1-Number(options.value?.feePercent||0)/100)).toFixed(2))
let requestId='',opened=false
function newRequest(){requestId=''}
function onAmountInput(e){amount.value=e.detail.value;newRequest()}
function setAmount(v){amount.value=String(v);newRequest()}
async function reload(){if(!props.orderId)return;try{options.value=(await getRewardOptions(props.orderId)).data;if(props.autoOpen&&!opened&&options.value?.eligible){opened=true;open()}}catch(_){options.value=null}}
watch(()=>[props.orderId,props.refreshKey],reload,{immediate:true})
function open(){visible.value=true;error.value='';if(!amount.value)amount.value=String(presets.value[0]||options.value.minAmount)}
function close(){if(!busy.value)visible.value=false}
function recharge(){if(busy.value)return;visible.value=false;uni.navigateTo({url:'/pages/wallet/recharge'})}
async function submit(){
  if(busy.value)return
  if(!/^\d+(\.\d{1,2})?$/.test(amount.value)||Number(amount.value)<Number(options.value.minAmount)||Number(amount.value)>Number(options.value.maxAmount))return uni.showToast({title:'请输入限额内的金额，最多两位小数',icon:'none'})
  if(Number(amount.value)>Number(options.value.balance))return recharge()
  if(!requestId)requestId=`reward-${Date.now()}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`
  busy.value=true;error.value=''
  try{await payReward(props.orderId,{amount:amount.value,remark:remark.value,requestId});visible.value=false;uni.showToast({title:'打赏成功'});await reload()}
  catch(e){error.value=e?.msg||'支付结果未确认，可重试查询；请勿重复操作';await reload();if(options.value?.reward)visible.value=false}
  finally{busy.value=false}
}
</script>
<style scoped>
.reward-button{background:var(--store-primary);color:var(--store-onprimary);text-align:center;padding:24rpx;border-radius:30rpx;margin:24rpx;font-weight:600;font-size:29rpx}.reward-status{color:var(--store-muted);text-align:center;padding:24rpx;font-size:25rpx}.reward-mask{position:fixed;inset:0;background:rgba(0,0,0,.48);z-index:1000;display:flex;align-items:flex-end;justify-content:center}.reward-dialog{width:100%;box-sizing:border-box;background:var(--store-surface);border-radius:52rpx 52rpx 0 0;padding:36rpx 36rpx calc(36rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)))}.title{display:block;font-size:34rpx;font-weight:700;color:var(--store-text)}.hint{display:block;font-size:24rpx;color:var(--store-muted);line-height:1.65;margin:16rpx 0}.presets{display:flex;gap:16rpx;margin:22rpx 0}.presets view{flex:1;text-align:center;padding:20rpx 0;background:var(--store-soft);color:var(--store-text);border-radius:22rpx;font-weight:600}.presets .selected{background:var(--store-primary);color:var(--store-onprimary)}.input,.remark{box-sizing:border-box;width:100%;background:var(--store-soft);color:var(--store-text);border-radius:22rpx;padding:20rpx 24rpx;font-size:27rpx}.input{height:84rpx}.remark{height:140rpx;margin-top:18rpx}.buttons{display:flex;gap:18rpx;margin-top:24rpx}.buttons button{flex:1;height:84rpx;line-height:84rpx;font-size:28rpx;font-weight:600;border-radius:28rpx;background:var(--store-soft);color:var(--store-text);border:0}.buttons button::after{border:0}.buttons .confirm{background:var(--store-primary);color:var(--store-onprimary)}.buttons button[disabled]{opacity:.5}.error{display:block;color:var(--store-danger,#AE3838);font-size:24rpx}.recharge{font-size:25rpx;color:var(--store-text);text-align:center;padding:18rpx;text-decoration:underline}
</style>
