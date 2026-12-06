<script setup lang="ts">
import { computed, ref } from 'vue'
import { membershipTone } from '../../features/account/membershipTone'
import '../../features/account/membershipTheme.css'

const props = defineProps<{ tier?: unknown; showName?: boolean }>()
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
  <span v-if="hasBadge" class="membership-badge-inline account-tier-tone" :class="{ 'tier-plaque': showName && tier?.name }"
    :data-tier-tone="membershipTone(Number(tier?.rank))">
    <img v-if="iconUrl" :key="iconUrl" class="membership-badge" :src="iconUrl"
      :width="size" :height="size" alt="" @error="failedImage = iconUrl" />
    <svg v-else class="membership-badge" :width="size" :height="size"
      viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <use :href="'/static/membership-icons.svg#' + iconKey" />
    </svg>
    <span v-if="showName && typeof tier?.name === 'string'" class="membership-badge-name">{{ tier.name }}</span>
  </span>
</template>

<style scoped>
.membership-badge-inline { display: inline-flex; align-items: center; gap: .3em; width: fit-content; max-width: 100%; min-width: 0; justify-self: start; align-self: flex-start; flex: 0 0 auto; vertical-align: middle; }
.membership-badge-name { min-width: 0; overflow-wrap: anywhere; line-height: 1.2; }
.membership-badge { display: inline-block; flex: none; object-fit: contain; vertical-align: middle; }
</style>
