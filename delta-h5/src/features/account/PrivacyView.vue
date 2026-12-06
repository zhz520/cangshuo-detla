<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed, ref, watch } from 'vue'
import { useSession } from '../../integrations/session'
import { ApiError, request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import { usePullRefresh } from '../../shared/usePullRefresh'
import LoadFeedback from '../../shared/LoadFeedback.vue'

const session = useSession()
const auth = (token: string) => ({ role: 'user' as const, token })
type Kind = 'CLOSE_ACCOUNT' | 'ERASE_IDENTITY'
type PrivacyRequest = {
  id: number | string
  kind: Kind
  status: string
  note?: string
  review_note?: string
  created_at?: string
  reviewed_at?: string
}
type ClosureCheck = { eligible: boolean; blockers: string[]; hasIdentity: boolean; hasPendingRequest: boolean }

const { data, pending, error, reload } = useScopedResource(() => session.tokens.user, async signal => {
  const token = session.tokens.user
  const [rows, check] = await Promise.all([
    request<PrivacyRequest[]>('/user/privacy/requests', { ...auth(token), signal }),
    request<ClosureCheck>('/user/privacy/closure-check', { ...auth(token), signal }).catch(() => null),
  ])
  return { rows, check }
})

usePullRefresh(refreshAll)
const rows = computed(() => data.value?.rows ?? [])
const check = computed(() => data.value?.check ?? null)
const hasOpen = computed(() => rows.value.some(row => row.status === 'PENDING'))
const kind = ref<Kind>()
const note = ref('')
const busy = ref(false)
const cancellingId = ref<string | number | null>(null)
const issue = ref('')
const notice = ref('')
const uncertain = ref(false)

const label = (type: Kind) => type === 'CLOSE_ACCOUNT' ? '注销账号' : '删除实名资料'
const labels: Record<string, string> = { PENDING: '待处理', APPROVED: '已通过', REJECTED: '已驳回', CANCELLED: '已撤回' }
const fmtTime = (value?: string) => value ? String(value).replace('T', ' ').slice(0, 16) : ''

watch(() => session.tokens.user, () => {
  kind.value = undefined
  note.value = ''
  issue.value = ''
  notice.value = ''
  uncertain.value = false
})

async function refreshAll() {
  uncertain.value = false
  issue.value = ''
  await reload()
}

async function submit() {
  const token = session.tokens.user, type = kind.value
  if (!type || !token || busy.value || pending.value || hasOpen.value || uncertain.value) return
  busy.value = true; issue.value = ''; notice.value = ''
  try {
    await request('/user/privacy/requests', { ...auth(token), method: 'POST', body: { kind: type, note: note.value.trim() } })
    if (token === session.tokens.user) {
      note.value = ''
      kind.value = undefined
      notice.value = '申请已提交，审核结果将同步通知您'
      await reload()
    }
  } catch (err) {
    if (token === session.tokens.user) {
      uncertain.value = !(err instanceof ApiError) || err.code === 0 || err.code >= 500
      issue.value = uncertain.value ? '未确认结果，请刷新核对申请记录。' : err instanceof Error ? err.message : '提交失败'
      await reload()
    }
  } finally { busy.value = false }
}

async function cancelRequest(id: string | number) {
  const token = session.tokens.user
  if (!token || cancellingId.value != null) return
  cancellingId.value = id; issue.value = ''; notice.value = ''
  try {
    await request(`/user/privacy/requests/${encodeURIComponent(String(id))}/cancel`, { ...auth(token), method: 'POST' })
    if (token === session.tokens.user) {
      notice.value = '已撤回该申请'
      await reload()
    }
  } catch (err) {
    if (token === session.tokens.user) issue.value = err instanceof Error ? err.message : '撤回失败'
  } finally { cancellingId.value = null }
}
</script>

<template>
  <AccessEntry v-if="!session.tokens.user" to="/login?redirect=/account/privacy">登录后管理隐私</AccessEntry>
  <LoadFeedback v-else :pending="pending && !data" :error="error" @retry="refreshAll" />
  <template v-if="data">
    <section v-if="check" class="card stack check-card">
      <div class="heading">
        <h2>注销资格自检</h2>
        <span class="check-pill" :class="{ ok: check.eligible }">{{ check.eligible ? '满足注销条件' : `${check.blockers.length} 项待处理` }}</span>
      </div>
      <ul v-if="check.blockers.length" class="blocker-list">
        <li v-for="item in check.blockers" :key="item">{{ item }}</li>
      </ul>
      <p v-else class="muted">钱包余额、进行中订单、押金与售后核验均已结清，可提交账号注销申请。</p>
    </section>

    <section class="card stack privacy-actions">
      <h2>隐私申请</h2>
      <p class="muted">注销需先结清订单、余额、提现、押金与售后。审核通过后将退出登录、清除实名与微信绑定，必要交易审计记录按法规保留。</p>
      <p v-if="hasOpen" class="pending-tip">您已有待审核的申请，审核完成或主动撤回后方可提交新申请。</p>
      <template v-if="!kind">
        <button class="button danger-btn" type="button" :disabled="busy || pending || hasOpen || uncertain" @click="kind = 'ERASE_IDENTITY'">申请删除实名资料</button>
        <button class="button danger-btn" type="button" :disabled="busy || pending || hasOpen || uncertain || (check ? !check.eligible : false)" @click="kind = 'CLOSE_ACCOUNT'">申请注销账号</button>
      </template>
      <form v-else class="stack" @submit.prevent="submit">
        <p>确认提交<strong>{{ label(kind) }}</strong>申请？平台审核后才会执行。</p>
        <label class="control">申请说明（选填）<textarea v-model="note" maxlength="500" rows="3" placeholder="可填写申请原因或补充说明" :disabled="busy"></textarea></label>
        <div class="cards">
          <button class="button" type="button" :disabled="busy" @click="kind = undefined">取消</button>
          <button class="button primary" :disabled="busy || pending || hasOpen || uncertain" :aria-busy="busy || undefined">确认提交申请</button>
        </div>
      </form>
      <p v-if="issue" role="alert">{{ issue }}</p>
      <p v-if="notice" role="status">{{ notice }}</p>
    </section>

    <section class="card stack history">
      <div class="heading">
        <h2>申请记录</h2>
        <button class="button compact-btn" type="button" :disabled="busy || pending" :aria-busy="pending || undefined" @click="refreshAll">刷新</button>
      </div>
      <p v-if="!rows.length" class="empty">暂无申请</p>
      <article v-for="row in rows" :key="row.id" class="history-item">
        <div class="heading">
          <h3>{{ label(row.kind) }} · {{ labels[row.status] || row.status }}</h3>
          <span class="status-tag" :data-status="row.status" aria-hidden="true">{{ labels[row.status] || row.status }}</span>
        </div>
        <div class="meta-times">
          <span v-if="row.created_at">提交：{{ fmtTime(row.created_at) }}</span>
          <span v-if="row.reviewed_at">处理：{{ fmtTime(row.reviewed_at) }}</span>
        </div>
        <p v-if="row.note" class="note-line"><span>申请说明：</span>{{ row.note }}</p>
        <p v-if="row.review_note" class="note-line review"><span>审核反馈：</span>{{ row.review_note }}</p>
        <button
          v-if="row.status === 'PENDING'"
          class="button compact-btn"
          type="button"
          :disabled="cancellingId != null"
          :aria-busy="cancellingId === row.id || undefined"
          @click="cancelRequest(row.id)"
        >撤回申请</button>
      </article>
    </section>
  </template>
</template>

<style scoped>
.check-pill { padding: 3px 10px; border-radius: var(--ui-radius-pill); font-size: .75rem; font-weight: 650; background: color-mix(in srgb, var(--ui-error) 12%, transparent); color: var(--ui-error); }
.check-pill.ok { background: color-mix(in srgb, #16a34a 12%, transparent); color: #15803d; }
.blocker-list { margin: 0; padding-left: 18px; display: grid; gap: 4px; font-size: .85rem; color: var(--ui-error); }
.pending-tip { font-size: .82rem; color: var(--muted); }
.danger-btn { justify-content: flex-start; text-align: start; color: var(--ui-error); border-color: color-mix(in srgb, var(--ui-error) 24%, var(--line)); }
.compact-btn { min-height: 34px; padding: 4px 12px; font-size: .8rem; width: fit-content; }
.history-item { display: grid; gap: 6px; padding-block-start: var(--ui-space-3); border-top: 1px solid color-mix(in srgb, var(--line) 75%, transparent); }
.history-item:first-of-type { padding-block-start: 0; border-top: 0; }
.status-tag { padding: 2px 9px; border-radius: var(--ui-radius-pill); font-size: .74rem; font-weight: 650; background: color-mix(in srgb, var(--accent) 8%, transparent); color: var(--text); }
.status-tag[data-status="APPROVED"] { background: color-mix(in srgb, #16a34a 12%, transparent); color: #15803d; }
.status-tag[data-status="REJECTED"] { background: color-mix(in srgb, var(--ui-error) 12%, transparent); color: var(--ui-error); }
.status-tag[data-status="CANCELLED"] { color: var(--muted); }
.meta-times { display: flex; flex-wrap: wrap; gap: 8px 14px; font-size: .76rem; color: var(--muted); }
.note-line { font-size: .84rem; color: var(--text); }
.note-line span { color: var(--muted); }
.note-line.review { padding: 8px 10px; border-radius: 10px; background: color-mix(in srgb, var(--accent) 4%, var(--surface)); border: 1px solid color-mix(in srgb, var(--line) 75%, transparent); }
</style>
