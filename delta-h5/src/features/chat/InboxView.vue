<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { positiveId, request } from '../../integrations/http'
import { useSession } from '../../integrations/session'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import UiIcon from '../../shared/UiIcon.vue'
import NoticeReader from '../../shared/NoticeReader.vue'
import { usePublicResource } from '../../shared/useResource'
import { useChatLive } from './realtime'

interface Notice { id: number | string; title: string; content?: string; createdAt?: string; createTime?: string }
interface Notification extends Notice { isRead: number; bizType?: string; relatedId?: number | string }
interface Result { records: Notification[]; pages: number | string }
const route = useRoute(), session = useSession()
const view=route.name, role=view==='player-inbox'?'player':'user'
const token=()=>session.tokens[role]
import { useShellUnread } from './shellUnread'
import { badgeText } from './badgeSnapshot'
const counts=useShellUnread(role,token)
const section=computed(()=>route.name===view?(route.query.section==='announcements'?'announcements':'inbox'):'')
const publicNotices = usePublicResource(() => 'public:notice:' + section.value, key =>
  key.endsWith(':announcements') ? request<Notice[]>('/system/notice/active') : Promise.resolve([]))
const data = shallowRef<Notification[]>([]), loaded = ref(false), page = ref(0), more = ref(false)
const readerOpen = ref(false), readerIndex = ref(0)
const busy = ref(false), writing = ref(false), loadError = ref(''), writeError = ref('')
let current: AbortController | undefined, failed = 1
const auth=(credential:string)=>({role,token:credential} as const)

function reset() {
  current?.abort(); current = new AbortController()
  page.value = 0; data.value = []; loaded.value = false; more.value = false
  busy.value = false; writing.value = false; loadError.value = ''; writeError.value = ''; readerOpen.value = false
  if (section.value === 'inbox' && token()) void load(1)
}
function openNotice(index:number){readerIndex.value=index;readerOpen.value=true}
async function load(target: number) {
  if (busy.value || writing.value || !token() || section.value !== 'inbox') return
  const signal = current!.signal
  busy.value = true; failed = target; loadError.value = ''
  try {
    const result = await request<Result>('/message/list', { ...auth(token()), signal, query: { pageNum: target, pageSize:20 } })
    if (signal.aborted) return
    const unique = new Map<string, Notification>()
    for (const item of [...(target === 1 ? [] : data.value), ...result.records]) unique.set(String(item.id), item)
    data.value = [...unique.values()]; loaded.value = true; page.value = target; more.value = target < Number(result.pages)
  } catch (err) {
    if (!signal.aborted) loadError.value = err instanceof Error ? err.message : '通知读取失败'
  } finally { if (!signal.aborted) busy.value = false }
}
async function mark(item?: Notification) {
  if (busy.value || writing.value || !token() || section.value !== 'inbox') return
  const signal = current!.signal, credential = token()
  writeError.value = ''; writing.value = true
  try {
    await request(item ? '/message/read/' + positiveId(item.id) : '/message/read-all', {
      ...auth(credential), signal, method: 'POST', query: item ? undefined : { userType: role.toUpperCase() },
    })
    if (!signal.aborted) {
      data.value = data.value.map(row => !item || row.id === item.id ? { ...row, isRead: 1 } : row)
      void counts.reload()
    }
  } catch (err) {
    if (!signal.aborted) writeError.value = err instanceof Error ? err.message : '标记失败，请重试'
  } finally { if (!signal.aborted) writing.value = false }
}
function orderId(item: Notification) {
  if (item.bizType?.startsWith('ORDER_') && item.relatedId != null) {
    try { return positiveId(item.relatedId) } catch { /* malformed reference is not a link */ }
  }
}
function accountPath(item:Notification){
  if(role==='player'){
    if(item.bizType==='MATERIAL_REVIEWED')return '/work/player/homepage'
    if(item.bizType==='TEAMMATE_INVITED')return '/work/player/invites'
    if(['WITHDRAW_COMPLETED','WITHDRAW_REJECTED'].includes(item.bizType??''))return '/work/player/withdraw/history'
    return ''
  }
  if(item.bizType==='PRIVACY_REQUEST')return '/account/privacy'
  if(item.bizType==='IDENTITY_REVIEWED')return '/account/identity'
  return ''
}
watch([section,token],reset,{immediate:true,flush:'sync'})
let refreshTimer:ReturnType<typeof setTimeout>|undefined
useChatLive(role,()=>section.value==='inbox'?token():'',hint=>{
  if(hint && hint!=='workbench')return
  clearTimeout(refreshTimer);refreshTimer=setTimeout(()=>void load(1),300)
})
onScopeDispose(()=>{current?.abort();clearTimeout(refreshTimer)})
</script>

