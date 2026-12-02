<template>
  <div class="read-skeleton" :data-shape="shape" role="status" :aria-label="label">
    <span class="sr-only">{{ label }}</span>
    <div aria-hidden="true" class="read-skeleton__parts"><i v-for="n in 3" :key="n" /></div>
  </div>
</template>

<script setup>
defineProps({
  shape: { type: String, default: 'list' },
  label: { type: String, default: '正在加载' }
})
</script>

<style scoped>
.read-skeleton { min-width: 0; padding: 12px 0; pointer-events: none; }
.read-skeleton__parts { display: grid; gap: 9px; }
i { display: block; height: .8rem; border-radius: .4rem; background: var(--app-border); }
i:nth-child(1) { width: 68%; }
i:nth-child(2) { width: 86%; }
i:nth-child(3) { width: 54%; }
[data-shape="stat"] .read-skeleton__parts { grid-template-columns: repeat(3, minmax(0,1fr)); }
[data-shape="stat"] i { width: 100%; height: 4rem; }
[data-shape="detail"] i:first-child { height: 1.35rem; width: 40%; }
[data-shape="chat"] i { height: 2rem; width: 54%; border-radius: .75rem; }
[data-shape="chat"] i:nth-child(2) { justify-self: end; width: 40%; }
@media (prefers-reduced-motion: no-preference) {
  .read-skeleton__parts { animation: read-breathe var(--delta-motion-pulse) var(--delta-motion-ease) infinite alternate; }
  @keyframes read-breathe { to { opacity: .55; } }
}
</style>
