<template>
  <view class="pay-page">
    <view class="amount-area">
      <text class="label">支付金额</text>
      <PriceText :value="amount" :size="60" />
      <text v-if="countdown > 0" class="countdown">支付剩余时间 {{ formatCountdown }}</text>
      <text v-else-if="expired" class="countdown expired">订单已超时</text>
    </view>
    <view class="pay-methods">
      <view v-if="canUseWechatPay" class="method" :class="{ active: payType === 'WECHAT' }" @click="payType='WECHAT'">
        <image class="method-icon v3-icon" src="/static/icons/svc-wechat.svg" mode="aspectFit" />
        <text class="method-name">{{ wechatPayLabel }}</text>
        <view class="radio" :class="{ checked: payType === 'WECHAT' }" />
      </view>
      <view v-if="!userStore.isGuest" class="method" :class="{ active: payType === 'BALANCE' }" @click="payType='BALANCE'">
        <image class="method-icon v3-icon" src="/static/icons/svc-bank.svg" mode="aspectFit" />
        <view class="method-info">
          <text class="method-name">余额支付</text>
          <text class="balance-text">余额：¥{{ walletBalance }}</text>
        </view>
        <view class="radio" :class="{ checked: payType === 'BALANCE' }" />
      </view>
    </view>
    <view v-if="userStore.isGuest && !canUseWechatPay" class="guest-pay-tip">当前未启用可用的微信支付方式，请回到订单联系客服处理。</view>
    <view class="btn-pay" :class="{ disabled: !canPay }" @click="handlePay">确认支付</view>
    <PaymentQrDialog v-model:visible="qrVisible" :url="paymentQrUrl" title="订单支付二维码"
      hint="支付完成后会自动跳转，请稍候" @closed="stopQrPolling" />
  </view>
</template>
<script setup>
import { ref, computed, onUnmounted } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import PriceText from '@/components/PriceText.vue'
import { createPayment, createH5Payment, createOfficialPayment, balancePay } from '@/api/pay'
import { getSiteConfig } from '@/api/config'
import { getOrderDetail } from '@/api/order'
import { getWallet } from '@/api/user'
import { requestOrderSubscribe } from '@/utils/subscribe'
import { showWechatPaymentEnvironmentPrompt, wechatPayChannel, withH5PaymentReturnUrl } from '@/utils/platform'
import PaymentQrDialog from '@/components/PaymentQrDialog.vue'
import { useUserStore } from '@/store/user'
const userStore = useUserStore()

const orderId = ref(0)
const amount = ref(0)
const canUseWechatPay = ref(false)
const qrVisible = ref(false)
const paymentQrUrl = ref('')
const payType = ref('BALANCE')
const walletBalance = ref('0.00')
const countdown = ref(0)
const expired = ref(false)
let timer = null
let qrPollTimer = null
let qrPollBusy = false
let qrPollErrors = 0

const formatCountdown = computed(() => {
  const m = Math.floor(countdown.value / 60)
  const s = countdown.value % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
})
const wechatPayLabel = '微信支付'
const canPay = computed(() => !expired.value && (!userStore.isGuest || canUseWechatPay.value))

onLoad(async (opts) => {
  orderId.value = opts.orderId
  amount.value = opts.amount

  try {
    const siteRes = await getSiteConfig()
    const enabled = siteRes.data?.wx_pay_enabled === 'true'
    const channel = enabled ? wechatPayChannel({
      miniappEnabled: siteRes.data?.wx_pay_miniapp_enabled !== 'false',
      h5Enabled: siteRes.data?.wx_pay_h5_enabled === 'true',
      officialEnabled: siteRes.data?.wx_pay_official_enabled === 'true'
    }) : ''
    canUseWechatPay.value = Boolean(channel)
    if (canUseWechatPay.value) payType.value = 'WECHAT'
  } catch (e) { /* 微信支付未配置时默认使用余额支付 */ }

  // 从后端获取订单信息，计算真实倒计时
  try {
    const orderRes = await getOrderDetail(orderId.value)
    const order = orderRes.data
    if (order) {
      amount.value = order.amount || amount.value
      // 如果订单已不是待支付状态，直接跳转
      if (order.status !== 'PENDING_PAYMENT') {
        handleOrderNotPending(order.status)
        return
      }
      // 用payDeadline计算剩余秒数
      if (order.payDeadline) {
        const deadlineMs = new Date(order.payDeadline.replace(' ', 'T')).getTime()
        const remainSec = Math.floor((deadlineMs - Date.now()) / 1000)
        countdown.value = remainSec > 0 ? remainSec : 0
      } else {
        countdown.value = 1800
      }
    }
  } catch (e) {
    // fallback: 使用URL参数
    countdown.value = 1800
  }

  if (countdown.value <= 0) {
    expired.value = true
  } else {
    startCountdown()
  }

  // 加载钱包余额
  if (!userStore.isGuest) {
    try {
      const w = await getWallet()
      walletBalance.value = Number(w.data?.balance || 0).toFixed(2)
    } catch (e) { /* ignore */ }
  }
})

