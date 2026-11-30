<script setup lang="ts">
import { computed } from 'vue'
import { useStorefrontSite } from '../../app/site'
const {data}=useStorefrontSite()
const text=computed(()=>data.value?.tech_support_text?.trim())
const href=computed(()=>{
  const raw=data.value?.tech_support_url?.trim()
  if(!raw || !/^https?:\/\//i.test(raw))return
  try{
    const url=new URL(raw)
    if(url.hostname && !url.username && !url.password)return url.href
  }catch{ /* Invalid or absent destination: show the configured text only. */ }
})
</script>
<template>
  <footer v-if="text" class="support-footer muted">
    <a v-if="href" :href="href" rel="noreferrer">{{ text }}</a><span v-else>{{ text }}</span>
  </footer>
</template>
<style scoped>
.support-footer{text-align:center;overflow-wrap:anywhere;font-size:var(--ui-font-caption)}
.support-footer a{display:inline-block;padding-block:var(--ui-space-3);text-decoration:underline}
</style>
