<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import UiIcon from './UiIcon.vue'
import LoadFeedback from './LoadFeedback.vue'
import type { noticeHTML } from './noticeContent'

type Notice = { id: number|string; title: string; content?: string }
const props = defineProps<{
  open: boolean; items: Notice[]; startIndex?: number
  listing?: boolean; returnFocus?: HTMLElement|null
}>()
const emit = defineEmits<{
  'update:open': [boolean]; closed: []; opened: []; viewed: [index: number]
}>()
const modal = ref<HTMLDialogElement>(), body = ref<HTMLElement>(), heading = ref<HTMLHeadingElement>()
const formatter = shallowRef<typeof noticeHTML>(), loadError = ref('')
const index = ref(0), cycle = ref(0)
const clamp = (i: number) => Math.max(0, Math.min(Number.isFinite(i) ? Math.trunc(i) : 0, props.items.length - 1))
const page = computed(() => clamp(index.value))
const current = computed(() => props.items[page.value])
const html = computed(() => formatter.value?.(current.value?.content))
let active = true, session: { trigger: HTMLElement|null; page?: number; id?: Notice['id'] }|null = null

// Home waits for this before showing/marking an automatic notice. The inbox
// can open immediately and show local loading/retry feedback in the same panel.
async function prepare() {
  if (formatter.value) return true
  loadError.value = ''
  try {
    const { noticeHTML: render } = await import('./noticeContent')
    if (active) formatter.value = render
    return active
  } catch {
    if (active) loadError.value = '公告正文暂时无法打开'
    return false
  }
}
defineExpose({ modal, prepare })

function didClose() {
  // close() queues a native event. Only finish the session whose dialog is
  // actually closed; a queued event must not close/refocus a reopened dialog.
  if (!active || !session || modal.value?.open) return
  const { trigger } = session
  session = null
  ++cycle.value
  emit('update:open', false)
  emit('closed')
  if (trigger?.isConnected && !document.querySelector('dialog[open]')) trigger.focus({ preventScroll: true })
}
function close() {
  if (!modal.value?.open || !session) return
  modal.value.close()
  didClose()
}
function turn(to: number) {
  if (modal.value?.open && !props.listing) index.value = clamp(to)
}
watch([() => props.open, () => props.startIndex, () => props.listing, cycle], () => {
  if (props.open) index.value = clamp(props.startIndex ?? 0)
}, { immediate: true })

// Post-render: both the title we focus and the revision we report belong to
// the committed page, not to an old click or an unresolved rich-text import.
watch([modal, () => props.open, () => props.listing, current, page, formatter, cycle], () => {
  const el = modal.value
  if (!active || !el?.isConnected) return
  if (!props.open || !current.value) {
    if (session) close()
    else if (props.open) emit('update:open', false)
    return
  }
  if (!session) {
    if (document.querySelector('dialog[open]')) { emit('update:open', false); return }
    const focused = document.activeElement
    session = { trigger: props.returnFocus ?? (focused instanceof HTMLElement ? focused : null) }
    el.showModal()
    emit('opened')
    if (props.listing) el.focus({ preventScroll: true })
  }
  if (!el.open) return
  if (props.listing) { session.page = undefined; return }
  if (session.page !== page.value || session.id !== current.value.id) {
    session.page = page.value
    session.id = current.value.id
    body.value?.scrollTo({ top: 0, behavior: 'instant' })
    heading.value?.focus({ preventScroll: true })
  }
  if (formatter.value) emit('viewed', page.value)
  else void prepare()
}, { flush: 'post' })
onBeforeUnmount(() => {
  active = false
  session = null
  if (modal.value?.open) modal.value.close()
})
</script>

<template>
  <dialog ref="modal" class="notice-modal" tabindex="-1" data-presentation="center" :data-listing="listing || undefined"
    :aria-label="listing ? '平台公告' : (current?.title || '公告')" @cancel.prevent="close" @close="didClose">
    <div class="notice-panel">
      <header>
        <div class="notice-bar">
          <div class="notice-kicker"><strong>{{ listing ? '平台公告' : '公告' }}</strong>
            <template v-if="!listing && current">
              <span aria-hidden="true">({{ page + 1 }}/{{ items.length }})</span>
              <span class="visually-hidden" role="status" aria-atomic="true">{{ page + 1 }} / {{ items.length }}</span>
            </template>
          </div>
          <button class="notice-close" type="button" aria-label="关闭" @click="close"><UiIcon name="ui-close" :size="24"/></button>
        </div>
        <h2 v-if="!listing" :key="current?.id" ref="heading" class="notice-title" tabindex="-1">{{ current?.title }}</h2>
      </header>
      <div v-if="listing" class="notice-scroll"><slot name="list" /></div>
      <div v-else ref="body" class="notice-scroll notice-body" tabindex="0" role="region" aria-label="公告正文">
        <div v-if="formatter" class="rich-text" v-html="html"></div>
        <LoadFeedback v-else :pending="!loadError" :error="loadError" @retry="prepare"/>
      </div>
      <footer v-if="listing" class="notice-list-footer"><slot name="list-footer" :close="close" /></footer>
      <footer v-else class="notice-detail-footer">
        <nav v-if="items.length > 1" class="notice-pager" aria-label="切换公告">
          <button type="button" aria-label="上一则公告" :disabled="page === 0" @click="turn(page - 1)"><span>上一条</span></button>
          <button type="button" aria-label="下一则公告" :disabled="page + 1 === items.length" @click="turn(page + 1)"><span>下一条</span></button>
        </nav>
        <button type="button" class="button primary notice-confirm" @click="close">我知道了</button>
      </footer>
    </div>
  </dialog>
