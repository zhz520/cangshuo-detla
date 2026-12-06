<script setup lang="ts">
import { computed, ref, useId } from 'vue'
import { membershipTone } from '../../features/account/membershipTone'
import '../../features/account/membershipTheme.css'
import { getLuxuryBadgeIcon } from './luxuryBadgeIcons'

const props = defineProps<{ tier?: unknown; showName?: boolean }>()
const tier = computed(() => props.tier && typeof props.tier === 'object'
  ? props.tier as Record<string, unknown> : null)
const imagePath = /^\/file\/(?:[a-z0-9][a-z0-9-]{0,47}\/)?\d{4}\/\d{2}\/\d{2}\/[a-f0-9-]{32,36}\.(?:png|jpe?g|gif|webp)$/i
const failedImage = ref('')
const gradId = 'mb-lux-' + useId()
const iconUrl = computed(() => {
  const url = tier.value?.iconUrl
  return typeof url === 'string' && imagePath.test(url) && url !== failedImage.value ? url : ''
})
const luxuryIcon = computed(() => getLuxuryBadgeIcon(tier.value?.iconKey))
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
    <span v-else-if="luxuryIcon" class="membership-badge membership-luxury-wrap"
      :class="'membership-motion-' + luxuryIcon.motion"
      :style="{ width: size + 'px', height: size + 'px', '--mb-glow': luxuryIcon.glow }"
      aria-hidden="true">
      <svg class="membership-luxury-svg" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
        <defs>
          <linearGradient :id="gradId" x1="12%" y1="6%" x2="88%" y2="94%">
            <stop offset="0%" :stop-color="luxuryIcon.gradient[0]" />
            <stop offset="50%" :stop-color="luxuryIcon.gradient[1]" />
            <stop offset="100%" :stop-color="luxuryIcon.gradient[2]" />
          </linearGradient>
        </defs>
        <path :d="luxuryIcon.path" :fill="`url(#${gradId})`" />
        <path v-if="luxuryIcon.accent" :d="luxuryIcon.accent" :fill="luxuryIcon.gradient[0]" class="membership-luxury-accent" />
      </svg>
    </span>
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
.membership-luxury-wrap { display: inline-flex; align-items: center; justify-content: center; padding: 0; border: 0; border-radius: 0; background: transparent; box-sizing: content-box; }
.membership-luxury-svg { width: 100%; height: 100%; overflow: visible; }
.membership-motion-gold { animation: mb-gold-luster 3.2s ease-in-out infinite; }
.membership-motion-ember { animation: mb-ember-pulse 2.6s ease-in-out infinite; }
.membership-motion-aura { animation: mb-aura-float 3.4s ease-in-out infinite; }
.membership-motion-prism { animation: mb-prism-glint 2.9s ease-in-out infinite; }
.membership-motion-gleam { animation: mb-blade-gleam 3.1s ease-in-out infinite; }
.membership-luxury-accent { transform-origin: center; animation: mb-sparkle 2.4s ease-in-out infinite; }
@keyframes mb-gold-luster {
  0%, 100% { transform: translateY(0) scale(1); filter: drop-shadow(0 0 1.5px var(--mb-glow)) brightness(1); }
  50% { transform: translateY(-1px) scale(1.06); filter: drop-shadow(0 0 5px var(--mb-glow)) brightness(1.18); }
}
@keyframes mb-ember-pulse {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 1.5px var(--mb-glow)) saturate(1); }
  50% { transform: scale(1.08); filter: drop-shadow(0 0 6px var(--mb-glow)) saturate(1.25) brightness(1.12); }
}
@keyframes mb-aura-float {
  0%, 100% { transform: translateY(0) rotate(0deg); filter: drop-shadow(0 0 1.5px var(--mb-glow)); }
  50% { transform: translateY(-1.2px) rotate(3deg); filter: drop-shadow(0 0 6px var(--mb-glow)) brightness(1.14); }
}
@keyframes mb-prism-glint {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 1.5px var(--mb-glow)) brightness(1); }
  35% { transform: scale(1.07); filter: drop-shadow(0 0 5.5px var(--mb-glow)) brightness(1.24); }
  65% { transform: scale(0.99); filter: drop-shadow(0 0 2.5px var(--mb-glow)) brightness(1.05); }
}
@keyframes mb-blade-gleam {
  0%, 100% { transform: scale(1); filter: drop-shadow(0 0 1.5px var(--mb-glow)) contrast(1); }
  50% { transform: scale(1.05); filter: drop-shadow(0 0 4.5px var(--mb-glow)) brightness(1.16) contrast(1.08); }
}
@keyframes mb-sparkle {
  0%, 100% { opacity: 0.72; transform: scale(0.92); }
  50% { opacity: 1; transform: scale(1.1); }
}
@media (prefers-reduced-motion: reduce) {
  .membership-luxury-wrap, .membership-luxury-accent { animation: none; }
}
</style>
