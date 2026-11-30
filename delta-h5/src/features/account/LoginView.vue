<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { PasswordLoginRequest } from '../../../../contracts/api-types'
import { exchangeWechatTicket, getPolicy, passwordLogin, phoneLogin, resetPassword, sendLoginCode, sendResetCode, startWechatLogin, type Policy, type SmsProof } from './api'
import { inWechat, savePhoneBinding, wechatAuthorizeUrl } from './wechat'
import { useSession } from '../../integrations/session'
import { safeReturn } from '../../app/legacy'
import { validReferral,rememberReferral,currentReferral,clearReferral } from './referral'
import UiIcon from '../../shared/UiIcon.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import SmsForm from './SmsForm.vue'
import PasswordForm from './PasswordForm.vue'
const route = useRoute(), router = useRouter(), session = useSession()
const policy = ref<Policy>(), busy = ref(false), consent = ref(false), error = ref('')
const method = ref<'PHONE'|'WECHAT'|'PASSWORD'|'RESET'>('PHONE')
const passwordForm = ref<InstanceType<typeof PasswordForm>>()
const nextPassword = ref(''), confirmation = ref(''), feedback = ref('')
const target = computed(() => safeReturn(route.query.redirect))
const insideWechat = inWechat(navigator.userAgent)
const invite = computed(() => validReferral(route.query.invite) ?? validReferral(route.query.inviteCode) ?? currentReferral())
const heading=ref<HTMLHeadingElement>()
const methods=computed(()=>[
  {id:'WECHAT' as const,label:'微信登录',enabled:policy.value?.wechatEnabled && insideWechat},
  {id:'PHONE' as const,label:'手机号登录',enabled:policy.value?.phoneEnabled},
  {id:'PASSWORD' as const,label:'密码登录',enabled:policy.value?.passwordEnabled},
].filter(x=>x.enabled))
const alternatives=computed(()=>methods.value.filter(x=>x.id!==method.value))
const active=computed(()=>methods.value.some(x=>x.id===method.value) || (method.value==='RESET' && policy.value?.passwordEnabled))
const titles={WECHAT:'欢迎回来',PHONE:'手机号登录 / 注册',PASSWORD:'密码登录',RESET:'找回密码'}
const hints={WECHAT:'使用微信账号登录或注册',PHONE:'未注册的手机号验证成功后将自动创建账号。',PASSWORD:'仅适用于已设置密码的账号。',RESET:'验证手机号后设置新密码。'}
async function switchMethod(to:typeof method.value){
  if(busy.value)return
  method.value=to;error.value='';feedback.value=''
  await nextTick();heading.value?.focus({preventScroll:true})
}
async function reload() {
  error.value = ''
  try { applyPolicy(await getPolicy()) } catch { error.value = '登录方式加载失败' }
}
function applyPolicy(result: Policy) {
  policy.value = result
  const wechatAvailable=result.wechatEnabled && insideWechat
  if(result.passwordEnabled && route.query.panel==='reset')method.value='RESET'
  else if(wechatAvailable && (result.primaryMethod==='WECHAT' || route.query.panel==='wechat'))method.value='WECHAT'
  else if(result.phoneEnabled)method.value='PHONE'
  else if(result.passwordEnabled)method.value='PASSWORD'
  else if(wechatAvailable)method.value='WECHAT'
}
async function finish(token: string | undefined, back = target.value) {
  if (!token) throw new Error('登录凭据无效')
  session.setToken('user', token)
  clearReferral()
  await router.replace(back)
}
async function phone(input: SmsProof) {
  if (!consent.value || busy.value) return
  busy.value = true; error.value = ''
  try { await finish((await phoneLogin({ ...input, privacyAccepted: true, inviteCode: invite.value })).token) }
  catch (e) { error.value = e instanceof Error ? e.message : '登录失败' }
  finally { busy.value = false }
}
async function password(input: PasswordLoginRequest) {
  if (!consent.value || busy.value) return
  busy.value = true; error.value = ''
  try { await finish((await passwordLogin(input)).token) }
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
  if (!consent.value || busy.value || !insideWechat) return
  busy.value = true; error.value = ''
  try {
    // Keep the callback route accepted by the existing backend. The bootstrap maps it.
    const result = await startWechatLogin('/pages/login/index?redirect=' + encodeURIComponent(target.value), invite.value)
    location.assign(wechatAuthorizeUrl(result.authorizeUrl))
  } catch (e) { error.value = e instanceof Error ? e.message : '微信登录暂不可用' }
  finally { busy.value = false }
}
onMounted(async () => {
  rememberReferral(route.query.invite??route.query.inviteCode)
  const ticket = typeof route.query.wechat_ticket === 'string' ? route.query.wechat_ticket : ''
  if (route.query.wechat_error === '1') error.value = '微信授权未完成，请重新登录'
  if (/^[a-f0-9]{32}$/.test(ticket)) {
    const back = target.value
    busy.value = true
    const query = { ...route.query }; delete query.wechat_ticket
    await router.replace({ name: 'login', query })
    try {
      const result = await exchangeWechatTicket(ticket)
      if (result.bindTicket) {
        savePhoneBinding(result.bindTicket, back)
        await router.replace({ name: 'bind-phone' })
      } else await finish(result.token, back)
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
    <p v-if="policy?.wechatEnabled && !insideWechat" class="muted">在微信内打开可使用微信登录。</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>
    <div v-if="active" class="access-body" :key="method">
      <button v-if="method==='WECHAT'" type="button" class="button primary wechat-start" :disabled="busy || !consent" @click="wechat"><UiIcon name="svc-wechat" :size="22"/>微信快捷登录</button>
      <SmsForm v-else-if="method==='PHONE'" :send="sendLoginCode" :disabled="busy || !consent" label="继续" @complete="phone" />
      <PasswordForm v-else-if="method==='PASSWORD'" ref="passwordForm" :disabled="busy || !consent" @complete="password">
        <template #before-submit><button type="button" class="access-link forgot" :disabled="busy" @click="switchMethod('RESET')">忘记密码？</button></template>
      </PasswordForm>
      <template v-else-if="method==='RESET'">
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
      <label v-if="method!=='RESET'" class="check consent">
        <input v-model="consent" type="checkbox"><span>我已阅读并同意 <RouterLink to="/legal/terms">用户协议</RouterLink> 和 <RouterLink to="/legal/privacy">隐私政策</RouterLink></span>
      </label>
    </footer>
    <p v-if="policy && !policy.available" class="muted">暂未启用登录方式。</p>
  </section>
</template>
<style scoped src="./access-card.css"></style>
