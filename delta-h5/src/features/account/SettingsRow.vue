<script setup lang="ts">
import { RouterLink, type RouteLocationRaw } from 'vue-router'
import UiIcon from '../../shared/UiIcon.vue'
import { badgeText } from '../chat/badgeSnapshot'
defineProps<{label:string;to?:RouteLocationRaw;value?:string;icon?:string;badge?:number}>()
</script>
<template>
  <RouterLink v-if="to" :to="to" class="settings-row">
    <UiIcon v-if="icon" :name="icon" :size="24" class="row-icon"/><span>{{label}}</span><b v-if="badge" class="badge-count">{{badgeText(badge)}}</b><small v-if="value">{{value}}</small><i aria-hidden="true"><UiIcon name="ui-next" :size="16"/></i>
  </RouterLink>
  <button v-else type="button" class="settings-row">
    <UiIcon v-if="icon" :name="icon" :size="24" class="row-icon"/><span>{{label}}</span><small v-if="value">{{value}}</small><i aria-hidden="true"><UiIcon name="ui-next" :size="16"/></i>
  </button>
</template>
<style scoped>
.settings-row { min-height:3.5rem; width:100%; display:flex; align-items:center; gap:var(--ui-space-4); text-align:start; padding:var(--ui-space-2) 0; color:var(--text); background:none; border:0; font-size:var(--ui-font-body); font-weight:500; }
.row-icon { color:var(--text); flex:none; }
.settings-row span { flex:1; overflow-wrap:anywhere; }
small,i { color:var(--muted); font-size:.8125rem; }
i { display:inline-flex; align-items:center; font-style:normal; opacity:.65; }
</style>
