<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { getCaptcha, type SmsProof, type SmsStart } from './api'
const props = defineProps<{
  send: (input: SmsStart) => Promise<{ requestId: string; retryAfter?: number }>
  disabled?: boolean
  label: string
}>()
const emit = defineEmits<{ complete: [SmsProof] }>()
const phone = ref(''), challenge = ref(''), code = ref('')
const captchaId = ref(''), image = ref(''), sentTo = ref(''), requestId = ref('')
const processing = ref(false), error = ref(''), seconds = ref(0)
let timer: ReturnType<typeof setInterval> | undefined
let disposed = false
watch(phone, () => { requestId.value = ''; code.value = '' })
async function refresh() {
  if (disposed) return
  captchaId.value = ''; image.value = ''; challenge.value = ''
  try {
    const result = await getCaptcha()
    if (disposed) return
    if (!/^data:image\/png;base64,[a-zA-Z0-9+/=]+$/.test(result.image)) throw new Error('图形验证码无效')
    captchaId.value = result.captchaId; image.value = result.image
  } catch { if (!disposed) error.value = '图形验证码加载失败' }
}
async function send() {
  if (processing.value || seconds.value > 0 || props.disabled) return
  if (!/^1\d{10}$/.test(phone.value) || !/^\d{6}$/.test(challenge.value) || !captchaId.value) {
    error.value = '请输入手机号和图形验证码'; return
  }
  processing.value = true; error.value = ''
  const dest = phone.value
  try {
    const result = await props.send({ phone: dest, captchaId: captchaId.value, captchaCode: challenge.value })
    if (disposed) return
    if (phone.value === dest) { requestId.value = result.requestId; sentTo.value = dest }
    seconds.value = Math.max(1, Number(result.retryAfter) || 60)
    const end = Date.now() + seconds.value * 1000
    clearInterval(timer)
    timer = setInterval(() => {
      seconds.value = Math.max(0, Math.ceil((end - Date.now()) / 1000))
      if (!seconds.value) clearInterval(timer)
    }, 250)
  } catch (e) { if (!disposed) error.value = e instanceof Error ? e.message : '发送失败' }
  finally { await refresh(); processing.value = false }
}
function submit() {
  if (props.disabled || processing.value) return
  if (!requestId.value || sentTo.value !== phone.value || !/^\d{6}$/.test(code.value)) {
    error.value = '请先获取并填写短信验证码'; return
  }
  emit('complete', { phone: phone.value, requestId: requestId.value, code: code.value })
}
onMounted(refresh)
onUnmounted(() => { disposed = true; clearInterval(timer) })
</script>
<template>
  <form class="stack" @submit.prevent="submit">
    <label class="control"><span>手机号</span><input placeholder=" " v-model.trim="phone" name="phone" type="tel" autocomplete="tel" maxlength="11"></label>
    <div class="challenge-row">
      <label class="control"><span>图形验证码</span><input placeholder=" " v-model.trim="challenge" name="captcha" inputmode="numeric" maxlength="6"></label>
      <button type="button" class="button captcha-button" :aria-label="image ? '换一张图形验证码' : '刷新验证码'" @click="refresh" :disabled="processing">
        <img v-if="image" :src="image" alt="图形验证码" width="120" height="38" />
        <span class="captcha-caption">{{ image ? '换一张' : '刷新验证码' }}</span>
      </button>
    </div>
    <div class="challenge-row">
      <label class="control"><span>短信验证码</span><input placeholder=" " v-model.trim="code" name="sms" inputmode="numeric" autocomplete="one-time-code" maxlength="6"></label>
      <button type="button" class="button" :disabled="disabled || processing || seconds > 0" @click="send">{{ seconds > 0 ? seconds + ' 秒后重发' : '获取验证码' }}</button>
    </div>
    <button class="button primary" type="submit" :disabled="disabled || processing">{{ label }}</button>
    <p v-if="error" role="alert">{{ error }}</p>
  </form>
</template>
<style scoped src="./challenge-row.css"></style>
