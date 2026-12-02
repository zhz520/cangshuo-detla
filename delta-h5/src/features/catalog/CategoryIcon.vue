<script setup lang="ts">
import {computed} from 'vue'
import MediaImage from '../../shared/MediaImage.vue'
import UiIcon from '../../shared/UiIcon.vue'
import {categoryBorderRadius, categoryIconSize} from './categoryIconSize'

const props=defineProps<{category:{
  icon?:string|null; iconSize?:number|null; iconRadiusEnabled?:boolean|number|null; iconRadius?:number|null
}; fallback?:string}>()
const edge=computed(()=>categoryIconSize(props.category.iconSize))
const radius=computed(()=>categoryBorderRadius(props.category.iconRadiusEnabled,props.category.iconRadius))
</script>
<template>
  <MediaImage v-if="category.icon" :src="category.icon" class="category-art" :class="{'library-icon':category.icon.startsWith('/static/category-icons/')}"
    :style="{width:edge+'px',height:edge+'px',borderRadius:radius}"/>
  <UiIcon v-else-if="fallback" :name="fallback" :size="edge" :style="{borderRadius:radius, overflow:'hidden'}"/>
</template>
<style scoped>
.category-art { flex:none; overflow:hidden; background:none; }
.category-art:not(.library-icon) :deep(img) { width:100%; height:100%; object-fit:cover; border-radius:inherit; }
.library-icon :deep(img) { object-fit:contain; }
:root[data-theme=dark] .library-icon :deep(img) { filter:brightness(0) invert(1); }
@media (prefers-color-scheme:dark) {
  :root:not([data-theme]) .library-icon :deep(img) { filter:brightness(0) invert(1); }
}
</style>
