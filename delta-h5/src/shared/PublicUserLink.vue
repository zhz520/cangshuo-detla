<script setup lang="ts">
import { computed } from 'vue'
import { publicUserHome, type PublicUserIdentity } from './publicUser'

// Pass only the user ID exposed for this identity, never a player, staff or record ID.
const props = defineProps<{ identity?: PublicUserIdentity }>()
const to = computed(() => props.identity && publicUserHome(props.identity))
</script>

<template>
  <RouterLink v-if="to" :to="to" class="profile-link"><slot /></RouterLink>
  <span v-else><slot /></span>
</template>

<style scoped>
.profile-link {
  display: inline-flex; align-items: center; gap: var(--ui-space-2);
  min-height: var(--ui-touch); max-width: 100%; overflow-wrap: anywhere;
  text-decoration: none; font-weight: 600;
}
.profile-link:active { opacity: .7; }
.profile-link:focus-visible { outline: 2px solid var(--focus); outline-offset: 2px; border-radius: var(--ui-radius-sm); }
</style>
