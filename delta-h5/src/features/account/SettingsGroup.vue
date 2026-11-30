<script setup lang="ts">
defineProps<{title:string; quiet?:boolean}>()
</script>
<template>
  <section class="settings-group">
    <h2 :class="{'visually-hidden':quiet}">{{ title }}</h2>
    <nav :aria-label="title" class="card settings-rows"><slot /></nav>
  </section>
</template>
<style scoped>
.settings-group { min-width:0; display:grid; gap:var(--ui-space-2); }
h2 { font-size:.8125rem; font-weight:600; color:var(--muted); margin-inline:var(--ui-space-2); letter-spacing:0; }
.settings-rows { display:grid; gap:2px; padding:var(--ui-space-2) var(--ui-space-4); }
.settings-rows :deep([role=alert]) { padding-block:var(--ui-space-2); }
</style>
