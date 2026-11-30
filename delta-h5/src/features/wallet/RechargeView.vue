<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import QRCode from 'qrcode'
import { getSitePayment, type SitePayment } from '../order/api'
import { money } from '../order/checkout'
import { mobileH5Url, paymentChannel } from '../order/payment'
import { wechatAuthorizeUrl } from '../account/wechat'
import { useSession } from '../../integrations/session'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { availablePackages, packages, rechargeH5, rechargeOfficial, type RechargePackage } from './api'

type Option = RechargePackage & { priceText: string; bonusText: string; creditText: string }
const route = useRoute(), session = useSession()
const choices = shallowRef<Option[]>([]), config = shallowRef<SitePayment>()
const selectedId = ref(''), pending = ref(false), busy = ref(false), qr = ref('')
const error = ref(''), actionError = ref(''), resultUnknown = ref(false)
let current: AbortController | undefined
let working = true
const selected = computed(() => choices.value.find(packageItem => packageItem.id === selectedId.value))
const channel = computed(() => config.value && paymentChannel(config.value, navigator.userAgent))
const active = (token: string) => working && route.name === 'wallet-recharge' && session.tokens.user === token
function toOptions(rows: RechargePackage[]) {
  return availablePackages(rows).map(row => {
    const priceText=money(row.amount),bonusText=money(row.bonus)
    // Display only; send the package ID, never this estimate, to the payment API.
    const cents=Number(priceText.replace('.',''))+Number(bonusText.replace('.',''))
    return {...row,priceText,bonusText,creditText:Math.floor(cents/100)+'.'+String(cents%100).padStart(2,'0')}
  })
    .filter(row => row.priceText !== '0.00')
}
async function load() {
  current?.abort()
  const token = session.tokens.user
  choices.value = []; config.value = undefined; selectedId.value = ''; error.value = ''; qr.value = ''
  busy.value = false; actionError.value = ''; resultUnknown.value = false; pending.value = false
  if (!token) return
  const { signal } = current = new AbortController()
  pending.value = true
  try {
    const [rows, site] = await Promise.all([packages(signal), getSitePayment()])
    if (signal.aborted || !active(token)) return
    choices.value = toOptions(rows); config.value = site
  } catch (err) {
    if (!signal.aborted) error.value = err instanceof Error ? err.message : '充值套餐读取失败'
  } finally { if (!signal.aborted) pending.value = false }
}
async function start() {
  const token = session.tokens.user, reviewed = selected.value
  if (!token || !reviewed || !channel.value || busy.value || qr.value || resultUnknown.value) return
  let sent = false
  busy.value = true; actionError.value = ''
  try {
    const [rows, site] = await Promise.all([packages(current!.signal), getSitePayment()])
    if (!active(token)) return
    choices.value = toOptions(rows); config.value = site
    const latest = choices.value.find(option => option.id === reviewed.id)
    if (!latest) { selectedId.value = ''; throw new Error('该套餐已下架，请重新选择') }
    if (latest.priceText !== reviewed.priceText || latest.bonusText !== reviewed.bonusText) {
      selectedId.value=''
      throw new Error('套餐金额或赠送余额已变化，请核对后重新选择支付')
    }
    const method = channel.value
    if (!method) throw new Error('当前环境没有可用的微信支付方式')
    sent = true
    if (method === 'h5') {
      const result = await rechargeH5(token, latest.id)
      if (active(token)) location.assign(mobileH5Url(result.h5Url, new URL('/wallet?rechargeReturn=1',location.origin)))
    } else {
      const result = await rechargeOfficial(token, latest.id)
      if (!active(token)) return
      const address = wechatAuthorizeUrl(result.authorizeUrl)
      if (method === 'official') location.assign(address)
      else {
        const image = await QRCode.toDataURL(address, { width:560, margin:4, errorCorrectionLevel:'M' })
        if (active(token)) qr.value = image
      }
    }
  } catch (err) {
    if (active(token)) {
      resultUnknown.value = sent
      actionError.value = sent ? '未能确认充值请求，请查余额和交易流水后再操作。' : err instanceof Error ? err.message : '发起充值失败'
    }
  } finally { if (active(token)) busy.value = false }
}
watch(() => session.tokens.user, load, { immediate:true, flush:'sync' })
onScopeDispose(() => { current?.abort(); working = false })
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" :to="{ name:'login',query:{ redirect:'/wallet/recharge' } }">登录后充值</AccessEntry>
  <template v-else>
    <LoadFeedback :pending="pending" :error="error" @retry="load" />
    <p v-if="!pending && !error && !choices.length" class="empty">暂无可用充值套餐</p>
    <fieldset v-if="choices.length" class="card stack" :disabled="busy || !!qr || resultUnknown">
      <legend>充值套餐</legend>
      <label v-for="item in choices" :key="item.id" class="check package-choice">
        <input v-model="selectedId" name="package" type="radio" :value="item.id">
        <span class="package-info"><strong>{{ item.name || '余额充值' }}</strong><span class="package-detail"><b>实付 ¥{{ item.priceText }}</b><span>赠送 ¥{{ item.bonusText }} · 预计到账 ¥{{ item.creditText }}</span></span></span>
      </label>
    </fieldset>
    <p v-if="config && !channel" class="muted">当前环境没有可用的微信支付方式。</p>
    <button v-if="choices.length && channel && !qr && !resultUnknown" class="button primary" type="button"
      :disabled="!selected || busy" @click="start">{{ busy ? '准备支付…' : '微信支付充值' }}</button>
    <p v-if="actionError" role="alert">{{ actionError }}</p>
    <section v-if="qr" class="card stack">
      <img :src="qr" class="qr" alt="微信充值二维码">
      <p>微信扫码支付。请在交易流水中确认到账。</p>
    </section>
    <RouterLink class="button" :to="{ name:'wallet',query:qr || resultUnknown ? { rechargeReturn:'1' } : {} }">查看余额与流水</RouterLink>
  </template>
</template>
<style scoped>
fieldset{min-inline-size:0;margin:0}
.package-choice{min-block-size:var(--ui-touch);overflow-wrap:anywhere;padding:var(--ui-space-2) var(--ui-space-3);border:1px solid var(--line);border-radius:var(--ui-radius-md)}
.package-choice:has(input:checked){border-color:var(--accent);background:var(--tab-active)}
.package-info { display: grid; flex: 1; grid-template-columns: minmax(0,1fr) auto; align-items: baseline; gap: var(--ui-space-1) var(--ui-space-2); }
.package-detail { display: contents; font-variant-numeric: tabular-nums; }
.package-detail b { justify-self: end; }
.package-detail span { grid-column: 1/-1; color: var(--muted); font-size: .875rem; }
.qr{width:min(100%,280px);justify-self:center;height:auto}
</style>
