<script setup lang="ts">
import { clearReferral } from './referral'
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { completePhoneBinding, confirmPhoneMerge, sendPhoneBindingCode, type SmsProof, type SmsStart, type TicketResult } from './api'
import { clearPhoneBinding, getPhoneBinding } from './wechat'
import { safeReturn } from '../../app/legacy'
import { useSession } from '../../integrations/session'
import SmsForm from './SmsForm.vue'
const router = useRouter(), route = useRoute(), session = useSession()
const pending = getPhoneBinding()
const confirmation = ref(''), error = ref(''), busy = ref(false)
function currentToken(accountBinding: boolean | undefined) {
  if (!accountBinding) return undefined
  if (!session.tokens.user) throw new Error('请用发起绑定的账号重新登录')
  return session.tokens.user
}
async function finish(result: TicketResult) {
  if (result.confirmationTicket) { confirmation.value = result.confirmationTicket; return }
  if (!result.token) throw new Error('绑定未完成，请重新登录')
  session.setToken('user', result.token)
  clearReferral()
  clearPhoneBinding()
  await router.replace(safeReturn(pending?.returnTo))
}
async function send(body: SmsStart) {
  const attempt = getPhoneBinding()
  if (!attempt) throw new Error('绑定已过期，请重新发起')
  return sendPhoneBindingCode(attempt.ticket, body, currentToken(attempt.accountBinding))
}
async function verify(body: SmsProof) {
  const attempt = getPhoneBinding()
  if (!attempt || busy.value) return
  busy.value = true; error.value = ''
  try {
    const token = currentToken(attempt.accountBinding)
    const result = await completePhoneBinding(attempt.ticket, body, token)
    if (route.name === 'bind-phone' && (!token || token === session.tokens.user)) await finish(result)
  }
  catch (e) { error.value = e instanceof Error ? e.message : '绑定失败' }
  finally { busy.value = false }
}
async function merge() {
  if (!confirmation.value || busy.value) return
  busy.value = true; error.value = ''
  try {
    const token = currentToken(pending?.accountBinding)
    const result = await confirmPhoneMerge(confirmation.value, token)
    if (route.name === 'bind-phone' && (!token || token === session.tokens.user)) await finish(result)
  }
  catch (e) { error.value = e instanceof Error ? e.message : '合并未完成' }
  finally { busy.value = false }
}
function cancel() {
  clearPhoneBinding()
  void router.replace(pending?.accountBinding ? '/account/security' : '/login')
}
</script>
<template>
  <section class="card stack">
    <h2>验证手机号</h2>
    <p v-if="!pending">绑定已过期，请重新发起微信登录。</p>
    <template v-else-if="confirmation">
      <p v-if="pending.accountBinding">手机号已验证。只转移微信绑定，不转移历史订单、押金或余额。</p>
      <p v-else>该手机号已有账号。是否将当前微信绑定到已验证的手机号账号？</p>
      <button class="button primary" :disabled="busy" @click="merge">{{ pending.accountBinding ? '确认转移绑定' : '确认合并' }}</button>
    </template>
    <template v-else>
      <p v-if="pending.maskedPhone">请验证当前账号已绑定的手机号 {{ pending.maskedPhone }}</p>
      <SmsForm :send="send" :disabled="busy" label="验证并绑定" @complete="verify" />
    </template>
    <p v-if="error" role="alert">{{ error }}</p>
    <button class="button" :disabled="busy" @click="cancel">{{ pending?.accountBinding ? '返回账号安全' : '返回登录' }}</button>
  </section>
</template>
