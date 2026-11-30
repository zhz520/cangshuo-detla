<script setup lang="ts">
import UiIcon from './UiIcon.vue'
defineProps<{ title:string; icon:'svc-info'|'menu-help' }>()
</script>
<template>
  <section class="recovery" aria-labelledby="recovery-heading">
    <div class="recovery-body">
      <span class="recovery-mark"><UiIcon :name="icon" :size="26" /></span>
      <h2 id="recovery-heading">{{ title }}</h2>
    </div>
    <div class="recovery-command"><slot /></div>
    <div v-if="$slots.feedback" class="recovery-feedback"><slot name="feedback" /></div>
  </section>
</template>
<style scoped>
.recovery { width:100%;max-width:32rem;margin:clamp(var(--ui-space-5),9vh,5rem) auto var(--ui-space-5);
  background:var(--surface);border-radius:var(--ui-radius-lg);padding:var(--ui-space-5);
  display:grid;gap:var(--ui-space-4);box-shadow:var(--theme-elevation,var(--ui-shadow)) }
.recovery-body { display:flex;align-items:center;gap:var(--ui-space-3);min-width:0 }
.recovery-mark { display:grid;place-items:center;flex:none;inline-size:var(--ui-touch);block-size:var(--ui-touch);color:var(--text) }
.recovery-body h2 { overflow-wrap:anywhere }
.recovery-command { border-block-start:1px solid var(--line);padding-block-start:var(--ui-space-4);display:grid }
.recovery-feedback { min-block-size:1.5em;font-size:var(--ui-font-caption);color:var(--muted);overflow-wrap:anywhere }
</style>
