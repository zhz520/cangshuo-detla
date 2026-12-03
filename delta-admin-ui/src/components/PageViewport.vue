<template>
  <Transition name="viewport" :appear="shell" @before-leave="prepareExit" @before-enter="prepareEntry"
    @after-leave="forgetExit" @leave-cancelled="forgetExit"
    :onLeave="tabPaths ? undefined : removeImmediately">
    <div :key="viewportKey(page, shell)" class="page-viewport" :data-nav-kind="state.kind"
      :data-tab-index="tabPaths?.indexOf(page.path)"
      :class="[shell ? 'page-viewport--shell' : 'layout-page-frame', { 'viewport-departing': state.leaving === (shell ? 'shell' : 'page') }]">
      <PageReadHint v-if="!shell && pendingReads.has(page.fullPath)" :key="page.fullPath" />
      <slot />
    </div>
  </Transition>
</template>

<script setup>
import { onBeforeUnmount } from 'vue'
import { pendingReads } from '@/utils/loading-feedback'
import PageReadHint from './PageReadHint.vue'
import { viewportKey } from '@/utils/page-viewport'
import { navigationMotion } from '@/utils/navigation-motion'
const { state } = navigationMotion
const props = defineProps({ page: { type: Object, required: true }, shell: Boolean, tabPaths: Array })
function removeImmediately(_element, done) { done() }

// Only the staff mobile page outlet has a pair of sliding surfaces. PC and the
// outer shell keep their original ownership/lifecycle. Guard time is not motion time.
let slide, depth, outgoing
function prepareExit(el) {
  if (!props.tabPaths) return
  const from = Number(el.dataset.tabIndex), to = props.tabPaths.indexOf(props.page.path)
  // A still-moving pair was superseded: settle the latest destination in this
  // paint, rather than rewinding the half-visible entry or queuing a third page.
  depth = from >= 0 && to >= 0 ? 'peer' : 'detail'
  slide = outgoing || matchMedia('(prefers-reduced-motion: reduce)').matches ? 'none'
    : from >= 0 && to >= 0 ? (to > from ? 'next' : 'previous')
    : state.kind === 'back' ? 'previous' : 'next'
  // Vue owns the end event (including the browser's units and frame budget).
  // Drop an interrupted visual surface immediately; Vue can finish its own
  // bookkeeping even if its already-unmounted DOM is no longer connected.
  outgoing?.remove()
  outgoing = slide === 'none' ? undefined : el
  el.dataset.depth = depth
  el.dataset.slide = slide
  el.dataset.navKind = state.kind
  if (el.contains(document.activeElement)) el.closest('main')?.focus({ preventScroll: true })
  el.inert = true
  el.setAttribute('aria-hidden', 'true')
  // The scroll/focus restorer and any label/id lookup must find the new page.
  el.classList.remove('layout-page-frame', 'viewport-departing')
  if (slide === 'none') el.remove()
  for (const node of el.querySelectorAll('[id]')) node.removeAttribute('id')
}
function prepareEntry(el) {
  if (!props.tabPaths) return
  el.dataset.slide = slide || 'none'
  el.dataset.depth = depth
}
function forgetExit(el) { if (outgoing === el) outgoing = undefined }
onBeforeUnmount(() => { outgoing?.remove(); outgoing = undefined })
</script>
