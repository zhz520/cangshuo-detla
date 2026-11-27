<template>
  <view class="recharge-page">
    <view class="hero">
      <text class="hero-title">余额充值</text>
      <text class="hero-desc">充值后可直接使用余额支付服务</text>
    </view>
    <view class="section-title">选择充值套餐</view>
    <view class="package-grid">
      <view v-for="item in packages" :key="item.id" class="package-card" :class="{ selected: selected?.id === item.id }" @click="selected = item">
        <text class="package-name">{{ item.name || '余额充值套餐' }}</text>
        <view class="pay-amount"><text class="unit">¥</text>{{ money(item.amount) }}</view>
        <text class="bonus">赠送 ¥{{ money(item.bonus) }}</text>
        <text class="arrival">到账 ¥{{ money(Number(item.amount) + Number(item.bonus)) }}</text>
      </view>
    </view>
    <EmptyState v-if="!loading && packages.length === 0" text="暂无可用充值套餐" image="/static/icons/svc-empty.svg" />
    <view class="bottom-area">
      <text class="selected-info" v-if="selected">实付 ¥{{ money(selected.amount) }}，到账 ¥{{ money(Number(selected.amount) + Number(selected.bonus)) }}</text>
      <view class="pay-button" :class="{ disabled: !selected || paying }" @click="pay">{{ paying ? '支付中...' : payButtonText }}</view>
    </view>
    <PaymentQrDialog v-model:visible="qrVisible" :url="paymentQrUrl" title="充值支付二维码" />
  </view>
</template>

<script setup>
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { getRechargePackages, getSiteConfig } from '@/api/config'
import { createH5RechargePayment, createOfficialRechargePayment, createRechargePayment } from '@/api/pay'
import { showWechatPaymentEnvironmentPrompt, wechatPayChannel, withH5PaymentReturnUrl } from '@/utils/platform'
import EmptyState from '@/components/EmptyState.vue'
import PaymentQrDialog from '@/components/PaymentQrDialog.vue'

const packages = ref([])
const selected = ref(null)
const loading = ref(false)
const paying = ref(false)
const qrVisible = ref(false)
const paymentQrUrl = ref('')
const payButtonText = '微信支付充值'
function money(value) { return Number(value || 0).toFixed(2) }

onLoad(async () => {
  loading.value = true
  try {
    const res = await getRechargePackages()
    packages.value = res.data || []
    selected.value = packages.value[0] || null
  } finally { loading.value = false }
})

async function pay() {
  if (!selected.value || paying.value) return
  paying.value = true
  try {
    const site = (await getSiteConfig()).data || {}
    const channel = site.wx_pay_enabled === 'true' ? wechatPayChannel({
      miniappEnabled: site.wx_pay_miniapp_enabled !== 'false',
      h5Enabled: site.wx_pay_h5_enabled === 'true',
      officialEnabled: site.wx_pay_official_enabled === 'true'
    }) : null
    if (!channel) return uni.showToast({ title: '未启用可用的微信支付方式', icon: 'none' })
    if (showWechatPaymentEnvironmentPrompt(channel)) return
    if (channel === 'OFFICIAL_QR') {
      const res = await createOfficialRechargePayment(selected.value.id)
      if (!res.data?.authorizeUrl) throw new Error('未获取到微信支付地址')
      paymentQrUrl.value = res.data.authorizeUrl
      qrVisible.value = true
      return
    }
    if (channel === 'OFFICIAL') {
      const res = await createOfficialRechargePayment(selected.value.id)
      if (!res.data?.authorizeUrl) throw new Error('未获取到微信支付授权地址')
      window.location.assign(res.data.authorizeUrl)
      return
    }
    if (channel === 'H5') {
      const res = await createH5RechargePayment(selected.value.id)
      if (!res.data?.h5Url) throw new Error('未获取到微信支付地址')
      const returnUrl = window.location.origin + window.location.pathname + '#/pages/wallet/index?rechargeReturn=1'
      const paymentUrl = withH5PaymentReturnUrl(res.data.h5Url, returnUrl)
      if (!paymentUrl) throw new Error('微信支付地址无效')
      window.location.assign(paymentUrl)
      return
    }
    if (channel !== 'MINIAPP') throw new Error('未启用可用的微信支付方式')
    const res = await createRechargePayment(selected.value.id)
    const params = res.data || {}
    uni.requestPayment({
      provider: 'wxpay',
      timeStamp: params.timeStamp,
      nonceStr: params.nonceStr,
      package: params.package,
      signType: params.signType || 'RSA',
      paySign: params.paySign,
      success() {
        uni.showToast({ title: '充值成功' })
        setTimeout(() => uni.navigateBack(), 1200)
      },
      fail() { uni.showToast({ title: '支付取消', icon: 'none' }) }
    })
  } catch (e) {
    uni.showToast({ title: e?.data?.msg || e?.message || '充值失败', icon: 'none' })
  } finally { paying.value = false }
}
</script>

<style lang="scss" scoped>
.recharge-page {
  min-height: var(--app-page-height, 100vh);
  padding: 24rpx var(--store-gutter, 36rpx) 220rpx;
  background: var(--store-bg, #F5F5F6);
  box-sizing: border-box;
}
.hero {
  padding: 36rpx;
  border-radius: 36rpx;
  color: #FFFFFF;
  background: var(--store-hero-bg, #18181A);
  box-shadow: var(--store-shadow);
}
.hero-title { display: block; font-size: 38rpx; font-weight: 700; color: #FFFFFF; letter-spacing: -0.02em; }
.hero-desc { display: block; margin-top: 10rpx; font-size: 24rpx; color: rgba(255, 255, 255, 0.7); }
.section-title { padding: 34rpx 6rpx 18rpx; color: var(--store-text); font-size: 31rpx; font-weight: 600; }
.package-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 20rpx; }
.package-card {
  padding: 28rpx 26rpx;
  min-height: 204rpx;
  border-radius: 32rpx;
  background: var(--store-surface);
  box-shadow: var(--store-shadow);
  box-sizing: border-box;
  transition: transform 90ms ease, box-shadow 180ms ease;
}
.package-card.selected {
  box-shadow: inset 0 0 0 3rpx var(--store-primary), var(--store-shadow);
}
.package-name, .bonus, .arrival { display: block; }
.package-name { color: var(--store-regular); font-size: 24rpx; font-weight: 500; }
.pay-amount {
  margin: 16rpx 0 8rpx;
  color: var(--store-text);
  font-size: 46rpx;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
}
.unit { margin-right: 4rpx; font-size: 26rpx; }
.bonus { color: var(--store-text); font-size: 24rpx; font-weight: 600; }
.arrival { margin-top: 6rpx; color: var(--store-muted); font-size: 22rpx; }
.bottom-area {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  padding: 20rpx var(--store-gutter, 36rpx) calc(20rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  background: var(--store-surface);
  box-shadow: 0 -8rpx 24rpx rgba(18, 18, 22, 0.05);
}
.selected-info { display: block; margin-bottom: 14rpx; color: var(--store-regular); text-align: center; font-size: 24rpx; }
.pay-button {
  height: 92rpx;
  line-height: 92rpx;
  border-radius: 30rpx;
  color: var(--store-onprimary);
  background: var(--store-primary);
  text-align: center;
  font-size: 30rpx;
  font-weight: 600;
}
.pay-button.disabled { color: var(--store-muted); background: var(--store-soft); }
</style>
