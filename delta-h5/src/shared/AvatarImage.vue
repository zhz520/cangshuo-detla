<script setup lang="ts">
import { computed, inject } from 'vue'
import { storefrontAvatar } from '../app/site'
import MediaImage from './MediaImage.vue'
import { safeImage } from './media'

const props = defineProps<{ src?: string | null; alt?: string; eager?: boolean }>()
const siteLogo = inject(storefrontAvatar, undefined)
const placeholder = '/static/images/delta-default-avatar.png'
const placeholders = new Set([placeholder, '/static/images/default-avatar.png', '/images/default-avatar.png'])

function avatarSource(raw?: string | null) {
  const source = typeof raw === 'string' ? raw.trim() : ''
  const url = safeImage(source)
  // safeImage makes same-origin paths relative. Match only the known paths, not filenames
  // in uploads or URLs from other origins, even if they end in "default-avatar.png".
  const path = url.split('?', 1)[0] ?? ''
  return !url || url.startsWith('//') || placeholders.has(path) ? undefined : source
}
const custom = computed(() => avatarSource(props.src))
const fallbacks = computed(() => [avatarSource(siteLogo?.value), placeholder])
</script>

<template>
  <MediaImage :src="custom" :alt="alt" :eager="eager" :fallbacks="fallbacks" />
</template>
