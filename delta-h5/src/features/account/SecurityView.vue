<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { onMounted, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useSession } from '../../integrations/session'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'
import { changePassword, finishAccountWechat, getAccountSecurity, startAccountWechat, unbindAccountWechat, type SecurityStatus } from './api'
import { inWechat, savePhoneBinding, wechatAuthorizeUrl } from './wechat'
import { isValidAccountPassword } from './onboarding'

const route = useRoute(), router = useRouter(), session = useSession()
const status = shallowRef<SecurityStatus>()
const pending = ref(false), busy = ref(false), error = ref(''), actionError = ref(''), feedback = ref('')
const editing = ref(false), confirmingUnbind = ref(false), current = ref(''), password = ref(''), confirmation = ref('')
const unbindTrigger=ref<HTMLButtonElement>()
let readJob: AbortController | undefined
const insideWechat = inWechat(navigator.userAgent)
const active = (token: string) => route.name === 'account-security' && session.tokens.user === token
async function load() {
  readJob?.abort()
  const token = session.tokens.user
  if (!token) return
  const { signal } = readJob = new AbortController()
  pending.value = true; error.value = ''
  try {
    const result = await getAccountSecurity(token, signal)
    if (!signal.aborted && active(token)) {
      status.value = result
      if (route.query.setup === 'password' && result.passwordLoginEnabled && result.phoneBound && !result.passwordSet) {
        editing.value = true
      }
    }
  } catch (err) {
    if (!signal.aborted && active(token)) error.value = err instanceof Error ? err.message : '读取账号安全失败'
  } finally { if (!signal.aborted) pending.value = false }
}
function clear() {
  current.value = ''; password.value = ''; confirmation.value = ''; editing.value = false
}
watch(()=>session.tokens.user,token=>{
  readJob?.abort();status.value=undefined;confirmingUnbind.value=false;clear()
  error.value='';actionError.value='';feedback.value='';pending.value=false
  if(token && active(token))void load()
},{flush:'sync'})
async function updatePassword() {
  const token = session.tokens.user
  if (!token || busy.value || !status.value?.phoneBound || !status.value.passwordLoginEnabled) return
  if (!isValidAccountPassword(password.value)) { actionError.value = '密码须为 8～32 位，且包含字母和数字'; return }
  if (password.value !== confirmation.value) { actionError.value = '两次输入的密码不一致'; return }
  if (status.value.passwordSet && !current.value) { actionError.value = '请输入当前密码'; return }
  await action(async () => {
    const result = await changePassword(token, { currentPassword: current.value, password: password.value, confirmation:confirmation.value })
    if (!active(token)) return
    if (!result?.token) throw new Error('无法确认密码修改结果，请重新登录核对')
    session.setToken('user', result.token)
    clear(); feedback.value = '密码已保存'
    if(result.token===token)await load() // a rotated token already started its own scoped read
  })
}
async function bind() {
  const token = session.tokens.user
  if (!token || !insideWechat || !status.value?.wechatAvailable) return
  await action(async () => {
    const result = await startAccountWechat(token)
    if (active(token)) location.assign(wechatAuthorizeUrl(result.authorizeUrl))
  })
}
async function unbind() {
  const token = session.tokens.user
  if (!token || !confirmingUnbind.value || !status.value?.phoneBound || !status.value.wechatBound) return
  await action(async () => {
    await unbindAccountWechat(token)
    if (!active(token)) return
    confirmingUnbind.value = false
    feedback.value = '微信已解绑'; await load()
  })
}
async function action(run: () => Promise<void>) {
  if (busy.value) return
  const owner=session.tokens.user
  busy.value = true; actionError.value = ''; feedback.value = ''
  try { await run() }
  catch (err) { if(active(owner))actionError.value = err instanceof Error ? err.message : '操作失败' }
  finally { busy.value = false }
}
onMounted(async () => {
  const ticket = typeof route.query.wechat_ticket === 'string' ? route.query.wechat_ticket : ''
  const failed = route.query.wechat_error === '1'
  const token = session.tokens.user
  if (ticket || failed) {
    const query = { ...route.query }; delete query.wechat_ticket; delete query.wechat_error
    await router.replace({ name: 'account-security', query })
  }
  if (token && /^[a-f0-9]{32}$/.test(ticket)) {
    await action(async () => {
      // Authenticated binding is distinct from exchanging a public login ticket.
      const result = await finishAccountWechat(ticket, token)
      if (!active(token)) return
      if (result?.bindTicket) {
        savePhoneBinding(result.bindTicket, '/account/security', { maskedPhone: result.maskedPhone })
        await router.replace({ name:'bind-phone' })
      } else feedback.value = '微信已绑定'
    })
  } else if (ticket || failed) actionError.value = '微信授权未完成，请重新发起绑定'
  if (active(session.tokens.user)) await load()
})
onScopeDispose(() => { readJob?.abort(); clear() })
</script>

