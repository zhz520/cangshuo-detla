<script setup lang="ts">
import { computed, ref } from 'vue'

const props = defineProps<{ tier?: unknown }>()
const tier = computed(() => props.tier && typeof props.tier === 'object'
  ? props.tier as Record<string, unknown> : null)
const imagePath = /^\/file\/(?:[a-z0-9][a-z0-9-]{0,47}\/)?\d{4}\/\d{2}\/\d{2}\/[a-f0-9-]{32,36}\.(?:png|jpe?g|gif|webp)$/i
const failedImage = ref('')
const iconUrl = computed(() => {
  const url = tier.value?.iconUrl
  return typeof url === 'string' && imagePath.test(url) && url !== failedImage.value ? url : ''
})
const iconKey = computed(() => {
  const key = tier.value?.iconKey
  if (typeof key === 'string' && /^lv[1-8]$/.test(key)) return key
  const rank = Number(tier.value?.rank)
  return `lv${Number.isInteger(rank) && rank > 0 ? Math.min(rank, 8) : 1}`
})
const size = computed(() => {
  const value = Number(tier.value?.iconSize)
  return Number.isInteger(value) && value >= 14 && value <= 40 ? value : 18
})
const hasBadge = computed(() => tier.value && Boolean(
  tier.value.code || tier.value.name || tier.value.rank || tier.value.iconKey || iconUrl.value))
</script>

<template>
  <img v-if="hasBadge && iconUrl" :key="iconUrl" class="membership-badge" :src="iconUrl"
    :width="size" :height="size" alt="" @error="failedImage = iconUrl" />
  <svg v-else-if="hasBadge" class="membership-badge" :width="size" :height="size"
    viewBox="0 0 24 24" aria-hidden="true" focusable="false">
    <use :href="`/static/membership-icons.svg#${iconKey}`" />
  </svg>
</template>

<style scoped>
.membership-badge { display: inline-block; flex: none; object-fit: contain; vertical-align: middle; }
</style>
