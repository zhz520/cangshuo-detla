<script setup lang="ts">
import UiIcon from "../../shared/UiIcon.vue"
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { usePullRefresh } from '../../shared/usePullRefresh'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import PublicUserLink from '../../shared/PublicUserLink.vue'
import { publicUserHome } from '../../shared/publicUser'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import { usePublicResource } from '../../shared/useResource'
import { useShellUnread } from './shellUnread'
import { request } from '../../integrations/http'
import { chatPublicUser, chatTargetType,getConversations, markRead, type Conversation } from './api'
import { useChatLive } from './realtime'
import CustomerServiceButton from './CustomerServiceButton.vue'

const session = useSession()
const route=useRoute(),role=route.name==='player-messages'?'player':'user'
const notice=usePublicResource(()=> 'public:home-notices',()=>request<Array<{id:number;title:string;createdAt?:string}>>('/system/notice/active'))
const counts=useShellUnread(role,()=>session.tokens[role])
const data = shallowRef<Conversation[]>(), pending = ref(false), error = ref('')
const unreadOnly = ref(false)
const unreadThreads = computed(() => data.value?.filter(item => Number(item.unreadCount) > 0) ?? [])
const visibleThreads = computed(() => unreadOnly.value ? unreadThreads.value : data.value)
const threadRows = computed(() => visibleThreads.value?.map(item => {
  const identity = chatPublicUser(item)
  return { item, identity: identity && publicUserHome(identity) ? identity : undefined }
}))
let current: AbortController | undefined, markingJob:AbortController | undefined
let debounce:ReturnType<typeof setTimeout> | undefined
const marking=ref(false), feedback=ref('')
async function load(quiet=false) {
  current?.abort()
  const token = session.tokens[role]
  if (!token) { pending.value = false; return }
  const job = current = new AbortController()
  if (!quiet) error.value = ''
  pending.value = true
  try {
    const result = await getConversations(token, job.signal,role)
    if (!job.signal.aborted && token === session.tokens[role]) { data.value = result; error.value='' }
  } catch (err) {
    if (!job.signal.aborted && (!quiet || !data.value)) error.value = err instanceof Error ? err.message : '会话读取失败'
  } finally {
    if (!job.signal.aborted) pending.value = false
  }
}
watch(() => session.tokens[role], () => {
  markingJob?.abort(); clearTimeout(debounce); marking.value=false; feedback.value=''
  unreadOnly.value=false; data.value=undefined; error.value=''; void load()
}, { immediate: true,flush:'sync' })
useChatLive(role,()=>session.tokens[role],(hint)=>{
  if(hint==='workbench')return
  clearTimeout(debounce)
  debounce=setTimeout(()=>void load(true),220)
})
onScopeDispose(() => {current?.abort();markingJob?.abort();clearTimeout(debounce)})
usePullRefresh(() => load(true))
async function readAll() {
  const token=session.tokens[role], ids=(data.value??[]).filter(x=>Number(x.unreadCount)>0).map(x=>String(x.id))
  if(!token || !ids.length || marking.value)return
  const { signal }=markingJob=new AbortController()
  marking.value=true; feedback.value=''
  let failed=0
  for (const id of ids) {
    if(signal.aborted)return
    try { await markRead(id,token,signal,role) } catch { failed++ }
  }
  if(!signal.aborted){
    await Promise.all([load(true),counts.reload()])
    if(!signal.aborted) {
      feedback.value=failed?'部分会话未更新，请重试':'已标记当前未读会话'
      marking.value=false
    }
  }
}
function displayTime(raw?:string){
  if(!raw)return ''
  const m=/^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})/.exec(raw)
  if(!m)return raw.slice(0,16)
  const today=new Date()
  return Number(m[1])===today.getFullYear()&&Number(m[2])===today.getMonth()+1&&Number(m[3])===today.getDate()?m[4]+':'+m[5]:m[2]+'-'+m[3]
}
</script>
<template>
  <Teleport defer v-if="route.name===(role==='player'?'player-messages':'messages')" to="#store-header-actions">
    <div class="shop-toolbar">
      <CustomerServiceButton v-if="role==='user'" label="客服中心" icon-only site-routing/>
      <RouterLink v-if="session.tokens[role]" class="header-action" aria-label="公众号通知" :to="{name:'wechat-notice',query:role==='player'?{role}:{}}"><UiIcon name="header-bell"/></RouterLink>
    </div>
  </Teleport>
  <nav class="message-actions" aria-label="消息服务">
    <RouterLink :to="{name:role==='player'?'player-inbox':'inbox'}" class="channel" aria-label="系统通知" :aria-description="counts.system.value>0?'有未读系统通知':undefined">
      <i :class="{dot:counts.system.value>0}"><UiIcon name="header-bell" :size="26"/></i><span><strong>系统通知</strong><small>订单与账号提醒</small></span><b aria-hidden="true"><UiIcon name="ui-next" :size="18"/></b>
    </RouterLink>
    <RouterLink :to="{name:role==='player'?'player-inbox':'inbox',query:{section:'announcements'}}" class="channel" aria-label="平台公告">
      <i><UiIcon name="header-megaphone" :size="26"/></i><span><strong>平台公告</strong><small>{{notice.data.value?.[0]?.title||'规则与重要通知'}}</small></span><b aria-hidden="true"><UiIcon name="ui-next" :size="18"/></b>
    </RouterLink>
  </nav>
  <section class="card inbox-group threads" aria-labelledby="recent-title">
    <div class="heading recent"><h2 id="recent-title">最近会话</h2>
      <div v-if="session.tokens[role]" class="chat-tools">
        <button v-if="data?.length" type="button" class="unread-filter" :aria-pressed="unreadOnly" @click="unreadOnly = !unreadOnly">只看未读</button>
        <button type="button" aria-label="刷新会话" :disabled="pending" @click="load()"><UiIcon name="ui-refresh" :size="16"/></button>
        <button :disabled="marking || !unreadThreads.length" @click="readAll"><UiIcon name="ui-check" :size="16"/><span>全部已读</span></button>
      </div>
    </div>
    <RouterLink v-if="!session.tokens[role]" class="button" :to="role==='player'?{name:'player-home'}:{name:'login',query:{redirect:'/messages'}}">登录查看消息</RouterLink>
    <template v-else>
      <LoadFeedback :pending="pending && !data" :error="error" @retry="load()" />
      <p v-if="feedback" role="status">{{ feedback }}</p>
      <p v-if="!pending && !error && data?.length === 0" class="empty">暂无会话</p>
      <p v-if="unreadOnly && data?.length && !unreadThreads.length" class="empty" role="status">没有未读会话</p>
      <div v-for="{item,identity} in threadRows" :key="item.id" class="conversation-row">
        <RouterLink class="conversation" :to="{name:role==='player'?'player-conversation':'conversation',params:{id:item.id}}">
          <AvatarImage class="avatar" :src="item.avatar"/>
          <span class="summary"><strong>{{ item.targetName || '会话' }}</strong><MembershipBadge v-if="role==='player'" :tier="item.customerMembership" show-name /><small>{{ item.lastMessage || '暂无消息' }}</small><em v-if="role==='user'&&chatTargetType(item)==='CS'&&item.status==='CLOSED'&&!item.rating">待评价</em></span>
          <span class="indicators"><time v-if="item.lastMessageAt">{{ displayTime(item.lastMessageAt) }}</time>
            <span v-if="Number(item.unreadCount)>0" class="unread" :aria-label="item.unreadCount+'条未读'">{{ Number(item.unreadCount)>99?'99+':item.unreadCount }}</span>
          </span><b class="arrow" aria-hidden="true"><UiIcon name="ui-next" :size="16"/></b>
        </RouterLink>
        <PublicUserLink v-if="identity" :identity="identity" class="thread-profile" :aria-label="'查看'+(item.targetName||'用户')+'的主页'">主页</PublicUserLink>
      </div>
    </template>
  </section>
