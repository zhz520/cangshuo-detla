<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import { computed } from 'vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import UiIcon from '../../shared/UiIcon.vue'
import type { PublicPlayerCard } from './api'

const props=defineProps<{ player:PublicPlayerCard }>()
const rating=computed(()=>Number(props.player.avgRating))
</script>
<template>
  <RouterLink class="player-row" :to="{name:'player',params:{id:player.playerId}}">
    <AvatarImage class="player-avatar" :src="player.avatar || undefined"/>
    <span class="player-info">
      <strong>{{ player.nickname || '打手主页' }}<VerifiedPlayerBadge/></strong>
      <small>
        <span v-if="player.levelName">{{ player.levelName }}</span>
        <span v-if="player.onlineStatus != null">{{ player.onlineStatus ? '在线' : '离线' }}</span>
        <span v-if="rating > 0 && rating <= 5">{{ rating.toFixed(1) }} 分</span>
      </small>
    </span>
    <UiIcon name="ui-next" :size="16"/>
  </RouterLink>
</template>
<style scoped>
.player-row { display:grid; grid-template-columns:44px minmax(0,1fr) auto; gap:12px; align-items:center; min-height:56px; color:var(--text); }
.player-avatar { width:44px; height:44px; border-radius:50%; }
.player-info { min-width:0; overflow-wrap:anywhere; }
.player-info strong { display:block; font-size:.9375rem; }
.player-info small { display:flex; flex-wrap:wrap; column-gap:8px; font-size:.8125rem; color:var(--muted); }
</style>
