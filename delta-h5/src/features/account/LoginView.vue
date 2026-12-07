<script setup lang="ts">
import { computed, nextTick, onMounted, onScopeDispose, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { PasswordLoginRequest } from '../../../../contracts/api-types'
import {
  exchangeWechatTicket, getPolicy, passwordLogin, phoneLogin, pollWechatQrStatus,
  resetPassword, sendLoginCode, sendResetCode, startWechatLogin, startWechatQrLogin,
  type Policy, type SmsProof, type WechatQrStatus
} from './api'
import { inWechat, savePhoneBinding, wechatAuthorizeUrl } from './wechat'
import { useSession } from '../../integrations/session'
import { safeReturn } from '../../app/legacy'
import { validReferral, rememberReferral, currentReferral, clearReferral } from './referral'
import { markPostLoginGuide } from './onboarding'
import UiIcon from '../../shared/UiIcon.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import SmsForm from './SmsForm.vue'
import PasswordForm from './PasswordForm.vue'

const route = useRoute(), router = useRouter(), session = useSession()
const policy = ref<Policy>(), busy = ref(false), consent = ref(false), error = ref('')
const method = ref<'PHONE' | 'WECHAT' | 'PASSWORD' | 'RESET'>('PHONE')
const passwordForm = ref<InstanceType<typeof PasswordForm>>()
const nextPassword = ref(''), confirmation = ref(''), feedback = ref('')
const target = computed(() => safeReturn(route.query.redirect))
const insideWechat = inWechat(navigator.userAgent)
const invite = computed(() => validReferral(route.query.invite) ?? validReferral(route.query.inviteCode) ?? currentReferral())
const heading = ref<HTMLHeadingElement>()

const qrImage = ref('')
const qrStatus = ref<WechatQrStatus['status'] | ''>('')
let pollGeneration = 0
let qrPollTimer: number | undefined

function stopQrPoll() {
  ++pollGeneration
  if (qrPollTimer) {
    window.clearInterval(qrPollTimer)
    qrPollTimer = undefined
  }
}
onScopeDispose(stopQrPoll)

const wechatCanUse = computed(() => Boolean(insideWechat ? policy.value?.wechatEnabled : policy.value?.wechatQrEnabled))
const methods = computed(() => [
  { id: 'WECHAT' as const, label: insideWechat ? '微信登录' : '微信扫码登录', enabled: wechatCanUse.value },
  { id: 'PHONE' as const, label: '手机号登录', enabled: policy.value?.phoneEnabled },
  { id: 'PASSWORD' as const, label: '密码登录', enabled: policy.value?.passwordEnabled },
].filter(x => x.enabled))
const alternatives = computed(() => methods.value.filter(x => x.id !== method.value))
const active = computed(() => methods.value.some(x => x.id === method.value) || (method.value === 'RESET' && policy.value?.passwordEnabled))
const titles = computed(() => ({
  WECHAT: insideWechat ? '欢迎回来' : '微信扫码登录',
  PHONE: '手机号登录 / 注册',
  PASSWORD: '密码登录',
  RESET: '找回密码'
}))
const hints = computed(() => ({
  WECHAT: insideWechat ? '使用微信账号登录或注册' : '使用手机微信扫一扫登录或注册',
  PHONE: '未注册的手机号验证成功后将自动创建账号。',
  PASSWORD: '仅适用于已设置密码的账号。',
  RESET: '验证手机号后设置新密码。'
}))

async function switchMethod(to: typeof method.value) {
  if (busy.value) return
  stopQrPoll()
  qrImage.value = ''
  qrStatus.value = ''
  method.value = to
  error.value = ''
  feedback.value = ''
  await nextTick()
  heading.value?.focus({ preventScroll: true })
}

async function reload() {
  error.value = ''
  try { applyPolicy(await getPolicy()) } catch { error.value = '登录方式加载失败' }
}

function applyPolicy(result: Policy) {
  policy.value = result
  const wechatAvailable = Boolean(insideWechat ? result.wechatEnabled : result.wechatQrEnabled)
  if (result.passwordEnabled && route.query.panel === 'reset') method.value = 'RESET'
  else if (wechatAvailable && (result.primaryMethod === 'WECHAT' || route.query.panel === 'wechat')) method.value = 'WECHAT'
  else if (result.phoneEnabled) method.value = 'PHONE'
  else if (result.passwordEnabled) method.value = 'PASSWORD'
  else if (wechatAvailable) method.value = 'WECHAT'
}

async function finish(token: string | undefined, back = target.value, userId?: number | string | null) {
  if (!token) throw new Error('登录凭据无效')
  session.setToken('user', token)
  markPostLoginGuide(token, userId)
  clearReferral()
  await router.replace(back)
}

async function completeTicket(ticket: string, back = target.value) {
  const result = await exchangeWechatTicket(ticket)
  if (result.bindTicket) {
    savePhoneBinding(result.bindTicket, back)
    await router.replace({ name: 'bind-phone' })
  } else {
    await finish(result.token, back, result.userId)
  }
}

async function phone(input: SmsProof) {
  if (!consent.value || busy.value) return
  busy.value = true; error.value = ''
  try {
    const res = await phoneLogin({ ...input, privacyAccepted: true, inviteCode: invite.value })
    await finish(res.token, target.value, res.userId)
  }
  catch (e) { error.value = e instanceof Error ? e.message : '登录失败' }
  finally { busy.value = false }
}

async function password(input: PasswordLoginRequest) {
  if (!consent.value || busy.value) return
  busy.value = true; error.value = ''
  try {
    const res = await passwordLogin(input)
    await finish(res.token, target.value, res.userId)
  }
  catch (e) {
    error.value = e instanceof Error ? e.message : '登录失败'
    await passwordForm.value?.refresh()
  } finally { busy.value = false }
}

async function reset(input: SmsProof) {
  if (busy.value) return
  if (!nextPassword.value || nextPassword.value !== confirmation.value) { error.value = '两次输入的密码必须一致'; return }
  busy.value = true; error.value = ''
  try {
    await resetPassword({ ...input, password: nextPassword.value, confirmation: confirmation.value })
    nextPassword.value = ''; confirmation.value = ''; method.value = 'PASSWORD'; feedback.value = '密码已重置，请登录。'
  } catch (e) { error.value = e instanceof Error ? e.message : '重置失败' }
  finally { busy.value = false }
}

async function wechat() {
  if (!consent.value || busy.value) return
  busy.value = true; error.value = ''; feedback.value = ''
  stopQrPoll()
  const generation = pollGeneration
  try {
    const returnPath = '/pages/login/index?redirect=' + encodeURIComponent(target.value)
    if (insideWechat) {
      const result = await startWechatLogin(returnPath, invite.value)
      if (generation !== pollGeneration) return
      location.assign(wechatAuthorizeUrl(result.authorizeUrl))
      return
    }
    const result = await startWechatQrLogin(returnPath, invite.value)
    if (result.mode === 'OPEN_WEB' && result.authorizeUrl) {
      if (generation !== pollGeneration) return
      location.assign(wechatAuthorizeUrl(result.authorizeUrl))
      return
    }
    if (!result.scanId || !result.pollSecret || !result.qrUrl) {
      throw new Error('二维码生成失败，请重试')
    }
    if (generation !== pollGeneration) return
    const { default: QRCode } = await import('qrcode')
    const image = await QRCode.toDataURL(result.qrUrl, { width: 220, margin: 1 })
    if (generation !== pollGeneration) return
    qrImage.value = image
    qrStatus.value = 'PENDING'
    const scanId = result.scanId, pollSecret = result.pollSecret
    let polling = false
    qrPollTimer = window.setInterval(async () => {
      if (polling || generation !== pollGeneration) return
      polling = true
      try {
        const res = await pollWechatQrStatus(scanId, pollSecret)
        if (generation !== pollGeneration) return
        qrStatus.value = res.status
        if (res.status === 'CONFIRMED' && res.ticket) {
          stopQrPoll()
          busy.value = true
          try { await completeTicket(res.ticket) }
          catch (e) { error.value = e instanceof Error ? e.message : '微信登录凭据已失效' }
          finally { busy.value = false }
        } else if (res.status === 'EXPIRED' || res.status === 'CANCELLED') {
          stopQrPoll()
        }
      } catch {
        if (generation !== pollGeneration) return
        stopQrPoll()
        qrStatus.value = 'EXPIRED'
      } finally { polling = false }
    }, 2000)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '微信登录暂不可用'
  } finally {
    busy.value = false
  }
}

onMounted(async () => {
  rememberReferral(route.query.invite ?? route.query.inviteCode)
  const ticket = typeof route.query.wechat_ticket === 'string' ? route.query.wechat_ticket : ''
  if (route.query.wechat_error === '1') error.value = '微信授权未完成，请重新登录'
  if (/^[a-f0-9]{32}$/.test(ticket)) {
    const back = target.value
    busy.value = true
    const query = { ...route.query }; delete query.wechat_ticket
    await router.replace({ name: 'login', query })
    try {
      await completeTicket(ticket, back)
      return
    } catch (e) { error.value = e instanceof Error ? e.message : '微信登录凭据已失效' }
    finally { busy.value = false }
  }
  try { applyPolicy(await getPolicy()) } catch { if (!error.value) error.value = '登录方式加载失败' }
})
</script>

<template>
  <section class="card access-card" :data-method="active ? method : undefined" aria-labelledby="access-title">
    <header class="access-heading">
      <h2 id="access-title" ref="heading" tabindex="-1">{{ active ? titles[method] : '登录账号' }}</h2>
      <p v-if="active">{{ hints[method] }}</p>
    </header>
    <LoadFeedback v-if="!policy && !busy && !error" :pending="true" />
    <p v-if="busy" role="status">正在处理登录</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <button v-if="!policy && error && !busy" type="button" class="button" @click="reload">重试</button>
    <p v-if="policy?.reason" class="muted">{{ policy.reason }}</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>
    <div v-if="active" class="access-body" :key="method">
      <template v-if="method === 'WECHAT'">
        <div v-if="!insideWechat && qrImage" class="wechat-qr-box">
          <img :src="qrImage" alt="微信扫码登录二维码" class="wechat-qr-img" width="200" height="200">
          <p v-if="qrStatus === 'SCANNED'" role="status" class="qr-tip qr-scanned">已扫码，请在手机微信上点击「确认登录」</p>
          <p v-else-if="qrStatus === 'CANCELLED'" role="status" class="qr-tip">已在手机端取消登录，请重新生成二维码</p>
          <p v-else-if="qrStatus === 'EXPIRED'" role="status" class="qr-tip">二维码已过期，请刷新</p>
          <p v-else class="qr-tip">请打开手机微信「扫一扫」完成登录</p>
          <button type="button" class="button" :disabled="busy || !consent" @click="wechat">刷新二维码</button>
        </div>
        <button v-else type="button" class="button primary wechat-start" :disabled="busy || !consent" @click="wechat">
          <UiIcon name="svc-wechat" :size="22" />{{ insideWechat ? '微信快捷登录' : '获取微信登录二维码' }}
        </button>
      </template>
      <SmsForm v-else-if="method === 'PHONE'" :send="sendLoginCode" :disabled="busy || !consent" label="继续" @complete="phone" />
      <PasswordForm v-else-if="method === 'PASSWORD'" ref="passwordForm" :disabled="busy || !consent" @complete="password">
        <template #before-submit><button type="button" class="access-link forgot" :disabled="busy" @click="switchMethod('RESET')">忘记密码？</button></template>
      </PasswordForm>
      <template v-else-if="method === 'RESET'">
        <label class="control"><span>新密码</span><input v-model="nextPassword" placeholder=" " type="password" autocomplete="new-password"></label>
        <label class="control"><span>确认新密码</span><input v-model="confirmation" placeholder=" " type="password" autocomplete="new-password"></label>
        <SmsForm :send="sendResetCode" :disabled="busy" label="重置密码" @complete="reset" />
      </template>
    </div>
    <footer v-if="active" class="access-footer">
      <nav v-if="alternatives.length" aria-label="其他登录方式" class="access-alternatives">
        <span class="alternatives-title">其他登录方式</span>
        <div class="method-options"><button v-for="option in alternatives" :key="option.id" type="button" class="access-link" :disabled="busy" @click="switchMethod(option.id)">{{ option.label }}</button></div>
      </nav>
      <label v-if="method !== 'RESET'" class="check consent">
        <input v-model="consent" type="checkbox"><span>我已阅读并同意 <RouterLink to="/legal/terms">用户协议</RouterLink> 和 <RouterLink to="/legal/privacy">隐私政策</RouterLink></span>
      </label>
    </footer>
    <p v-if="policy && !policy.available" class="muted">暂未启用登录方式。</p>
  </section>
</template>

<style scoped src="./access-card.css"></style>
<style scoped>
.wechat-qr-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 16px 12px;
  border: 1px solid var(--line, #e6e8ec);
  border-radius: 14px;
  background: var(--surface-raised, #fff);
}
.wechat-qr-img {
  display: block;
  width: 200px;
  height: 200px;
  border-radius: 10px;
}
.qr-tip {
  margin: 0;
  font-size: 13px;
  color: var(--ink-muted, #667085);
  text-align: center;
}
.qr-scanned {
  color: #07c160;
  font-weight: 600;
}
</style>
