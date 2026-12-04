<template>
  <Rich v-if="enhanced" :type="type" :label="label"/>
  <section v-else class="h5-page-skeleton" :data-type="type" role="status" :aria-label="label">
    <span class="sr-only">{{ label }}</span>
    <div class="skeleton-preview skeleton-preview--phone" aria-hidden="true"><i v-for="n in 6" :key="n"/></div>
  </section>
</template>

<script setup>
import { defineAsyncComponent, h, onMounted, onUnmounted, ref } from 'vue'
defineProps({type:{type:String,default:'list'},label:{type:String,default:'正在加载'}})
const enhanced=ref(false)
const Rich=defineAsyncComponent({
  loader:()=>import('./H5PageSkeletonDetail.vue'),
  loadingComponent:{render:()=>h('div',{class:'skeleton-preview skeleton-preview--phone',role:'status','aria-label':'正在加载'},Array.from({length:6},()=>h('i')))},
  delay:0
})
let timer
onMounted(()=>{timer=setTimeout(()=>{enhanced.value=true},240)})
onUnmounted(()=>clearTimeout(timer))
</script>