function startCountdown() {
  timer = setInterval(() => {
    countdown.value--
    if (countdown.value <= 0) {
      clearInterval(timer)
      expired.value = true
    }
  }, 1000)
}

function stopQrPolling() {
  if (qrPollTimer) clearInterval(qrPollTimer)
  qrPollTimer = null
  qrPollBusy = false
  qrPollErrors = 0
}

async function pollQrPayment() {
  if (!qrVisible.value || qrPollBusy) return
  qrPollBusy = true
  try {
    const response = await getOrderDetail(orderId.value, { loading: false, silent: true })
    const status = response.data?.status
    if (status && status !== 'PENDING_PAYMENT') {
      stopQrPolling()
      qrVisible.value = false
      if (status === 'CANCELLED') {
        handleOrderNotPending(status)
      } else {
        uni.showToast({ title: '支付成功', icon: 'success', duration: 900 })
        setTimeout(() => uni.redirectTo({ url: `/pages/order/detail?id=${orderId.value}` }), 900)
      }
    }
  } catch (_) {
    qrPollErrors++
    if (qrPollErrors >= 5) stopQrPolling()
  } finally {
    qrPollBusy = false
  }
}

function startQrPolling() {
  stopQrPolling()
  pollQrPayment()
  qrPollTimer = setInterval(pollQrPayment, 2000)
}

function handleOrderNotPending(status) {
  const msg = status === 'PAID' ? '该订单已支付' : status === 'CANCELLED' ? '订单已取消' : '订单状态已变更'
  uni.showModal({
    title: '提示',
    content: msg,
    showCancel: false,
    success: () => uni.redirectTo({ url: `/pages/order/detail?id=${orderId.value}` })
  })
}

function handleAlreadyPaid() {
  uni.showModal({
    title: '提示',
    content: '该订单已支付，请勿重复支付',
    showCancel: false,
    success: () => uni.redirectTo({ url: `/pages/order/detail?id=${orderId.value}` })
  })
}

onUnmounted(() => { if (timer) clearInterval(timer); stopQrPolling() })