<template>
  <AccessEntry v-if="!session.tokens.user" :to="{ name:'login', query:{ redirect:'/account/security' } }">登录管理账号</AccessEntry>
  <LoadFeedback :pending="(pending || busy) && !status" :error="error" @retry="load" />
  <template v-if="status && session.tokens.user && !error">
    <section class="card stack" aria-label="登录方式">
      <div class="heading"><h2>手机号</h2><p>{{ status.phoneBound ? status.phone : '未绑定' }}</p></div>
      <button v-if="!status.phoneBound && status.wechatBound && status.wechatAvailable && insideWechat" class="button" :disabled="busy" @click="bind">验证并绑定手机号</button>
      <div class="heading wechat-row"><h2>微信账号</h2><p>{{ status.wechatBound ? '已绑定' : '未绑定' }}</p></div>
      <template v-if="status.wechatBound && status.phoneBound">
        <button ref="unbindTrigger" class="button" aria-haspopup="dialog" :disabled="busy" @click="actionError='';confirmingUnbind=true">解绑微信</button>
        <ConfirmPrompt :open="confirmingUnbind" :return-focus="unbindTrigger" title="解绑微信？" action-label="确认解绑" :busy="busy" :error="actionError"
          description="解绑后可用手机号登录，此微信不再接收该账号的公众号通知。"
          @dismiss="confirmingUnbind=false" @confirm="unbind" />
      </template>
      <template v-else-if="!status.wechatBound && status.wechatAvailable && status.phoneBound">
        <button v-if="insideWechat" class="button" :disabled="busy" @click="bind">绑定微信</button>
        <p v-else class="muted">请在微信内打开后绑定。</p>
      </template>
    </section>
    <section v-if="status.passwordLoginEnabled && status.phoneBound" class="card stack">
      <h2>登录密码</h2>
      <button v-if="!editing" class="button" :disabled="busy" @click="editing = true">{{ status.passwordSet ? '修改密码' : '设置密码' }}</button>
      <form v-else class="stack" @submit.prevent="updatePassword">
        <label v-if="status.passwordSet" class="control">当前密码<input v-model="current" type="password" autocomplete="current-password" required maxlength="32"></label>
        <label class="control">新密码<input v-model="password" type="password" autocomplete="new-password" required minlength="8" maxlength="32"></label>
        <label class="control">确认新密码<input v-model="confirmation" type="password" autocomplete="new-password" required minlength="8" maxlength="32"></label>
        <div class="cards">
          <button class="button" type="button" :disabled="busy" @click="clear">取消</button>
          <button class="button primary" type="submit" :disabled="busy">保存密码</button>
        </div>
        <RouterLink class="button" :to="{ name:'login', query:{ panel:'reset', redirect:'/account/security' } }">忘记密码</RouterLink>
      </form>
    </section>
  </template>
  <p v-if="actionError && !confirmingUnbind" role="alert">{{ actionError }}</p>
  <p v-if="feedback" role="status">{{ feedback }}</p>
</template>

<style scoped>
.wechat-row { padding-block-start:var(--ui-space-2); }
.heading { gap: var(--ui-space-2); flex-wrap: wrap; overflow-wrap: anywhere; }
</style>
