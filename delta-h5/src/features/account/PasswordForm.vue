<script setup lang="ts">
import { onMounted, ref } from 'vue'
import type { PasswordLoginRequest } from '../../../../contracts/api-types'
import { getCaptcha } from './api'
const props = defineProps<{ disabled?: boolean }>()
const emit = defineEmits<{ complete: [PasswordLoginRequest] }>()
const phone = ref(''), password = ref(''), captchaCode = ref(''), captchaId = ref(''), image = ref(''), error = ref('')
const showPassword=ref(false)
let request = 0
async function refresh() {
  const seq = ++request
  captchaId.value = ''; captchaCode.value = ''; image.value = ''
  try {
    const next = await getCaptcha()
    if (seq !== request) return
    if (!/^data:image\/png;base64,[a-zA-Z0-9+/=]+$/.test(next.image)) throw new Error()
    captchaId.value = next.captchaId; image.value = next.image
  } catch { if (seq === request) error.value = '验证码加载失败' }
}
function submit() {
  if (props.disabled) return
  if (!/^1\d{10}$/.test(phone.value) || !password.value || !/^\d{6}$/.test(captchaCode.value) || !captchaId.value) {
    error.value = '请填写手机号、密码和图形验证码'; return
  }
  error.value = ''
  emit('complete', { phone: phone.value, password: password.value, captchaId: captchaId.value, captchaCode: captchaCode.value })
}
onMounted(refresh)
defineExpose({ refresh })
</script>
<template>
  <form class="stack" @submit.prevent="submit">
    <label class="control"><span>手机号</span><input placeholder=" " v-model.trim="phone" type="tel" autocomplete="username" maxlength="11"></label>
    <div class="challenge-row password-row"><label class="control"><span>密码</span><input placeholder=" " v-model="password" :type="showPassword ? 'text' : 'password'" autocomplete="current-password"></label>
      <button type="button" class="button" aria-label="显示密码" :aria-pressed="showPassword" @click="showPassword=!showPassword">{{ showPassword ? '隐藏' : '显示' }}</button>
    </div>
    <div class="challenge-row">
      <label class="control"><span>图形验证码</span><input placeholder=" " v-model.trim="captchaCode" inputmode="numeric" maxlength="6"></label>
      <button class="button" type="button" @click="refresh" :disabled="disabled">
        <img v-if="image" :src="image" width="120" height="38" alt="图形验证码"><span :class="{'visually-hidden':image}">刷新验证码</span>
      </button>
    </div>
    <slot name="before-submit" />
    <button class="button primary" type="submit" :disabled="disabled">登录</button>
    <p v-if="error" role="alert">{{ error }}</p>
  </form>
</template>
<style scoped src="./challenge-row.css"></style>
