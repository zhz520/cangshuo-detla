<template>
  <i v-if="count > 0" class="nav-dot" :class="{ compact }" role="img" :aria-label="`${count}${unit}`">{{ compact ? '' : count > 99 ? '99+' : count }}</i>
</template>

<script setup>
defineProps({ count: Number, compact: Boolean, unit: { type: String, default: '项提醒' } })
</script>

<style scoped>
.nav-dot { display:inline-flex; align-items:center; justify-content:center; flex:none; margin-inline-start:5px; padding:0 4px; min-width:17px; box-sizing:border-box; border-radius:12px; background:#b23d4b; color:white; font:600 11px/17px sans-serif; vertical-align:middle; }
.compact { position:absolute; inset-inline-end:5px; top:7px; min-width:8px; height:8px; padding:0; }
</style>
