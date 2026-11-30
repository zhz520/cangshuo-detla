<script setup lang="ts">
import { isEntryIcon } from './entryIcons'
import sprite from './store-icons.svg?no-inline'
defineProps<{name:string;size?:number}>()
</script>
<template><svg class="ui-icon" :width="size??22" :height="size??22" aria-hidden="true" focusable="false"><use :href="(isEntryIcon(name)?'':sprite)+'#'+name"/></svg></template>
<style scoped>.ui-icon{display:inline-block;vertical-align:middle;flex:none;color:inherit}</style>
