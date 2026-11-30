<script setup lang="ts">
import type { RouteLocationRaw } from 'vue-router'
import UiIcon from './UiIcon.vue'
defineProps<{to:RouteLocationRaw; workspace?:boolean}>()
</script>
<template>
  <RouterLink class="button access-entry" :to="to">
    <span class="entry-icon"><UiIcon :name="workspace?'svc-gamepad':'svc-login'" :size="28"/></span>
    <span class="entry-label"><slot/></span>
    <UiIcon class="entry-next" name="ui-next" :size="18"/>
  </RouterLink>
</template>
<style scoped>
.access-entry {
  display: grid; grid-template-columns: auto minmax(0,1fr) auto; align-items: center; gap: var(--ui-space-3);
  min-height: 64px; padding: var(--ui-space-4); border-radius: var(--ui-radius-md);
  background: var(--surface); box-shadow: var(--theme-elevation,var(--ui-shadow)); text-align: start;
}
.entry-icon { display: grid; place-items: center; width: 44px; height: 44px; color: var(--text); }
.entry-label { font-size: 1rem; font-weight: 600; color: var(--text); overflow-wrap: anywhere; }
.entry-next { color: var(--muted); opacity: .7; }
</style>
