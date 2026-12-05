<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { sampled, type LayoutMode } from './grid-list-morph'

const props = defineProps<{ modelValue: LayoutMode; admin?: boolean }>()
const emit = defineEmits<{ (e:'update:modelValue', value:LayoutMode):void }>()
const next = computed<LayoutMode>(() => props.modelValue === 'grid' ? 'list' : 'grid')
const label = computed(() => next.value === 'grid' ? '切换到网格视图' : '切换到列表视图')
const icon = ref<SVGSVGElement>()
let movement: Animation | undefined
function toggle() {
  const value = next.value
  emit('update:modelValue',value)
  movement?.cancel()
  if (icon.value?.animate && !matchMedia('(prefers-reduced-motion: reduce)').matches) {
    const angle = value === 'grid' ? -12 : 12
    movement = icon.value.animate(sampled('control', p => ({
      transform:`rotate(${angle*(1-p)}deg) scale(${.84+.16*p})`,
    })),600)
  }
}
onBeforeUnmount(() => movement?.cancel())
</script>
<template>
  <button class="layout-switch" :class="{'staff-switch':admin}" type="button"
    :data-mode="modelValue" :aria-label="label" :title="label" @click="toggle">
    <span class="layout-face">
      <svg ref="icon" viewBox="0 0 20 20" aria-hidden="true">
        <g v-if="next==='grid'">
          <rect v-for="[x,y] in [[3,3],[11,3],[3,11],[11,11]]" :key="x+':'+y" :x="x" :y="y" width="6" height="6" rx="1.5"/>
        </g>
        <path v-else d="M3.5 5h1m3.5 0h8.5m-13 5h1m3.5 0h8.5m-13 5h1m3.5 0h8.5"/>
      </svg>
    </span>
  </button>
</template>
<style scoped>
.layout-switch { --hit:44px; --face:34px; flex:none; align-self:center; display:inline-grid; place-items:center; width:var(--hit); height:var(--hit); padding:0; border:0; background:transparent; color:inherit; border-radius:10px; cursor:pointer; }
.layout-face { box-sizing:border-box; display:grid; place-items:center; width:var(--face); height:var(--face); border-radius:9px; background:var(--ui-subtle,transparent); }
.layout-switch svg { width:18px; height:18px; fill:none; stroke:currentColor; stroke-width:1.6; stroke-linecap:round; stroke-linejoin:round; }
.layout-switch:focus-visible { outline:2px solid currentColor; outline-offset:-2px; }
.layout-switch:active .layout-face { background:color-mix(in srgb,currentColor 12%,transparent); }
.staff-switch { --hit:32px; --face:32px; border-radius:var(--el-border-radius-base); color:var(--el-text-color-regular); }
.staff-switch .layout-face { border-radius:inherit; border:1px solid var(--el-border-color); background:var(--el-fill-color-blank); }
:global(html[data-admin-shell=h5] .staff-switch) { --hit:44px; }
@media(hover:hover){.layout-switch:hover .layout-face {color:var(--el-color-primary,currentColor);background:color-mix(in srgb,currentColor 8%,transparent);}}
</style>
