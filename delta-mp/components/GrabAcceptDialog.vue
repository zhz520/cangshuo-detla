<template>
  <view v-if="visible" class="grab-mask" @click="close">
    <view class="grab-dialog" @click.stop>
      <text class="title">确认接单</text>
      <text class="hint">{{ required ? '输入图形验证码后接单' : '确定接受该订单？' }}</text>
      <template v-if="required">
        <AppImage v-if="challenge.image" :src="challenge.image" class="captcha" mode="aspectFit" @click="refresh" />
        <text v-else class="hint">{{ retryIn ? `${retryIn} 秒后可刷新` : '请刷新验证码' }}</text>
        <view class="refresh" @click="refresh">{{ retryIn ? `${retryIn} 秒后可刷新` : '看不清，换一张' }}</view>
        <input :value="code" type="number" maxlength="6" class="input" placeholder="请输入图中 6 位数字" @input="code=$event.detail.value" />
      </template>
      <text v-if="error" class="error">{{ error }}</text>
      <view class="buttons"><button :disabled="busy" @click="close">取消</button><button class="confirm" :disabled="busy || (required && (!challenge.image || code.length!==6))" @click="submit">{{ busy?'处理中...':'确认接单' }}</button></view>
    </view>
  </view>
</template>
<script setup>
import { clientStorage } from '@/utils/client-storage'
import AppImage from '@/components/AppImage.vue'
import { usePlayerStore } from '@/store/player'
import { ref, onBeforeUnmount } from 'vue'
import { getAcceptChallenge, acceptOrder } from '@/api/player'
const emit=defineEmits(['accepted'])
const visible=ref(false),busy=ref(false),required=ref(false),challenge=ref({}),code=ref(''),error=ref(''),retryIn=ref(0)
let orderId=null,device='',nextRefresh=0,timer=null,generation=0
function deviceId(){if(!device){device=clientStorage.get('grab_device_id');if(!device){device=`device-${Date.now()}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`;clientStorage.set('grab_device_id',device)}}return device}
function close(){if(busy.value)return;visible.value=false;generation++;clearInterval(timer);timer=null}
function tick(){retryIn.value=Math.max(0,Math.ceil((nextRefresh-Date.now())/1000))}
async function open(id){
  if(busy.value||visible.value)return
  const playerStore=usePlayerStore()
  try{await playerStore.fetchProfile({force:true})}catch(_){}
  if(playerStore.playerInfo&&Number(playerStore.playerInfo.isOnline)!==1){
    uni.showModal({title:'当前处于休息中',content:'请先开启接单状态后再接单。',confirmText:'去开启',success:res=>{if(res.confirm)uni.navigateTo({url:'/pages-player/mine/index'})}})
    return
  }
  orderId=id;nextRefresh=0;retryIn.value=0;error.value='';challenge.value={};code.value='';required.value=false;visible.value=true;await refresh()
}
async function refresh(){
  if(busy.value||Date.now()<nextRefresh)return
  const run=++generation;busy.value=true;error.value='';code.value=''
  try{const {data}=await getAcceptChallenge(orderId,deviceId());if(run!==generation)return;challenge.value=data;required.value=data.required;nextRefresh=Date.now()+Number(data.refreshSeconds||10)*1000;tick();clearInterval(timer);timer=setInterval(tick,1000)}
  catch(e){if(run!==generation)return;const message=e?.msg||'验证码加载失败';if(/休息|上班|接单状态/.test(message)){challenge.value={};required.value=false;error.value='';visible.value=false;busy.value=false;uni.showModal({title:'当前处于休息中',content:'请先开启接单状态后再接单。',confirmText:'去开启',success:res=>{if(res.confirm)uni.navigateTo({url:'/pages-player/mine/index'})}});return}challenge.value={};required.value=true;error.value=message;nextRefresh=Date.now()+10000;tick();clearInterval(timer);timer=setInterval(tick,1000);if(e?.code===409)visible.value=false}
  finally{busy.value=false}
}
async function submit(){
  if(busy.value)return
  busy.value=true;error.value=''
  try{await acceptOrder(orderId,{captchaId:challenge.value.captchaId,captchaCode:code.value,deviceId:deviceId()});visible.value=false;clearInterval(timer);emit('accepted');uni.showToast({title:'接单成功'})}
  catch(e){const message=e?.msg||'接单失败，请刷新后重试';error.value=message;code.value='';challenge.value={};const rest=/休息|上班|接单状态/.test(message);if(e?.code===409&&!rest){visible.value=false;emit('accepted')}else if(required.value){const run=generation;const delay=Math.max(0,nextRefresh-Date.now());setTimeout(()=>{if(visible.value&&run===generation)refresh()},delay+50)}}
  finally{busy.value=false}
}
onBeforeUnmount(()=>{generation++;clearInterval(timer);visible.value=false})
defineExpose({open})
</script>
<style scoped>
.grab-mask{position:fixed;inset:0;background:rgba(0,0,0,.48);z-index:1000;display:flex;align-items:center;justify-content:center;padding:36rpx}.grab-dialog{width:100%;max-width:600rpx;box-sizing:border-box;background:var(--store-surface);border-radius:40rpx;padding:36rpx}.title{display:block;font-size:34rpx;font-weight:700;color:var(--store-text)}.hint{display:block;color:var(--store-muted);font-size:25rpx;margin:20rpx 0}.captcha{width:100%;height:120rpx;border-radius:16rpx;background:#FFFFFF}.refresh{text-align:center;font-size:24rpx;color:var(--store-regular);padding:16rpx}.input{height:84rpx;background:var(--store-soft);color:var(--store-text);border-radius:22rpx;padding:0 24rpx;letter-spacing:6rpx}.error{display:block;color:var(--store-danger,#AE3838);font-size:24rpx;margin-top:18rpx}.buttons{display:flex;gap:18rpx;margin-top:28rpx}.buttons button{flex:1;height:82rpx;line-height:82rpx;font-size:27rpx;font-weight:600;border-radius:28rpx;background:var(--store-soft);color:var(--store-text);border:0}.buttons button::after{border:0}.buttons .confirm{background:var(--store-primary);color:var(--store-onprimary)}.buttons button[disabled]{opacity:.5}
</style>
