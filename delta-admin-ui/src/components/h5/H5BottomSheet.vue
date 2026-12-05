<script setup>
import { nextTick, onBeforeUnmount, useId } from 'vue'
import { bindSpringSheet } from '../../../../contracts/spring-sheet'
const uid = useId()
let release
async function attach() {
  await nextTick()
  const el = document.getElementById(uid)
  if (!open.value || !el || release) return
  release = bindSpringSheet(el, () => { open.value = false })
}
function detach() { release?.(); release = undefined }
onBeforeUnmount(detach)
const open = defineModel({ type: Boolean, required: true })
// Desktop callers may supply a width; never apply it as the mobile drawer height.
defineProps({ size: String, title: { type: String, required: true } })

// Element's pointer focus policy can let the first Tab after a tap escape at
// either edge. Only handle that boundary; nested poppers keep their own scope.
function keepTabInside(event) {
  if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey) return
  const sheet = event.currentTarget
  if (event.target.closest('[role="dialog"]') !== sheet) return
  const controls = [...sheet.querySelectorAll('button, input, select, textarea, a[href], [tabindex]')]
    .filter(el => el.tabIndex >= 0 && !el.matches(':disabled') && !el.closest('[inert]') && el.getClientRects().length && getComputedStyle(el).visibility !== 'hidden')
  const first = controls[0], last = controls.at(-1)
  if (!first) return
  if (event.shiftKey ? event.target === first : event.target === last) {
    event.preventDefault()
    const next = event.shiftKey ? last : first
    next.focus()
  }
}
</script>

<template>
  <!-- Reuse the app's overlay stack, Escape, focus restoration and scroll lock. -->
  <el-drawer :id="uid" @open="attach" @close="detach" v-model="open" class="h5-bottom-sheet" modal-class="h5-sheet-overlay" :title="title"
    destroy-on-close direction="btt" size="auto" append-to-body @keydown.tab.capture="keepTabInside">
    <slot />
    <template v-if="$slots.footer" #footer><slot name="footer" /></template>
  </el-drawer>
</template>
