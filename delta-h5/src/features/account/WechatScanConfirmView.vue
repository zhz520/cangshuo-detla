<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { cancelWechatQrScan, confirmWechatQrScan, startWechatQrMobileAuth } from './api'
import { inWechat, wechatAuthorizeUrl } from './wechat'
import UiIcon from '../../shared/UiIcon.vue'

const route = useRoute()
const insideWechat = inWechat(navigator.userAgent)
const sid = computed(() => (typeof route.query.sid === 'string' && /^[a-f0-9]{32}$/.test(route.query.sid) ? route.query.sid : ''))
const confirmToken = computed(() => (typeof route.query.confirm === 'string' && /^[a-f0-9]{32}$/.test(route.query.confirm) ? route.query.confirm : ''))
const nickname = computed(() => (typeof route.query.nick === 'string' ? route.query.nick.trim() : ''))
const initialError = computed(() => (typeof route.query.error === 'string' ? route.query.error.trim() : ''))

const busy = ref(false)
const done = ref<'CONFIRMED' | 'CANCELLED' | ''>('')
const error = ref(initialError.value)

async function authorize() {
  if (!sid.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    const res = await startWechatQrMobileAuth(sid.value)
    location.assign(wechatAuthorizeUrl(res.authorizeUrl))
  } catch (err) {
    error.value = err instanceof Error ? err.message : '无法拉起微信授权，请刷新电脑端二维码后重扫'
  } finally {
    busy.value = false
  }
}

async function confirmLogin() {
  if (!sid.value || !confirmToken.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    await confirmWechatQrScan(sid.value, confirmToken.value)
    done.value = 'CONFIRMED'
  } catch (err) {
    error.value = err instanceof Error ? err.message : '确认登录失败，请重新扫描电脑端二维码'
  } finally {
    busy.value = false
  }
}

async function cancelLogin() {
  if (!sid.value || !confirmToken.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    await cancelWechatQrScan(sid.value, confirmToken.value)
    done.value = 'CANCELLED'
  } catch (err) {
    error.value = err instanceof Error ? err.message : '操作失败'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="card access-card scan-confirm-card" aria-labelledby="scan-confirm-title">
    <header class="access-heading scan-head">
      <UiIcon name="svc-wechat" :size="36" class="scan-brand-icon" />
      <h2 id="scan-confirm-title">微信扫码登录确认</h2>
      <p v-if="done === 'CONFIRMED'">已确认登录，请返回电脑或外部浏览器继续操作。</p>
      <p v-else-if="done === 'CANCELLED'">已取消本次外部浏览器登录授权。</p>
      <p v-else-if="!insideWechat">请使用手机微信「扫一扫」扫描电脑端或外部浏览器的登录二维码。</p>
      <p v-else-if="confirmToken">
        {{ nickname ? `微信账号「${nickname}」` : '当前微信账号' }}正在授权外部浏览器登录，请确认是本人操作。
      </p>
      <p v-else-if="sid">即将验证当前微信身份，用于授权外部浏览器登录本站点。</p>
      <p v-else>二维码参数无效或已过期，请在外部浏览器刷新二维码后重扫。</p>
    </header>

    <p v-if="error" role="alert">{{ error }}</p>

    <div v-if="!done && insideWechat && sid" class="access-body scan-actions">
      <template v-if="confirmToken">
        <button type="button" class="button primary" :disabled="busy" @click="confirmLogin">
          {{ busy ? '正在确认…' : '确认登录' }}
        </button>
        <button type="button" class="button" :disabled="busy" @click="cancelLogin">取消本次登录</button>
      </template>
      <button v-else type="button" class="button primary" :disabled="busy" @click="authorize">
        {{ busy ? '正在前往微信授权…' : '继续验证微信身份' }}
      </button>
    </div>
  </section>
</template>

<style scoped src="./access-card.css"></style>
<style scoped>
.scan-head {
  align-items: center;
  text-align: center;
}
.scan-brand-icon {
  color: #07c160;
}
.scan-actions {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
</style>