<template>
  <nav class="notice-tabs" aria-label="通知类别">
    <RouterLink :to="{ name: view }" class="button" :aria-current="section === 'inbox' ? 'page' : undefined" :class="{ primary: section === 'inbox' }">系统通知<small v-if="counts.system.value" class="badge-count">{{ badgeText(counts.system.value) }}</small></RouterLink>
    <RouterLink :to="{ name: view, query: { section: 'announcements' } }" class="button" :aria-current="section === 'announcements' ? 'page' : undefined" :class="{ primary: section === 'announcements' }">平台公告</RouterLink>
  </nav>
  <template v-if="section === 'announcements'">
    <LoadFeedback :pending="publicNotices.pending.value" :error="publicNotices.error.value" @retry="publicNotices.refresh" />
    <p v-if="!publicNotices.pending.value && !publicNotices.error.value && !publicNotices.data.value?.length" class="empty">暂无平台公告</p>
    <div v-if="publicNotices.data.value?.length" class="notice-list">
      <button v-for="(notice,index) in publicNotices.data.value" :key="notice.id" type="button" class="notice-list-row" aria-haspopup="dialog" @click="openNotice(index)">
        <span><strong>{{notice.title}}</strong><time v-if="notice.createdAt || notice.createTime">{{notice.createdAt || notice.createTime}}</time></span>
        <UiIcon name="ui-next" :size="18"/>
      </button>
    </div>
    <NoticeReader v-model:open="readerOpen" :items="publicNotices.data.value || []" :start-index="readerIndex"/>
  </template>
  <AccessEntry v-else-if="!token()" :to="role==='player'?{name:'player-home'}:{name:'login',query:{redirect:'/inbox'}}">登录查看通知</AccessEntry>
  <template v-else>
    <div class="heading">
      <button type="button" class="button" :disabled="busy || writing" @click="load(1)">刷新通知</button>
      <button v-if="data.some(n => n.isRead !== 1)" type="button" class="button" :disabled="busy || writing" @click="mark()">全部标为已读</button>
    </div>
    <LoadFeedback :pending="busy && !loaded" :error="loadError" @retry="load(failed)" />
    <p v-if="writeError" role="alert">{{ writeError }}</p>
    <p v-if="loaded && data.length === 0" class="empty">暂无通知</p>
    <article v-for="item in data" :key="item.id" class="card stack">
      <div class="heading notification-title"><UiIcon name="header-bell" :size="20"/><h2>{{ item.title }}</h2><small v-if="item.isRead !== 1" class="unread">未读</small></div>
      <p>{{ item.content }}</p><p class="muted">{{ item.createdAt }}</p>
      <div v-if="orderId(item) || accountPath(item) || item.isRead !== 1" class="heading">
        <RouterLink v-if="orderId(item)" :to="{ name: role==='player'?'player-order':'order', params: { id: orderId(item) } }" class="button">查看订单</RouterLink>
        <RouterLink v-else-if="accountPath(item)" :to="accountPath(item)" class="button">查看处理状态</RouterLink>
        <button v-if="item.isRead !== 1" type="button" class="button" :disabled="busy || writing" @click="mark(item)">标为已读</button>
      </div>
    </article>
    <button v-if="more && !loadError" type="button" class="button" :disabled="busy || writing" @click="load(page + 1)">加载更多</button>
  </template>
</template>

<style scoped>
.notice-tabs { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: var(--ui-space-1); padding: 4px; border-radius: var(--ui-radius-pill); background: var(--surface); box-shadow: var(--theme-elevation,var(--ui-shadow)); }
.notice-tabs .button { border: 0; border-radius: var(--ui-radius-pill); background: transparent; }
.notice-tabs .button.primary { background: var(--accent); color: var(--on-accent); }
.heading { flex-wrap: wrap; }
article p, article h2 { overflow-wrap: anywhere; }
.notice-list{display:grid;gap:var(--ui-space-3)}
.notice-list-row{display:flex;align-items:center;justify-content:space-between;gap:var(--ui-space-3);width:100%;min-height:64px;padding:var(--ui-space-4);border:0;border-radius:var(--ui-radius-md);background:var(--surface);color:var(--text);box-shadow:var(--theme-elevation,var(--ui-shadow));text-align:start}
.notice-list-row>span{display:grid;gap:4px;min-width:0}.notice-list-row strong{font-size:.9375rem;font-weight:650;overflow-wrap:anywhere}.notice-list-row time{font-size:.8125rem;color:var(--muted)}.notice-list-row .ui-icon{flex:none;color:var(--muted);opacity:.65}
.notification-title{flex-wrap:nowrap}.notification-title h2{flex:1;min-width:0}.notification-title .ui-icon{color:var(--text)}.notification-title .unread{flex:none;border-radius:var(--ui-radius-pill);background:var(--accent);padding:2px 8px;color:var(--on-accent);font-size:.75rem;font-weight:600}
</style>
