<script setup lang="ts">
import { computed, onMounted, onScopeDispose, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getNoticeBinding, startNoticeBinding, finishNoticeBinding, removeNoticeBinding, type BindingStatus } from './api'
import { clearNoticeAttempt, getNoticeAttempt, inWechat, saveNoticeAttempt, wechatAuthorizeUrl } from './wechat'
import { useSession } from '../../integrations/session'
import type { Role } from '../../integrations/http'
import UiIcon from '../../shared/UiIcon.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'

const route = useRoute(), router = useRouter(), session = useSession()
const stableRole = (value: unknown): Role => value === 'player' || value === 'cs' ? value : 'user'
const role = ref<Role>(stableRole(route.query.role))
const token = computed(() => session.tokens[role.value])
const status = ref<BindingStatus>(), busy = ref(false), error = ref(''), copied = ref(false), confirmRemoval = ref(false)
const removeTrigger=ref<HTMLButtonElement>()
const insideWechat = inWechat(navigator.userAgent)
let revision=0, initialized=false
const current=(r:number)=>revision===r && route.name==='wechat-notice'
// The router can reuse this view when only ?role changes. An already-open
// confirmation or delayed response must never act on a different identity.
watch(()=>route.query.role,next=>{
  if(route.name==='wechat-notice' && !route.query.state && !route.query.code)role.value=stableRole(next)
},{flush:'sync'})
watch([role,token],()=>{
  ++revision;status.value=undefined;confirmRemoval.value=false;copied.value=false;error.value=''
  if(initialized){busy.value=false;void retryStatus()}
},{flush:'sync'})
onScopeDispose(()=>{++revision;initialized=false})

const roleLabel = computed(() => role.value === 'player' ? '打手' : role.value === 'cs' ? '客服' : '客户')
const scenarioCatalog: Array<{ key: string; label: string; desc: string }> = [
  { key: 'new_order', label: '新订单提醒', desc: '下单、指派或新待接订单' },
  { key: 'order_status', label: '订单进度', desc: '接单、服务完成与订单确认' },
  { key: 'refund_status', label: '退款/提现', desc: '退款处理与提现打款结果' },
  { key: 'complaint_status', label: '投诉处理', desc: '投诉受理及最终仲裁结论' },
  { key: 'staff_review', label: '资料审核', desc: '主页资料或入驻资料审核结果' },
  { key: 'staff_approved', label: '入驻通过', desc: '打手或员工录入审批通过通知' },
]
const visibleScenarios = computed(() => {
  const ready = new Set(status.value?.readyScenarios ?? [])
  return scenarioCatalog
    .filter(item => item.key !== 'staff_approved' || role.value !== 'user')
    .map(item => ({
      ...item,
      ready: ready.has(item.key)
    }))
})

