<template>
  <div v-if="visible && !regional" class="page-read-hint" role="status">
    <span class="sr-only">正在加载页面数据</span>
  </div>
</template>

<script setup>
import { ref, onMounted, onUnmounted } from 'vue'
const visible = ref(false), regional = ref(false)
let timer, observer
onMounted(() => {
  timer = setTimeout(() => {
    // Existing directives and teleported dialogs can own a local indicator.
    // Observe only during a slow foreground read, never during polls or idle.
    function update() {
      const cues = document.querySelectorAll('.el-loading-mask, .async-state-skeleton, .read-skeleton, .h5-page-skeleton, .load-feedback[role="status"]')
      regional.value = Array.from(cues).some(el => el.getClientRects().length && getComputedStyle(el).visibility === 'visible')
    }
    update()
    visible.value = true
    observer = new MutationObserver(update)
    observer.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class', 'hidden', 'role'] })
  }, 160)
})
onUnmounted(() => { clearTimeout(timer); observer?.disconnect() })
</script>

<style scoped>
.page-read-hint { position: absolute; inset: 0 0 auto; height: 2px; background: var(--app-border); pointer-events: none; z-index: 1; }
.page-read-hint::before { content: ''; display: block; width: 35%; height: 100%; background: var(--app-primary); }
@media (prefers-reduced-motion: no-preference) {
  .page-read-hint::before { animation: read-track var(--delta-motion-pulse) var(--delta-motion-ease) infinite alternate; }
  @keyframes read-track { to { transform: translateX(180%); } }
}
</style>
