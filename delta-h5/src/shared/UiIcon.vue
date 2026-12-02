<script setup lang="ts">
import { computed } from 'vue'
import { iconDrawing, iconGlyph } from './entryIcons'

const props = defineProps<{name:string;size?:number}>()
const drawing = computed(() => iconDrawing(props.name))
</script>

<template>
  <svg class="ui-icon" :data-icon="name" :data-glyph="iconGlyph(name)" :data-icon-action="$attrs.onClick ? '' : undefined"
    :width="size ?? 22" :height="size ?? 22" v-bind="drawing?.frame" aria-hidden="true" focusable="false">
    <component v-for="(part,index) in drawing?.parts" :key="index" :is="part.tag" v-bind="part.attrs"/>
  </svg>
</template>

<style scoped>.ui-icon{display:inline-block;vertical-align:middle;flex:none;color:inherit}</style>
