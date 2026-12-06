<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed, defineAsyncComponent, onScopeDispose, ref, shallowRef, watch, watchEffect } from 'vue'
import { usePullRefresh } from '../../shared/usePullRefresh'
import type { CarouselCardItem } from '../../../../contracts/neon-card-carousel'
import { useRoute } from 'vue-router'
import QRCode from 'qrcode'
import { getSitePayment, type SitePayment } from '../order/api'
import { money } from '../order/checkout'
import { mobileH5Url, paymentChannel } from '../order/payment'
import { wechatAuthorizeUrl } from '../account/wechat'
import { useSession } from '../../integrations/session'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { displayPrice } from '../../shared/displayPrice'
import { availablePackages, wallet, packages, rechargeH5, rechargeOfficial, type RechargePackage } from './api'
import { buildScopedRechargeCss, resolveRechargeEffect } from './rechargeEffects'
import './rechargeEffects.css'

type Option = RechargePackage & { priceText: string; bonusText: string; creditText: string; resolvedEffect: string; scopeAttr: string }
const route = useRoute(), session = useSession()
const choices = shallowRef<Option[]>([]), config = shallowRef<SitePayment>()
const selectedId = ref(''), pending = ref(false), busy = ref(false), qr = ref('')
const error = ref(''), actionError = ref(''), resultUnknown = ref(false)
let current: AbortController | undefined
let working = true
const NeonCardCarousel = defineAsyncComponent(() => import('./NeonCardCarousel.vue'))
const carouselItems = computed<CarouselCardItem[]>(() => choices.value.map(item => ({
  id: item.id,
  label: item.name || '余额充值',
  valueText: '¥' + item.priceText,
  extraText: Number(item.bonusText) > 0 ? '赠 ¥' + item.bonusText : '到账 ¥' + item.creditText,
  tier: tiers.value.get(Number(item.priceText)),
  effectPreset: item.resolvedEffect,
  badgeText: item.badgeText || (tiers.value.get(Number(item.priceText)) === 'premium' ? (Number(item.bonusText) > 0 ? '至尊赠礼' : '尊享档') : undefined),
  subtitle: item.subtitle,
  scopeAttr: item.scopeAttr,
})))
let customStyleEl: HTMLStyleElement | null = null
watchEffect(() => {
  if (typeof document === 'undefined') return
  const rules = choices.value
    .map(item => buildScopedRechargeCss(item.scopeAttr, item.customCss))
    .filter(Boolean)
  if (!rules.length) {
    customStyleEl?.remove()
    customStyleEl = null
    return
  }
  if (!customStyleEl) {
    customStyleEl = document.createElement('style')
    customStyleEl.setAttribute('data-h5-recharge-effects', '1')
    document.head.appendChild(customStyleEl)
  }
  customStyleEl.textContent = rules.join('\n')
})
usePullRefresh(load)
const selected = computed(() => choices.value.find(packageItem => packageItem.id === selectedId.value))
// Styling follows the amount, not the API position; equal prices always share a tier.
const tiers = computed(() => {
  const amounts = [...new Set(choices.value.map(item => Number(item.priceText)))].sort((a,b) => a-b)
  return new Map(amounts.map((amount,index) => [amount,
    index === 0 ? 'base' : index === amounts.length-1 ? 'premium' : 'plus']))
})
const balance = ref(''), readingBalance = ref(false)
watch(() => session.tokens.user, (token, _, cleanup) => {
  const controller = new AbortController()
  cleanup(() => controller.abort())
  balance.value = ''; readingBalance.value = !!token
  if (!token) return
  // A missing balance is not zero and cannot change or retry a payment.
  void wallet(token,controller.signal).then(result => {
    if (!controller.signal.aborted) balance.value = displayPrice(result.balance)
  }).catch(() => {}).finally(() => {
    if (!controller.signal.aborted) readingBalance.value = false
  })
}, { immediate:true, flush:'sync' })
const channel = computed(() => config.value && paymentChannel(config.value, navigator.userAgent))
const active = (token: string) => working && route.name === 'wallet-recharge' && session.tokens.user === token
function toOptions(rows: RechargePackage[]) {
  const valid = availablePackages(rows)
  return valid.map((row, idx) => {
    const priceText=money(row.amount),bonusText=money(row.bonus)
    // Display only; send the package ID, never this estimate, to the payment API.
    const cents=Number(priceText.replace('.',''))+Number(bonusText.replace('.',''))
    return {
      ...row,
      priceText,
      bonusText,
      creditText:Math.floor(cents/100)+'.'+String(cents%100).padStart(2,'0'),
      resolvedEffect: resolveRechargeEffect(row.effectPreset, idx, valid.length),
      scopeAttr: `h5pkg-${idx}`,
    }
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
// 创建充值单前回读套餐与支付配置；套餐下架、金额或赠送额变化时要求重新选择。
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
onScopeDispose(() => { current?.abort(); working = false; customStyleEl?.remove(); customStyleEl = null })
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" :to="{ name:'login',query:{ redirect:'/wallet/recharge' } }">登录后充值</AccessEntry>
  <div v-else class="recharge-page">
    <section class="balance-panel" aria-label="账户余额">
      <h2>当前可用余额</h2>
      <strong v-if="balance" class="balance-number">¥{{ balance }}</strong>
      <span v-else>{{ readingBalance ? '读取中…' : '暂未读取到余额' }}</span>
      <p>充值及赠额计入余额，到账以交易流水为准。</p>
    </section>
    <LoadFeedback :pending="pending" :error="error" @retry="load" />
    <p v-if="!pending && !error && !choices.length" class="empty">暂无可用充值套餐</p>
    <NeonCardCarousel v-if="carouselItems.length > 1" v-model="selectedId" :items="carouselItems" />
    <fieldset v-if="choices.length" :disabled="busy || !!qr || resultUnknown">
      <legend>充值套餐</legend>
      <div class="package-grid">
        <label v-for="item in choices" :key="item.id" class="package-choice rc-tier-surface" :data-tier="tiers.get(Number(item.priceText))" :data-effect="item.resolvedEffect" :data-rc-scope="item.scopeAttr">
          <input v-model="selectedId" type="radio" name="package" :value="item.id" />
          <span class="package-name">{{ item.name || '余额充值' }}</span>
          <span v-if="item.badgeText || tiers.get(Number(item.priceText))==='premium'" class="premium-label">{{ item.badgeText || (Number(item.bonusText)>0 ? '至尊赠礼' : '尊享档') }}</span>
          <strong class="package-price"><small>¥</small>{{ item.priceText }}</strong>
          <span v-if="Number(item.bonusText)>0" class="package-gift">赠 ¥{{ item.bonusText }}</span>
          <span v-if="item.subtitle" class="package-sub">{{ item.subtitle }}</span>
          <span class="credit">预计到账 ¥{{ item.creditText }}</span>
          <svg v-if="selectedId===item.id" class="selected-mark" viewBox="0 0 20 20" aria-hidden="true"><path d="m5.5 10 3 3 6-6" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>
        </label>
      </div>
    </fieldset>
    <p v-if="config && !channel" class="muted">当前环境没有可用的微信支付方式。</p>
    <p v-if="actionError" role="alert" class="action-error">{{ actionError }}</p>
    <section v-if="qr" class="card stack">
      <img :src="qr" class="qr" alt="微信充值二维码">
      <p>微信扫码支付。请在交易流水中确认到账。</p>
    </section>
    <RouterLink class="ledger-link" :to="{ name:'wallet',query:qr || resultUnknown ? { rechargeReturn:'1' } : {} }">查看余额与流水</RouterLink>
    <div v-if="choices.length && channel && !qr && !resultUnknown" class="payment-dock">
      <div class="summary" aria-live="polite" aria-atomic="true">
        <template v-if="selected"><strong>实付 ¥{{ selected.priceText }}</strong><small>共到账 ¥{{ selected.creditText }}</small></template>
        <span v-else>请选择充值套餐</span>
      </div>
      <button class="button primary" type="button" :disabled="!selected || busy" :aria-busy="busy || undefined" @click="start">立即微信充值</button>
    </div>
  </div>
</template>
<style scoped>
:global(.shell[data-view="wallet-recharge"] .screen) { padding-block-end:0; }
.recharge-page { display:flex;flex-direction:column;min-inline-size:0;gap:var(--ui-space-4);min-height:calc(100dvh - var(--ui-topbar-height) - var(--ui-space-2) - env(safe-area-inset-top)); }
.balance-panel {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  display: grid;
  gap: 5px;
  border-radius: var(--ui-radius-lg);
  padding: 18px 20px;
  background: linear-gradient(135deg, var(--surface) 0%, color-mix(in srgb, var(--accent) 8%, var(--surface)) 100%);
  border: 1px solid color-mix(in srgb, var(--accent) 18%, var(--line));
  box-shadow: var(--theme-elevation, 0 6px 20px rgb(0 0 0 / .04));
  color: var(--text);
}
.balance-panel::after {
  content: "";
  position: absolute;
  z-index: -1;
  right: -28px;
  top: -34px;
  width: 148px;
  height: 148px;
  border-radius: 50%;
  background: radial-gradient(circle, color-mix(in srgb, var(--accent) 16%, transparent), transparent 68%);
  pointer-events: none;
}
.balance-panel h2, .balance-panel p { font-size: var(--ui-font-caption); font-weight: 500; color: var(--muted); margin: 0; }
.balance-number { font-size: clamp(1.85rem,8vw,2.5rem); font-weight: 800; letter-spacing: -.03em; line-height: 1.15; color: var(--text); }
.balance-number,.package-choice,.summary { overflow-wrap:anywhere;font-variant-numeric:tabular-nums; }
fieldset { border:0;min-inline-size:0;margin:0;padding:0; }
legend { font-size:var(--ui-font-section);font-weight:700;padding:0;margin-block-end:12px; }
.package-grid { display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px; }
.package-choice { position:relative;isolation:isolate;display:flex;flex-direction:column;align-items:flex-start;gap:6px;min-width:0;overflow:hidden;
  padding:14px 12px;border:1px solid var(--rc-border,var(--line));border-radius:var(--ui-radius-md);box-shadow:var(--rc-glow,var(--theme-elevation,var(--ui-shadow)));background:var(--rc-bg,var(--surface));color:var(--rc-text,var(--text));
  transition: transform .18s cubic-bezier(.22,1,.36,1), box-shadow .22s ease, border-color .2s ease; }
.package-choice input { position:absolute;inset:0;z-index:1;width:100%;height:100%;opacity:0;cursor:pointer;margin:0; }
.package-choice input:disabled { cursor:default; }
.package-choice:has(:focus-visible) { outline:2px solid var(--focus);outline-offset:3px; }
.package-choice:has(:checked) { outline:2px solid var(--rc-accent,var(--accent));outline-offset:0;transform:translateY(-1px); }
.package-choice:has(:checked):has(:focus-visible) { outline-style:double;outline-width:4px;outline-offset:2px; }
.package-name { padding-inline-end:18px;font-size:.875rem;font-weight:650; }
.package-price { display:block;font-size:clamp(1.2rem,5.5vw,1.8rem);line-height:1.15;letter-spacing:-.025em; }
.package-price small { font-size:.7em;margin-inline-end:2px; }
.package-gift,.premium-label { max-width:100%;border-radius:var(--ui-radius-pill);font-size:.72rem;padding:2px 8px;font-weight:650; }
.package-gift { background:color-mix(in srgb,var(--rc-accent,var(--accent)) 14%,transparent); color:var(--rc-accent,var(--text)); }
.package-sub { font-size:.72rem; color:var(--rc-accent,var(--muted)); line-height:1.35; }
.credit { margin-top:auto;padding-top:5px;color:var(--rc-muted,var(--muted));font-size:.8rem; }
.premium-label { order:-1;background:color-mix(in srgb,var(--rc-accent,var(--accent)) 20%,transparent);color:var(--rc-accent,var(--text));border:1px solid color-mix(in srgb,var(--rc-accent,var(--accent)) 36%,transparent); }
.selected-mark { position:absolute;inset:10px 8px auto auto;width:18px;height:18px;border-radius:50%;background:var(--rc-accent,var(--accent));color:var(--on-accent); }
.package-choice[data-effect="obsidian-gold"] .selected-mark,
.package-choice[data-effect="celestial-prism"] .selected-mark { color:#1a1510; }
.ledger-link { display:inline-flex;align-items:center;align-self:flex-start;min-height:var(--ui-touch);font-weight:600; }
.action-error { color:var(--ui-error); }
.payment-dock { position:sticky;bottom:0;z-index:1;margin:auto calc(-1 * var(--ui-gutter)) 0;padding:10px var(--ui-gutter) max(10px,env(safe-area-inset-bottom));display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;gap:10px;background:var(--surface);border-top:1px solid var(--line); }
.payment-dock .button { border-radius:var(--ui-radius-pill);min-height:46px; }
.summary { display:grid;font-size:.93rem; }
.summary small { color:var(--muted); }
.qr { width:min(100%,280px);justify-self:center;height:auto; }
</style>