async function load() {
  const r=revision
  if (!token.value || !current(r)) return
  const result=await getNoticeBinding(role.value, token.value)
  if(current(r))status.value=result
}
async function retryStatus() {
  if (busy.value || !token.value) return
  const r=revision
  busy.value = true; error.value = ''
  try { await load() } catch { if(current(r))error.value = '通知状态加载失败' }
  finally { if(current(r))busy.value = false }
}
async function start() {
  if (!insideWechat || !token.value || busy.value) return
  const r=revision
  busy.value = true; error.value = ''
  try {
    const url = wechatAuthorizeUrl(await startNoticeBinding(role.value, token.value))
    if(!current(r))return
    saveNoticeAttempt(role.value, url)
    location.assign(url)
  } catch (e) { if(current(r))error.value = e instanceof Error ? e.message : '绑定暂不可用' }
  finally { if(current(r))busy.value = false }
}
async function copyPageUrl() {
  copied.value = false
  const target = new URL(location.href)
  target.searchParams.set('role', role.value)
  try {
    await navigator.clipboard.writeText(target.toString())
    copied.value = true
  } catch {
    error.value = '复制失败，请手动复制浏览器链接到微信中打开'
  }
}
async function remove() {
  const r=revision
  if (busy.value || !current(r) || !token.value || !confirmRemoval.value || !status.value?.bound) return
  busy.value = true; confirmRemoval.value = false; error.value = ''
  try { await removeNoticeBinding(role.value, token.value); if(current(r))await load() }
  catch { if(current(r))error.value = '解除绑定失败' }
  finally { if(current(r))busy.value = false }
}
onMounted(async () => {
  busy.value = true
  const { code, state } = route.query
  try {
    if (typeof code === 'string' && typeof state === 'string') {
      const attempt = getNoticeAttempt()
      clearNoticeAttempt()
      if (attempt) role.value = stableRole(attempt.role)
      const owner=revision
      await router.replace({ name: 'wechat-notice', query: { role: role.value } })
      if(!current(owner))return
      if (!attempt || attempt.state !== state || !token.value) throw new Error('绑定已失效，请重新发起')
      await finishNoticeBinding(role.value, token.value, code, state)
    }
  } catch (e) { error.value = e instanceof Error ? e.message : '无法完成公众号绑定' }
  if(route.name!=='wechat-notice')return
  const r=revision;initialized=true
  try { await load() } catch { if (current(r)&&!error.value) error.value = '通知状态加载失败' }
  finally { if(current(r))busy.value = false }
})
</script>
<template>
  <section class="stack notice-page">
    <div class="card stack notice-hero">
      <div class="notice-head">
        <div class="notice-title-wrap">
          <UiIcon name="svc-wechat" :size="26" />
          <div>
            <p class="muted">发送公众号</p>
            <h2>{{ status?.accountName || status?.appId || (status ? '尚未指定' : '通知公众号') }}</h2>
          </div>
        </div>
        <span v-if="status" class="pill" :class="status.bound ? 'is-ready' : ''">
          {{ status.bound ? '已绑定' : status.enabled ? '待绑定' : '未启用' }}
        </span>
      </div>

      <LoadFeedback v-if="busy && !status" :pending="true" />
      <p v-if="error" role="alert" class="notice-error">{{ error }}</p>
      <button v-if="error && token" class="button" :disabled="busy" @click="retryStatus">重新读取通知状态</button>
      <RouterLink v-if="!token && role === 'user'" class="button primary" to="/login?redirect=/account/wechat-notifications">登录后绑定</RouterLink>
      <RouterLink v-else-if="!token && role === 'player'" class="button primary" to="/work/player">前往打手工作台</RouterLink>
      <p v-else-if="!token" class="muted">请先登录对应身份。</p>

      <template v-else-if="status">
        <p v-if="status.licensed === false" class="notice-tip">本站尚未开通公众号通知。</p>
        <p v-else-if="!status.enabled" class="notice-tip">公众号通知暂未启用。</p>
        <p v-else-if="status.templateReady === false" class="muted">部分通知模板尚未配置。</p>

        <div class="stack notice-actions">
          <button v-if="status.enabled && !status.bound && insideWechat" class="button primary" :disabled="busy" @click="start">绑定当前微信</button>
          <template v-else-if="status.enabled && !status.bound && !insideWechat">
            <p class="notice-tip">请在微信内打开本页并关注通知公众号，完成后点击绑定。</p>
            <button class="button primary" :disabled="busy" @click="copyPageUrl">{{ copied ? '已复制链接，请在微信内粘贴打开' : '复制绑定链接到微信打开' }}</button>
          </template>
          <button v-if="status.bound" ref="removeTrigger" class="button" aria-haspopup="dialog" :disabled="busy" @click="confirmRemoval=true">解除绑定</button>
          <ConfirmPrompt :open="confirmRemoval && !!status.bound" :return-focus="removeTrigger" :title="'解除'+roleLabel+'的通知绑定？'" action-label="确认解绑"
            description="解绑后将不再接收此身份的公众号通知。" :busy="busy" @dismiss="confirmRemoval=false" @confirm="remove" />
        </div>
      </template>
    </div>

    <div v-if="token && status && status.licensed !== false" class="card stack">
      <h3>{{roleLabel}}通知场景</h3>
      <ul class="scenario-list">
        <li v-for="item in visibleScenarios" :key="item.key" class="scenario-item">
          <div>
            <strong>{{ item.label }}</strong>
            <p class="muted">{{ item.desc }}</p>
          </div>
          <span class="pill" :class="item.ready ? 'is-ready' : ''">{{ item.ready ? '已就绪' : '待配置' }}</span>
        </li>
      </ul>
    </div>
  </section>
</template>
<style scoped>
.notice-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
.notice-title-wrap { display:flex; align-items:center; gap:var(--ui-space-3); min-inline-size:0; overflow-wrap:anywhere; }
.notice-title-wrap h2 { margin:0; font-size:var(--ui-font-section); }
.notice-title-wrap p { margin:0 0 var(--ui-space-1); font-size:.8125rem; }
.notice-title-wrap > svg { flex:none; color:var(--text); }
.notice-error { margin: 0; color: var(--ui-error); font-size: 13px; }
.notice-tip { margin: 0; font-size: 13px; line-height: 1.5; }
.pill { padding: 3px 9px; border-radius: var(--ui-radius-pill, 999px); font-size: 12px; background: var(--ui-subtle); color: var(--muted); white-space: nowrap; }
.pill.is-ready { background: var(--accent); color: var(--on-accent); }
.scenario-list { list-style: none; margin: 0; padding: 0; display: grid; gap: 10px; }
.scenario-item { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding-bottom: 10px; border-bottom: 1px solid var(--line); }
.scenario-item:last-child { padding-bottom: 0; border-bottom: 0; }
.scenario-item strong { display: block; font-size: 14px; }
.scenario-item p { margin: 2px 0 0; font-size: 12px; }
</style>
