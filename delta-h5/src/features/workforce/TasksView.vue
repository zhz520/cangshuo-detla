<script setup lang="ts">
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import { choice as vChoice } from "../../shared/choice"
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,onScopeDispose,ref,watch } from 'vue'
import { useChatLive } from '../chat/realtime'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { tasks,seen,type Task } from './api'
const route=useRoute(), session=useSession()
import { useShellUnread } from '../chat/shellUnread'
import { badgeText } from '../chat/badgeSnapshot'
const role=computed(()=>route.query.role==='player'?'player':'user')
const filter=ref('ALL'), page=ref(1), busy=ref(false), issue=ref('')
watch(role,()=>{filter.value='ALL';page.value=1;issue.value=''}, {flush:'sync'})
const token=computed(()=>session.tokens[role.value])
const counts=useShellUnread(()=>role.value,()=>token.value)
const kind=computed(()=>role.value==='player' && ['RELAY_ACCEPT','ACCEPT'].includes(String(route.query.kind))?String(route.query.kind):'')
const scope=computed(()=>route.name==='work-tasks' && token.value?JSON.stringify([role.value,token.value,filter.value,page.value,kind.value]):'')
let lastRead=-Infinity
const {data,pending,error,reload}=useScopedResource(scope,signal=>{
  lastRead=performance.now()
  return tasks(role.value,token.value,filter.value,page.value,signal,kind.value)
})
let timer:ReturnType<typeof setTimeout>|undefined
let queued=false
watch(scope,()=>{clearTimeout(timer);queued=false},{flush:'sync'})
watch([busy,pending],()=>{
  if(queued&&!busy.value&&!pending.value){queued=false;void reload()}
})
function refresh(hint?:string,reason?:string){
  if(!scope.value || (hint && hint!=='workbench'))return
  // Joining a socket isn't a change to a task. A fresh/in-flight first read already covers
  // a prompt handshake. A late join, reconnect or actual invalidation must still catch up.
  if(reason==='initial-connect'&&!error.value&&performance.now()-lastRead<1000)return
  const owner=scope.value
  clearTimeout(timer);timer=setTimeout(()=>{
    if(owner!==scope.value)return
    if(busy.value||pending.value){queued=true;return}
    void reload()
  },250)
}
useChatLive('user',()=>route.name==='work-tasks'&&role.value==='user'?token.value:'',refresh)
useChatLive('player',()=>route.name==='work-tasks'&&role.value==='player'?token.value:'',refresh)
onScopeDispose(()=>clearTimeout(timer))
function choose(value:string) { filter.value=value; page.value=1 }
function path(t:Task) {
  if (role.value==='player' && t.kind==='INVITE') return '/work/player/invites'
  if (role.value==='player' && t.kind==='DEPOSIT') return '/work/player/withdraw'
  if (role.value==='user' && t.kind==='SET_PASSWORD') return '/account/security?setup=password'
  if (role.value==='user' && t.kind==='BIND_WECHAT_NOTICE') return '/account/wechat-notifications'
  if (!/^[1-9]\d{0,18}$/.test(t.id)) return ''
  if (role.value==='player' && ['ACCEPT','RELAY_ACCEPT','START'].includes(t.kind)) return '/work/player/orders/'+t.id
  if(role.value==='user' && t.kind==='PAY') return '/orders/'+t.id+'/pay'
  if(role.value==='user' && t.kind==='CONFIRM') return '/orders/'+t.id
  return ''
}
// 按当前角色确认待办已读；返回时若身份未变，再回读列表和角标。
async function mark(task?:Task) {
  if(busy.value || !token.value) return
  busy.value=true; issue.value=''
  const key=token.value, from=role.value
  try { await seen(from,key,task); if(key===token.value && from===role.value) await Promise.all([reload(),counts.reload()]) }
  catch(err){if(key===token.value && from===role.value)issue.value=err instanceof Error?err.message:'未确认已读'}
  finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!token" :to="role==='player'?'/work/player':'/login?redirect=/work/tasks'">登录后查看待办</AccessEntry>
  <template v-else>
    <section class="card stack" aria-label="待办范围">
      <header class="heading"><h2>{{ kind==='RELAY_ACCEPT'?'待接力':kind==='ACCEPT'?'待接单':role==='player'?'打手待办':'客户待办' }}</h2>
        <RouterLink v-if="session.tokens.user && session.tokens.player" class="button" :to="{name:'work-tasks',query:role==='player'?{}:{role:'player'}}">{{ role==='player'?'查看客户待办':'查看打手待办' }}</RouterLink>
      </header>
      <div class="task-filter">
      <label class="control">筛选<select v-choice :value="filter" @change="choose(($event.target as HTMLSelectElement).value)"><option value="ALL">全部</option><option value="URGENT">紧急</option><option value="UNREAD">未读{{ !kind && counts.badges.value.unread?' · '+badgeText(counts.badges.value.unread):'' }}</option></select></label>
      <button class="button" :disabled="busy || pending" @click="mark()" v-if="!kind">全部已读</button>
    </div>
    </section>
    <LoadFeedback :pending="pending && !data" :error="error" :empty="!!data && !data.tasks.length" @retry="reload" />
    <p v-if="issue" role="alert">{{ issue }}</p>
    <section v-if="data?.tasks.length" class="card task-list" aria-label="待办列表">
    <article v-for="task in data?.tasks" :key="task.kind+':'+task.id" class="stack task-row">
      <header class="heading"><h2 class="title">{{ task.title }}</h2><strong v-if="task.urgent" class="urgent">紧急</strong></header>
      <p class="muted"><strong v-if="task.unread">未读</strong>{{ task.unread && task.reference ? ' · ' : '' }}{{ task.reference }}</p>
      <MembershipBadge v-if="role==='player'" :tier="task.customerMembership" show-name />
      <div class="heading">
        <RouterLink v-if="path(task)" :to="path(task)" class="button primary">去处理</RouterLink>
        <button v-if="task.unread" class="button" :disabled="busy || pending" @click="mark(task)">标为已读</button>
      </div>
    </article>
    </section>
    <div v-if="page>1 || data?.hasMore" class="heading">
      <button class="button" :disabled="pending || page<=1" @click="page--">上一页</button>
      <button class="button" :disabled="pending || !data?.hasMore" @click="page++">下一页</button>
    </div>
  </template>
</template>
<style scoped>
.task-list{display:grid;gap:var(--ui-space-2);padding-block:var(--ui-space-2)}
.task-row{padding-block:var(--ui-space-3);overflow-wrap:anywhere}
.task-row .heading{flex-wrap:wrap}
.task-row p:empty{display:none}
.task-filter{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:end;gap:var(--ui-space-3)}
.urgent{flex:none;padding:var(--ui-space-1) var(--ui-space-2);border-inline-start:2px solid var(--text);font-size:.84rem}
</style>