</template>

<style scoped>
.inbox-group { min-width: 0; padding: var(--ui-space-2) var(--ui-space-4); }
.message-actions { display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:var(--ui-space-3);min-width:0; }
.channel, .conversation {
  display: grid; align-items: center; column-gap: var(--ui-space-3);
  padding-block: var(--ui-space-3); color: var(--text);
  transition: background-color var(--ui-motion-fast) ease;
}
.channel:active, .conversation:active { opacity:.72; }
.channel { grid-template-columns:32px minmax(0,1fr); gap:var(--ui-space-2); padding:var(--ui-space-4); border-radius:var(--ui-radius-md); background:var(--surface); box-shadow:var(--theme-elevation,var(--ui-shadow)); align-content:start; }
.channel i {
  position: relative; width: 32px; height: 32px; display: grid; place-items: center;
  color: var(--text);
}
.dot::after {
  content: ''; position: absolute; inset: 0 0 auto auto; width: 8px; height: 8px;
  background: var(--ui-unread); border-radius: var(--ui-radius-pill); box-shadow: 0 0 0 2px var(--surface);
}
.channel strong, .summary strong { display: block; font-size: .9375rem; font-weight: 650; line-height: 1.4; }
.channel small, .summary small {
  display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  font-size: .8125rem; line-height: 1.45; color: var(--muted); margin-block-start: 2px;
}
.channel b, .arrow { font-weight: 400; color: var(--muted); opacity: .65; }
.channel b { display:none; }
.recent { min-height: 44px; gap: var(--ui-space-2); flex-wrap: wrap; }
.recent h2 { font-size: .9375rem; font-weight: 650; }
.chat-tools, .chat-tools button { display: inline-flex; align-items: center; }
.chat-tools button { justify-content: center; min-height: 44px; min-width: 44px; padding-inline: var(--ui-space-1); gap: var(--ui-space-1); font-size: .8125rem; color: var(--text); background: none; border: 0; }
.chat-tools button:disabled { color: var(--muted); opacity: .55; }
.conversation { grid-template-columns: 48px minmax(0,1fr) auto auto; padding-block:var(--ui-space-3); }
.conversation-row { display: grid; grid-template-columns: minmax(0,1fr) auto; gap: var(--ui-space-2); align-items: center; }
.thread-profile { justify-content: center; min-inline-size: var(--ui-touch); }
.avatar { width: 48px; aspect-ratio: 1; border-radius: 50%; }
.summary { min-width: 0; }
.summary strong { overflow-wrap: anywhere; }
.summary em { display: inline-block; font-size: .75rem; color: var(--muted); font-style: normal; }
.indicators { display: grid; justify-items: end; align-content: center; gap: var(--ui-space-1); }
time { color: var(--muted); font-size: .75rem; }
.unread { background: var(--ui-unread); color: white; padding-inline: var(--ui-space-1); border-radius: var(--ui-radius-pill); min-width: 20px; text-align: center; font-size: .75rem; line-height: 20px; }
.threads > :is(.button,.empty,[role=status],[role=alert],.skeleton) { margin-block: var(--ui-space-4); }
.threads > .feedback-error { padding-block: 0; border-radius: 0; box-shadow: none; }
.threads > .empty { text-align: center; }
.chat-tools { flex-wrap: wrap; }
.chat-tools .unread-filter { padding-inline: var(--ui-space-2); }
.unread-filter[aria-pressed=true] { font-weight: 700; text-decoration: underline; text-underline-offset: .3em; }
</style>