async function handlePay() {
  if (expired.value) return uni.showToast({ title: '订单已超时', icon: 'none' })
  if (userStore.isGuest && !canUseWechatPay.value) return uni.showToast({ title: '当前订单暂无可用在线支付方式', icon: 'none' })
  // 支付前请求订阅授权（用户拒绝不影响支付流程）
  await requestOrderSubscribe()
  try {
    if (payType.value === 'BALANCE') {
      await balancePay(orderId.value)
      uni.showToast({ title: '支付成功' })
      setTimeout(() => uni.redirectTo({ url: `/pages/order/detail?id=${orderId.value}` }), 1500)
    } else {
      if (!canUseWechatPay.value) {
        return uni.showToast({ title: '微信支付未开启，请使用余额支付', icon: 'none' })
      }
      const site = (await getSiteConfig()).data || {}
      if (site.wx_pay_enabled !== 'true') return uni.showToast({ title: '微信支付已暂停，请选择其他支付方式', icon: 'none' })
      const channel = wechatPayChannel({
        miniappEnabled: site.wx_pay_miniapp_enabled !== 'false',
        h5Enabled: site.wx_pay_h5_enabled === 'true',
        officialEnabled: site.wx_pay_official_enabled === 'true'
      })
      if (showWechatPaymentEnvironmentPrompt(channel)) return
      if (channel === 'OFFICIAL_QR') {
        const res = await createOfficialPayment(orderId.value)
        if (!res.data?.authorizeUrl) return uni.showToast({ title: '未获取到微信支付地址', icon: 'none' })
        paymentQrUrl.value = res.data.authorizeUrl
        qrVisible.value = true
        startQrPolling()
        return
      }
      if (channel === 'OFFICIAL') {
        const res = await createOfficialPayment(orderId.value)
        if (!res.data?.authorizeUrl) return uni.showToast({ title: '未获取到微信支付授权地址', icon: 'none' })
        window.location.assign(res.data.authorizeUrl)
        return
      }
      if (channel === 'H5') {
        const res = await createH5Payment(orderId.value)
        const h5Url = res.data?.h5Url
        if (!h5Url) return uni.showToast({ title: '未获取到微信支付地址', icon: 'none' })
        const returnUrl = window.location.origin + window.location.pathname + '#/pages/order/detail?id=' + encodeURIComponent(orderId.value)
        const paymentUrl = withH5PaymentReturnUrl(h5Url, returnUrl)
        if (!paymentUrl) return uni.showToast({ title: '微信支付地址无效', icon: 'none' })
        window.location.assign(paymentUrl)
        return
      }
      if (channel !== 'MINIAPP') return uni.showToast({ title: '未启用可用的微信支付方式', icon: 'none' })
      const res = await createPayment(orderId.value)
      const payParams = res.data
      uni.requestPayment({
        provider: 'wxpay',
        timeStamp: payParams.timeStamp,
        nonceStr: payParams.nonceStr,
        package: payParams.package,
        signType: payParams.signType || 'RSA',
        paySign: payParams.paySign,
        success() {
          uni.showToast({ title: '支付成功' })
          setTimeout(() => uni.redirectTo({ url: `/pages/order/detail?id=${orderId.value}` }), 1500)
        },
        fail() {
          uni.showToast({ title: '支付取消', icon: 'none' })
        }
      })
    }
  } catch (e) {
    if (e && e.code === 4010) {
      handleAlreadyPaid()
    } else {
      uni.showToast({ title: e?.data?.msg || e?.msg || e?.message || '支付失败，请稍后重试', icon: 'none' })
    }
  }
}
</script>
<style lang="scss" scoped>
.pay-page {
  padding: 36rpx var(--store-gutter, 36rpx) 60rpx;
  background: var(--store-bg, #F5F5F6);
  min-height: var(--app-page-height, 100vh);
  box-sizing: border-box;
}
.amount-area {
  text-align: center;
  padding: 52rpx 0 44rpx;
  .label { font-size: 26rpx; color: var(--store-muted); display: block; margin-bottom: 16rpx; }
  .countdown {
    font-size: 25rpx;
    color: var(--store-regular);
    display: block;
    margin-top: 16rpx;
    font-variant-numeric: tabular-nums;
    &.expired { color: var(--store-danger, #AE3838); }
  }
}
.pay-methods {
  background: var(--store-surface);
  border-radius: 36rpx;
  padding: 12rpx 32rpx;
  box-shadow: var(--store-shadow);
  margin-bottom: 48rpx;
}
.method {
  display: flex;
  align-items: center;
  padding: 26rpx 0;
  gap: 20rpx;
  .method-icon { width: 40rpx; height: 40rpx; flex-shrink: 0; }
  .method-name { font-size: 29rpx; font-weight: 500; color: var(--store-text); flex: 1; }
  .method-info {
    flex: 1;
    .balance-text { font-size: 23rpx; color: var(--store-muted); display: block; margin-top: 4rpx; }
  }
  .radio {
    width: 36rpx;
    height: 36rpx;
    border: 3rpx solid var(--store-muted);
    border-radius: 50%;
    box-sizing: border-box;
    &.checked {
      border-color: var(--store-primary);
      background: var(--store-primary);
      box-shadow: inset 0 0 0 6rpx var(--store-surface);
    }
  }
}
.guest-pay-tip {
  margin: -24rpx 0 32rpx;
  padding: 24rpx 28rpx;
  border-radius: 28rpx;
  background: var(--store-surface);
  color: var(--store-regular);
  font-size: 24rpx;
  line-height: 1.6;
}
.btn-pay {
  height: 92rpx;
  line-height: 92rpx;
  text-align: center;
  background: var(--store-primary);
  color: var(--store-onprimary);
  font-weight: 600;
  font-size: 30rpx;
  border-radius: 30rpx;
  &.disabled { background: var(--store-soft); color: var(--store-muted); }
}
</style>
