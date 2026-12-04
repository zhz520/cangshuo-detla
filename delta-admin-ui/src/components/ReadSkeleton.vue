<template>
  <Rich v-if="enhanced" :shape="shape" :label="label" />
  <section v-else class="read-skeleton read-skeleton--first" :data-shape="shape" role="status" :aria-label="label">
    <span class="sr-only">{{ label }}</span>
    <div class="skeleton-preview" aria-hidden="true"><i v-for="n in 8" :key="n"/></div>
  </section>
</template>

<script setup>
import { defineAsyncComponent, h, onMounted, onUnmounted, ref } from 'vue'
defineProps({ shape:{type:String,default:'list'}, label:{type:String,default:'正在加载'} })
const enhanced=ref(false)
const Rich=defineAsyncComponent({
  loader:()=>import('./ReadSkeletonDetail.vue'),
  loadingComponent:{render:()=>h('div',{class:'skeleton-preview',role:'status','aria-label':'正在加载'},Array.from({length:8},()=>h('i')))},
  delay:0
})
let timer
onMounted(()=>{timer=setTimeout(()=>{enhanced.value=true},240)})
onUnmounted(()=>clearTimeout(timer))
</script>
