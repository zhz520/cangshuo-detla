<script setup lang="ts">
import { computed, onUnmounted, ref, shallowRef,watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import QRCode from 'qrcode'
import type { Order } from '../../../../contracts/api-types'
import { useOrderActor } from '../../integrations/session'
import { wechatAuthorizeUrl } from '../account/wechat'
import { balancePay, getOrder, getSitePayment, getWallet, startOfficialPayment, startMobileH5Payment, type SitePayment } from './api'
import { isPaidOrder, mobileH5Url, paymentChannel } from './payment'
import { displayPrice } from '../../shared/displayPrice'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'
import LuckyWheelEntry from './LuckyWheelEntry.vue'

const route = useRoute(), router = useRouter(), {role,token:actorToken}=useOrderActor()
const order = shallowRef<Order>(), config = shallowRef<SitePayment>()
const error = ref(''), busy = ref(false), loading = ref(false), qr = ref('')
const balance = ref<number|string | undefined>(), confirmBalance = ref(false)
const balanceTrigger=ref<HTMLButtonElement>()
const orderId = String(route.params.id)
const channel = computed(() => config.value && paymentChannel(config.value, navigator.userAgent))
// Java returns LocalDateTime in the site's China business time. Never invent a 30-minute deadline.
function deadlineMs(order?:Order) {
  if (order?.status!=='PENDING_PAYMENT'||!order.payDeadline)return NaN
  const iso=order.payDeadline.replace(' ','T')
  return Date.parse(/(?:Z|[+-]\d\d:\d\d)$/i.test(iso)?iso:iso+'+08:00')
}
const now=ref(Date.now()),deadline=computed(()=>deadlineMs(order.value))
const deviceExpiry='按设备时间已到支付截止时间，实际状态以服务器为准。'
const seconds=computed(()=>Number.isFinite(deadline.value)?Math.max(0,Math.ceil((deadline.value-now.value)/1000)):undefined)
watch(deadline,(value,_,cleanup)=>{
  now.value=Date.now()
  if(value>now.value){
    const clock=setInterval(()=>{now.value=Date.now();if(now.value>=value)clearInterval(clock)},1000)
    cleanup(()=>clearInterval(clock))
  }
})
// 发起支付前以服务端回读核对待支付状态和已确认金额，变动时须重新确认。
function reviewLatest(current:Order){
  const reviewed=order.value
  order.value=current
  if(current.status!=='PENDING_PAYMENT')throw new Error('订单已不是待支付状态')
  if(current.amount==null || String(current.amount)!==String(reviewed?.amount))throw new Error('订单金额已变化，请重新确认')
}
const canStart = computed(() => order.value?.status === 'PENDING_PAYMENT' && !!channel.value)
let poll: ReturnType<typeof setTimeout> | undefined
let generation = 0
let active: AbortController | undefined
function close() { generation++; clearTimeout(poll); active?.abort(); qr.value = '' }
async function load() {
  const token=actorToken.value,scope=role.value
  if (!token || loading.value) return
  const run=generation
  error.value = ''; loading.value = true
  try {
    const [current,payment,wallet] = await Promise.all([getOrder(orderId, token,undefined,scope), getSitePayment(), scope==='user'?getWallet(token).catch(() => undefined):undefined])
    if (run!==generation || token !== actorToken.value || scope!==role.value) return
    order.value = current; config.value = payment; balance.value = wallet?.balance
  } catch (e) { if(run===generation)error.value = e instanceof Error ? e.message : '无法读取支付状态' }
  finally { if(run===generation)loading.value = false }
}
async function payBalance() {
  const token = actorToken.value
  if (role.value!=='user' || !confirmBalance.value || !token || busy.value || order.value?.status !== 'PENDING_PAYMENT') return
  busy.value = true; confirmBalance.value = false; error.value = ''
  const run = ++generation
  try {
    const latest = await getOrder(orderId, token)
    if (run !== generation || token !== actorToken.value || role.value!=='user') return
    reviewLatest(latest)
    await balancePay(orderId, token)
    if (run !== generation || token !== actorToken.value || role.value!=='user') return
    const verified = await getOrder(orderId, token)
    if (run !== generation || token !== actorToken.value || role.value!=='user') return
    order.value = verified
    if (isPaidOrder(verified.status)) await router.replace({ name: 'order', params: { id: orderId } })
    else error.value = '支付状态尚未确认，请刷新订单，不要重复付款。'
  } catch (e) { if (run === generation) error.value = e instanceof Error ? e.message : '无法确认余额支付状态' }
  finally { busy.value = false }
}
// 二维码只用于引导支付；是否到账以同一会话读取到的订单状态为准。
function pollOrder(run: number, token: string, tries = 0) {
  if (run !== generation || !qr.value || token !== actorToken.value) return
  const scope=role.value
  if (tries >= 90) { error.value = '等待支付状态超时，请刷新订单'; return }
  poll = setTimeout(async () => {
    active = new AbortController()
    try {
      const current = await getOrder(orderId, token, active.signal,scope)
      if (run !== generation || token!==actorToken.value || role.value!==scope) return
      order.value = current
      if (current.status !== 'PENDING_PAYMENT') {
        close()
        if (isPaidOrder(current.status)) await router.replace({ name: 'order', params: { id: orderId } })
        else error.value = '订单状态已变更，请刷新订单。'
        return
      }
    } catch { if (run !== generation) return }
    pollOrder(run, token, tries + 1)
  }, 2000)
}
async function start() {
  const token = actorToken.value,scope=role.value
  if (!token || busy.value || !canStart.value) return
  busy.value = true; error.value = ''
  const run = ++generation
  try {
    const current = await getOrder(orderId, token,undefined,scope)
    if (run !== generation || token !== actorToken.value || role.value!==scope) return
    reviewLatest(current)
    config.value = await getSitePayment()
    if (run !== generation || token !== actorToken.value || role.value!==scope) return
    if (channel.value === 'h5') {
      const { h5Url } = await startMobileH5Payment(orderId, token,scope)
      if (run === generation) location.assign(mobileH5Url(h5Url, new URL('/orders/' + orderId, location.origin)))
    } else if (channel.value === 'official' || channel.value === 'qr') {
      const { authorizeUrl } = await startOfficialPayment(orderId, token,scope)
      if (run !== generation) return
      const url = wechatAuthorizeUrl(authorizeUrl)
      if (channel.value === 'official') location.assign(url)
      else {
        const image = await QRCode.toDataURL(url, { width: 560, margin: 4, errorCorrectionLevel: 'M', color: { dark: '#111111ff', light: '#ffffffff' } })
        if (run === generation) { qr.value = image; pollOrder(run, token) }
      }
    } else throw new Error('当前环境没有可用的微信支付方式')
  } catch (e) { if (run === generation) error.value = e instanceof Error ? e.message : '未能启动支付' }
  finally { busy.value = false }
}
watch([role,actorToken],()=>{
  close();order.value=undefined;balance.value=undefined;config.value=undefined;error.value='';confirmBalance.value=false;loading.value=false
  void load()
},{immediate:true,flush:'sync'})
onUnmounted(close)
</script>
<template>
  <div v-if="!actorToken" class="stack">
    <RouterLink class="button" :to="{ name: 'login', query: { redirect: route.path } }">登录后支付</RouterLink>
    <RouterLink class="button" :to="{name:'guest-lookup'}">用查单码找回游客订单</RouterLink>
  </div>
  <section v-else class="stack ord-sheet">
    <LoadFeedback v-if="!order" :pending="loading" :error="error" @retry="load" />
    <template v-else>
      <header class="payment-total ord-hero" aria-label="支付金额">
        <p class="muted">订单金额</p><h2 class="price">¥{{ displayPrice(order.amount) || order.amount }}</h2>
        <p v-if="seconds!=null" class="muted">支付截止：{{ order.payDeadline?.replace('T',' ') }}</p>
        <p v-if="seconds===0 && !confirmBalance">{{ deviceExpiry }}</p>
        <p v-else-if="seconds!=null && seconds>0">剩余 {{ Math.floor(seconds/60) }} 分 {{ seconds%60 }} 秒</p>
      </header>
      <p v-if="isPaidOrder(order.status)" class="card" role="status">支付成功</p>
      <LuckyWheelEntry v-if="role==='user' && isPaidOrder(order.status)" :id="orderId" :token="actorToken" />
      <div v-if="!isPaidOrder(order.status)" class="card stack payment-methods" role="group" aria-label="支付方式">
      <button v-if="canStart && !qr" class="button primary" :disabled="busy" @click="start">微信支付</button>
      <button v-if="order.status==='PENDING_PAYMENT' && balance != null && !qr" ref="balanceTrigger"
        class="button" aria-haspopup="dialog" :disabled="busy" @click="confirmBalance=true">余额支付 · 余额 ¥{{ displayPrice(balance) || balance }}</button>
      <ConfirmPrompt :open="confirmBalance && order.status==='PENDING_PAYMENT'" :return-focus="balanceTrigger" title="余额支付确认" action-label="确认余额支付" :busy="busy"
        :description="'确认从余额支付 ¥'+(displayPrice(order.amount)||order.amount)+'？'" :notice="seconds===0?deviceExpiry:undefined"
        @dismiss="confirmBalance=false" @confirm="payBalance" />
      <template v-if="qr"><img class="qr" alt="微信订单支付二维码" :src="qr"><p>打开微信扫一扫支付。</p><button class="button" @click="close">关闭二维码</button></template>
      <p v-if="!canStart" class="muted">{{ order.status === 'PENDING_PAYMENT' ? '当前环境不可使用微信支付' : '订单已不是待支付状态' }}</p>
      <p v-if="error" role="alert">{{ error }}</p>
      </div>
      <RouterLink class="button" :to="{ name: 'order', params: { id: orderId } }">查看订单</RouterLink>
    </template>
  </section>
</template>
<style scoped>
.payment-total{text-align:center;padding-block:var(--ui-space-6)}
.payment-methods{min-width:0}.payment-methods > [role=alert]{color:var(--ui-error)}
.payment-total h2{font-size:2rem;overflow-wrap:anywhere}
.qr{width:min(100%,280px);justify-self:center;height:auto}
</style>
<style src="./order-layout.css"></style>
