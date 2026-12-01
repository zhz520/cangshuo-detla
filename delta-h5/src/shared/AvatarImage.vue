<script setup lang="ts">
import { computed, inject } from 'vue'
import { storefrontAvatar } from '../app/site'
import MediaImage from './MediaImage.vue'

defineProps<{ src?: string; alt?: string; eager?: boolean }>()
const siteLogo = inject(storefrontAvatar, undefined)
const fallbacks = computed(() => [siteLogo?.value, '/static/images/delta-default-avatar.png'])
</script>

<template>
  <MediaImage :src="src" :alt="alt" :eager="eager" :fallbacks="fallbacks" />
</template>
