<script setup lang="ts">
import { nextTick, onMounted, onScopeDispose, ref, shallowRef, watch } from 'vue'
import type NoticeReader from '../../shared/NoticeReader.vue'
import { lazyPanel } from '../../shared/lazyPanel'
import UiIcon from '../../shared/UiIcon.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { acknowledge, notYetShown, showed } from './noticeRevisions'

type Notice = { id: number|string; title: string; content?: string; popupDisplay?: number; updatedAt?: string; createdAt?: string }
const props = defineProps<{ items?: Notice[]; everyVisit?: boolean }>()
const revision = (n: Notice) => String(n.id) + ':' + (n.updatedAt ?? n.createdAt ?? '')
const reader = ref<InstanceType<typeof NoticeReader>>(), entry = ref<HTMLAnchorElement>()
const {view:Reader,load:loadReader} = lazyPanel(()=>import('../../shared/NoticeReader.vue'))
const returnFocus = shallowRef<HTMLElement|null>(null)
const open = ref(false), mode = ref<'list'|'manual'|'auto'>('list')
const queue = shallowRef<Notice[]>([]), start = ref(0)
const issue = ref(''), loading = ref(false)
const seen = new Set<string>()
let attempt = 0, alive = true, manualOpening = false

function canOpen() {
  return !import.meta.env.SSR && alive && !open.value && !document.querySelector('dialog[open]')
}
async function ensureReader(id:number) {
  try {
    await loadReader()
    if (!alive || id !== attempt) return false
    await nextTick()
    return alive && id === attempt && !!reader.value?.modal?.isConnected
  } catch {
    if (alive && id === attempt) { issue.value = '公告正文暂时无法打开，重试将重新打开首页。'; loading.value = false }
    return false
  }
}
async function prepare(id: number) {
  if (!await ensureReader(id)) return false
  const ready = await reader.value?.prepare()
  if (!alive || id !== attempt) return false
  loading.value = false
  if (!ready) issue.value = '公告正文暂时无法打开，重试将重新打开首页。'
  return ready
}
// 等站点弹出规则载入后再按公告版本筛选，手动阅读或已有弹层时不抢占。
async function auto() {
  if (manualOpening || props.everyVisit === undefined || !canOpen()) return
  const next = props.items?.filter(n => Number(n.popupDisplay) === 1 && notYetShown(revision(n), props.everyVisit === true))
  if (!next?.length) return
  const id = ++attempt
  if (!await prepare(id) || id !== attempt || !canOpen()) return
  const focused = document.activeElement
  returnFocus.value = focused instanceof HTMLElement && focused !== document.body ? focused : entry.value ?? null
  seen.clear(); issue.value = ''; queue.value = next; start.value = 0; mode.value = 'auto'; open.value = true
}
watch([() => props.items, () => props.everyVisit], () => {
  // A late site policy can supersede an auto request, never a manual selection.
  if (!open.value && !manualOpening) { ++attempt; void auto() }
}, { immediate:true, flush: 'post' })
function afterOtherDialog(event: Event) {
  if (event.target instanceof HTMLDialogElement && event.target !== reader.value?.modal) void auto()
}
onMounted(() => document.addEventListener('close', afterOtherDialog, true))
onScopeDispose(() => {
  alive = false; ++attempt
  document.removeEventListener('close', afterOtherDialog, true)
})
async function list(event: MouseEvent) {
  if (event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return
  event.preventDefault()
  if (!canOpen() || !props.items?.length) return
  if (manualOpening) return
  const id=++attempt; seen.clear(); issue.value = ''; loading.value = true; manualOpening=true
  try {
    if (!await ensureReader(id) || !canOpen() || !props.items?.length) return
    returnFocus.value = entry.value ?? null
    queue.value = props.items.slice(); start.value = 0; mode.value = 'list'; open.value = true
  } finally { manualOpening=false; if (id===attempt) loading.value=false }
}
async function read(i: number) {
  if (!reader.value?.modal?.open || mode.value !== 'list' || !queue.value[i]) return
  const id = ++attempt
  loading.value = true; issue.value = ''
  if (!await prepare(id) || id !== attempt || !reader.value?.modal?.open) return
  start.value = i; mode.value = 'manual'
}
function opened() {
  if (mode.value !== 'auto') return
  // Original automatic policy acknowledges the entire displayed popup queue on close.
  const revisions = queue.value.map(revision)
  showed(revisions)
  revisions.forEach(key => seen.add(key))
}
function viewed(i: number) {
  if (mode.value === 'manual' && queue.value[i]) seen.add(revision(queue.value[i]))
}
function closed() {
  ++attempt; loading.value = false; issue.value = ''
  if (seen.size) acknowledge([...seen])
  seen.clear()
  // Leave the last presentation intact for native dialog exit; the next open
  // supplies a new queue. A close event is not a new auto-open trigger.
}
const retry = () => window.location.assign('/')
</script>

<template>
  <a v-if="items?.length" ref="entry" href="/inbox?section=announcements" class="notice-entry" aria-haspopup="dialog" @click="list">
    <UiIcon name="header-megaphone" :size="20"/><strong>平台公告</strong><span>{{ items[0]?.title }}</span><small>{{ items.length }} 条 <UiIcon name="ui-next" :size="16"/></small>
  </a>
  <LoadFeedback v-if="issue && !open" :error="issue" @retry="retry"/>
  <Reader v-if="Reader" ref="reader" v-model:open="open" :listing="mode === 'list'" :items="queue" :start-index="start"
    :return-focus="returnFocus" @opened="opened" @viewed="viewed" @closed="closed">
    <template #list>
      <button v-for="(n,i) in queue" :key="n.id" type="button" class="notice-row" :data-row="i" @click="read(i)">
        <span>{{ n.title }}<time v-if="n.createdAt">{{ n.createdAt.replace('T',' ') }}</time></span><UiIcon name="ui-next" :size="16"/>
      </button>
      <span v-if="loading" role="status">读取公告正文…</span>
      <LoadFeedback v-if="issue" :error="issue" @retry="retry"/>
    </template>
    <template #list-footer="{ close }">
      <RouterLink class="notice-inbox" to="/inbox?section=announcements" @click="close">公告收件箱 <UiIcon name="ui-next" :size="16"/></RouterLink>
    </template>
  </Reader>
</template>

<style scoped>
.notice-entry,.notice-row,.notice-inbox { display: flex; align-items: center; gap: var(--ui-space-2); }
.notice-entry { min-width:0; background: var(--surface); border-radius: var(--ui-radius-md); min-height: var(--ui-touch); padding: var(--ui-space-2) var(--ui-space-3); box-shadow: var(--theme-elevation,var(--ui-shadow)); }
.notice-entry strong,.notice-entry small { flex: none; font-size: .875rem; }
.notice-entry small,time { color: var(--muted); font-size: var(--ui-font-caption); }
.notice-entry span { flex: 1; min-width: 0; color: var(--muted); font-size: .875rem; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.notice-row { justify-content: space-between; width: 100%; min-height: var(--ui-touch); padding: var(--ui-space-2) 0; border: 0; background: none; color: inherit; text-align: start; overflow-wrap: anywhere; }
time { display: block; margin-block-start: var(--ui-space-1); }
.notice-inbox { display: inline-flex; min-height: var(--ui-touch); font-size: .875rem; font-weight: 600; }
</style>
