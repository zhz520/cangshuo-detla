<script setup lang="ts">
import {onMounted,onUnmounted,ref} from 'vue'
import {useRoute} from 'vue-router'
const props=defineProps<{label:string;entry?:boolean}>()
const route=useRoute(),container=ref<HTMLElement>(),wholePage=ref(false)
const painted=ref(false)
let timer:ReturnType<typeof setTimeout>
onMounted(()=>{
  // Only an otherwise empty route outlet gets a full page skeleton. Filters, retries
  // and pagination inside populated regions stay local.
  wholePage.value=!!container.value?.matches('.screen > :only-child')
  const delay=props.entry?Math.max(0,160-performance.now()):160
  if(delay)timer=setTimeout(()=>{painted.value=true},delay)
  else painted.value=true
})
onUnmounted(()=>clearTimeout(timer))
</script>
<template>
  <div ref="container" class="pending-layout" :class="{quiet:!painted}" role="status" :aria-label="label" aria-busy="true">
    <component :is="'delta-skeleton'" :path="route.path" :scope="entry?'entry':wholePage?'page':'region'" aria-hidden="true"/>
  </div>
</template>
<style scoped>
/* Reserve the same space and announce loading immediately; only delay the paint. */
.quiet{opacity:0}
.pending-layout{min-width:0;width:100%}
</style>
