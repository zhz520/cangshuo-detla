<script setup lang="ts">
import { ref, watch } from 'vue'
import UiIcon from '../../shared/UiIcon.vue'

const props = defineProps<{ id:number|string }>()
const feedback = ref<'copied'|'failed'|''>('')
watch(() => props.id, () => { feedback.value = '' }, { flush:'sync' })

async function copy() {
  const id = props.id
  feedback.value = ''
  try {
    await navigator.clipboard.writeText(String(id))
    if (props.id === id) feedback.value = 'copied'
  } catch {
    if (props.id === id) feedback.value = 'failed'
  }
}
</script>

<template>
  <div class="uid-control">
    <button type="button" aria-label="复制 UID" @click="copy">
      <span>UID <strong>{{ id }}</strong></span>
      <UiIcon :name="feedback === 'copied' ? 'ui-badge-check' : 'svc-copy'" :size="16"/>
    </button>
    <span class="uid-status" :class="{ 'uid-error': feedback === 'failed' }" role="status">
      {{ feedback === 'copied' ? 'UID 已复制' : feedback === 'failed' ? '无法自动复制，可选中 UID 复制' : '' }}
    </span>
  </div>
</template>

<style scoped>
.uid-control { min-inline-size:0; }
.uid-control button {
  display:inline-flex; align-items:center; gap:var(--ui-space-1); min-block-size:var(--ui-touch);
  max-inline-size:100%; padding:0; border:0; border-radius:var(--ui-radius-sm); background:none;
  color:inherit; font:inherit; font-variant-numeric:tabular-nums; text-align:start;
}
.uid-control button span { overflow-wrap:anywhere; user-select:text; }
.uid-control strong { font-weight:600; }
.uid-control .ui-icon { flex:none; }
.uid-status:not(.uid-error) { position:absolute; inline-size:1px; block-size:1px; overflow:hidden; clip-path:inset(50%); white-space:nowrap; }
.uid-error { display:block; }
</style>
