<script setup lang="ts">
import {computed} from 'vue'
import MediaImage from '../../shared/MediaImage.vue'
import UiIcon from '../../shared/UiIcon.vue'
import {categoryIconSize} from './categoryIconSize'

const props=defineProps<{src?:string; size?:number; fallback?:string}>()
const edge=computed(()=>categoryIconSize(props.size))
</script>
<template>
  <MediaImage v-if="src" :src="src" class="category-art" :class="{'library-icon':src.startsWith('/static/category-icons/')}"
    :style="{width:edge+'px',height:edge+'px'}"/>
  <UiIcon v-else-if="fallback" :name="fallback" :size="edge"/>
</template>
<style scoped>
.category-art { flex:none; border-radius:22%; overflow:hidden; background:none; }
.category-art:not(.library-icon) :deep(img) { width:100%; height:100%; object-fit:cover; border-radius:inherit; }
.library-icon :deep(img) { object-fit:contain; }
:root[data-theme=dark] .library-icon :deep(img) { filter:brightness(0) invert(1); }
@media (prefers-color-scheme:dark) {
  :root:not([data-theme]) .library-icon :deep(img) { filter:brightness(0) invert(1); }
}
</style>