</template>

<style scoped>
.notice-modal {
  --notice-gutter: clamp(12px, 4vw, 20px);
  --notice-limit: min(70dvh, calc(100dvh - env(safe-area-inset-top) - env(safe-area-inset-bottom) - 16px));
  border: 0; padding: 0; background: var(--surface); color: var(--text);
}
.notice-modal[data-presentation=center] {
  position: fixed; inset: 0; margin: auto; height: fit-content; max-height: var(--notice-limit);
  width: min(82vw, 29.75rem, calc(100vw - env(safe-area-inset-left) - env(safe-area-inset-right) - 16px));
  max-width: none; overflow: hidden; border-radius: var(--ui-radius-lg);
  box-shadow: var(--ui-dialog-shadow);
}
.notice-panel { display: grid; grid-template: auto minmax(0,1fr) auto / minmax(0,1fr); max-height: var(--notice-limit); }
/* A manual index is a compact reading panel, not a new navigation sheet. */
[data-listing] .notice-panel { max-height:min(50dvh,var(--notice-limit)); }
.notice-modal:focus,.notice-title:focus { outline: none; }
.notice-bar {
  display: flex; align-items: center; justify-content: space-between; gap: var(--ui-space-2);
  min-height: 52px; padding-inline: var(--notice-gutter) max(4px, calc(var(--notice-gutter) - 8px));
  border-block-end: 1px solid var(--line);
}
.notice-kicker { display: flex; align-items: baseline; gap: 8px; font-size: var(--ui-font-section); font-weight: 700; font-variant-numeric: tabular-nums; }
.notice-close {
  display: grid; place-items: center; flex: none; width: var(--ui-touch); height: var(--ui-touch);
  border: 0; padding: 0; background: transparent; color: var(--muted);
}
.notice-title {
  margin: var(--ui-space-4) var(--notice-gutter) var(--ui-space-2); font-size: 1rem; font-weight: 700; line-height: 1.45;
  max-block-size: min(4.35em, 16dvh); overflow: auto; overflow-wrap: anywhere;
}
.notice-scroll { min-height: 0; min-width: 0; overflow: auto; overscroll-behavior: contain; padding: 0 var(--notice-gutter) 4px; overflow-wrap: anywhere; }
.notice-body:focus-visible { outline-offset: -2px; }
.notice-body .rich-text { font-size: var(--ui-font-body); line-height: 1.55; }
.rich-text :deep(:is(ul,ol)) { padding-inline-start: 1.5em; }
.notice-list-footer { padding: 0 var(--notice-gutter) calc(4px + env(safe-area-inset-bottom)); }
.notice-detail-footer { display: grid; gap: 2px; padding: 4px var(--notice-gutter) var(--ui-space-4); border-block-start: 1px solid var(--line); }
.notice-pager { display: flex; align-items: center; justify-content: center; gap: var(--ui-space-3); }
.notice-pager button {
  display: grid; place-items: center; min-height: var(--ui-touch); padding: 0; border: 0; background: transparent; color: var(--text);
}
.notice-pager span { padding: 3px 12px; border: 1px solid var(--line); border-radius: var(--ui-radius-pill); font-size: .8125rem; }
.notice-pager button:disabled { opacity: .4; }
.notice-confirm { width: 100%; min-height: 46px; border-radius: var(--ui-radius-pill); font-size: 1rem; font-weight: 700; }
@media (max-height: 28rem) {
  .notice-bar { min-height: var(--ui-touch); }
  .notice-title { margin-block: 4px; }
  .notice-detail-footer { padding-block: 0 6px; }
  [data-listing] .notice-panel { max-height: var(--notice-limit); }
}
@media (max-height: 20rem) and (min-width: 32rem) {
  /* In a short landscape viewport, share the header line rather than
     shrinking the scroll area or the full-width confirmation target. */
  [data-presentation=center] header {
    display: grid; grid-template-columns: auto minmax(0,1fr) var(--ui-touch); align-items: center;
    gap: var(--ui-space-2); padding-inline: var(--notice-gutter) 4px; border-block-end: 1px solid var(--line);
  }
  [data-presentation=center] .notice-bar { display: contents; }
  .notice-title { grid-area: 1 / 2; margin-inline: 0; }
  .notice-close { grid-area: 1 / 3; }
}
</style>
