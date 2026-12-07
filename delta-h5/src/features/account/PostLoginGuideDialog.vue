<script setup lang="ts">
import { computed, onBeforeUnmount, ref, useId, watch } from 'vue'
import { useSession } from '../../integrations/session'
import UiIcon from '../../shared/UiIcon.vue'
import { changePassword } from './api'
import { isValidAccountPassword, rotatePostLoginGuideToken } from './onboarding'

const props = defineProps<{
  open: boolean
  needsPassword: boolean
  needsWechatNotice: boolean
}>()

const emit = defineEmits<{
  dismiss: [completed: boolean]
  goWechat: []
}>()

const session = useSession()
const panel = ref<HTMLDialogElement>()
const headingId = useId()
const descId = useId()
const password = ref('')
const confirmation = ref('')
const busy = ref(false)
const error = ref('')
const passwordDone = ref(false)

const showPasswordStep = computed(() => props.needsPassword || passwordDone.value)
const showWechatStep = computed(() => props.needsWechatNotice)
const allCompleted = computed(() => (!props.needsPassword || passwordDone.value) && !props.needsWechatNotice)

watch([panel, () => props.open], () => {
  const el = panel.value
  if (!el) return
  if (props.open) {
    if (el.open) return
    el.removeAttribute('aria-hidden')
    el.inert = false
    el.showModal()
  } else {
    if (el.open) el.close()
    el.inert = true
    el.setAttribute('aria-hidden', 'true')
  }
}, { flush: 'post', immediate: true })

onBeforeUnmount(() => {
  if (panel.value?.open) panel.value.close()
})

function dismiss() {
  if (busy.value) return
  emit('dismiss', allCompleted.value)
}

async function savePassword() {
  const token = session.tokens.user
  if (!token || busy.value || passwordDone.value) return
  if (!isValidAccountPassword(password.value)) {
    error.value = '密码须为 8～32 位，且包含字母和数字'
    return
  }
  if (password.value !== confirmation.value) {
    error.value = '两次输入的密码不一致'
    return
  }
  busy.value = true
  error.value = ''
  try {
    const result = await changePassword(token, {
      currentPassword: '',
      password: password.value,
      confirmation: confirmation.value,
    })
    if (session.tokens.user !== token) return
    if (!result?.token) throw new Error('密码设置结果异常，请稍后在账号安全页核对')
    rotatePostLoginGuideToken(token, result.token)
    session.setToken('user', result.token)
    password.value = ''
    confirmation.value = ''
    passwordDone.value = true
  } catch (err) {
    if (session.tokens.user !== token) return
    error.value = err instanceof Error ? err.message : '密码保存失败'
  } finally {
    busy.value = false
  }
}

function openWechatNotice() {
  if (busy.value) return
  emit('goWechat')
}
</script>

<template>
  <dialog
    ref="panel"
    class="post-login-guide ui-overlay-frame"
    data-presentation="sheet"
    :aria-labelledby="headingId"
    :aria-describedby="descId"
    :aria-busy="busy || undefined"
    @cancel.prevent="dismiss"
  >
    <header class="ui-overlay-head">
      <h2 :id="headingId" class="ui-overlay-title">完善账号设置</h2>
      <button type="button" class="ui-overlay-close" aria-label="关闭" :disabled="busy" @click="dismiss">
        <UiIcon name="ui-close" :size="20" />
      </button>
    </header>

    <div class="ui-overlay-body stack">
      <p :id="descId" class="guide-sub">可现在设置，跳过后未完成项将保留在「我的 → 待办事项」。</p>

      <section v-if="showPasswordStep" class="guide-item stack" aria-label="设置登录密码">
        <div class="guide-item-head">
          <UiIcon name="ui-lock" :size="20" class="guide-icon" />
          <div class="guide-item-copy">
            <strong>设置登录密码</strong>
            <span>设置后可使用手机号和密码快速登录</span>
          </div>
          <span v-if="passwordDone" class="guide-done">
            <UiIcon name="ui-check" :size="15" />已设置
          </span>
        </div>

        <form v-if="!passwordDone" class="stack guide-form" @submit.prevent="savePassword">
          <label class="control">
            <span>新密码</span>
            <input
              v-model="password"
              type="password"
              autocomplete="new-password"
              placeholder="8～32位，包含字母和数字"
              required
              minlength="8"
              maxlength="32"
              :disabled="busy"
            >
          </label>
          <label class="control">
            <span>确认密码</span>
            <input
              v-model="confirmation"
              type="password"
              autocomplete="new-password"
              placeholder="再次输入密码"
              required
              minlength="8"
              maxlength="32"
              :disabled="busy"
            >
          </label>
          <p v-if="error" role="alert" class="guide-error">{{ error }}</p>
          <button type="submit" class="button primary" :disabled="busy" :aria-busy="busy || undefined">
            {{ busy ? '保存中…' : '保存密码' }}
          </button>
        </form>
      </section>

      <section v-if="showWechatStep" class="guide-item guide-wechat" aria-label="绑定微信通知">
        <div class="guide-item-head">
          <UiIcon name="svc-wechat" :size="20" class="guide-icon guide-icon-wechat" />
          <div class="guide-item-copy">
            <strong>绑定微信通知</strong>
            <span>及时接收订单进度、退款和客服回复提醒</span>
          </div>
          <button type="button" class="button primary guide-action" :disabled="busy" @click="openWechatNotice">
            去绑定
          </button>
        </div>
      </section>
    </div>

    <footer class="ui-overlay-foot">
      <button type="button" class="button guide-skip" :disabled="busy" @click="dismiss">
        {{ allCompleted ? '完成' : '暂不设置，跳过' }}
      </button>
    </footer>
  </dialog>
</template>

<style scoped>
.guide-sub {
  margin: 0;
  font-size: .84rem;
  color: var(--muted);
  line-height: 1.45;
}
.guide-item {
  padding: var(--ui-space-3);
  border-radius: var(--ui-radius-md);
  border: 1px solid var(--line);
  background: var(--surface);
}
.guide-item-head {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--ui-space-3);
}
.guide-icon {
  color: var(--text);
  background: transparent;
}
.guide-icon-wechat {
  color: #07c160;
}
.guide-item-copy {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.guide-item-copy strong {
  font-size: .9375rem;
  font-weight: 650;
  line-height: 1.3;
}
.guide-item-copy span {
  font-size: .78rem;
  color: var(--muted);
  line-height: 1.4;
}
.guide-done {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: .8125rem;
  font-weight: 600;
  color: var(--accent);
  white-space: nowrap;
}
.guide-form {
  margin-top: var(--ui-space-1);
}
.guide-error {
  margin: 0;
  font-size: .8125rem;
  color: var(--ui-error);
}
.guide-action {
  min-height: 36px;
  padding-inline: 14px;
  border-radius: var(--ui-radius-pill);
  white-space: nowrap;
}
.guide-skip {
  width: 100%;
  min-height: var(--ui-touch);
  border-radius: var(--ui-radius-pill);
}
</style>
