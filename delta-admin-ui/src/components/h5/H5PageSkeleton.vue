<script setup>
defineProps({ type: { type: String, default: 'list' } })
</script>

<template>
  <section class="h5-page-skeleton" :data-type="type" role="status" aria-live="polite" aria-atomic="true">
    <span class="sk-announcement">正在加载</span>
    <template v-if="type === 'dashboard'">
      <div v-for="(cols, index) in [3, 4, 4]" :key="index" class="h5-sk-card" aria-hidden="true">
        <i class="sk-title" /><i v-if="index === 1" class="sk-amount" />
        <div class="sk-metrics" :style="{ gridTemplateColumns: 'repeat(' + cols + ', 1fr)' }">
          <div v-for="n in cols" :key="n" class="sk-lines"><i class="sk-short" /><i /></div>
        </div>
      </div>
    </template>
    <div v-else-if="type === 'stat'" class="h5-sk-card sk-metrics sk-summary" aria-hidden="true">
      <div v-for="n in 3" :key="n" class="sk-lines"><i class="sk-short" /><i class="sk-title" /></div>
    </div>
    <div v-else-if="type === 'chat'" class="h5-sk-card sk-chat" aria-hidden="true"><i /><i /><i /></div>
    <template v-else-if="type === 'detail' || type === 'form'">
      <div v-for="n in 2" :key="n" class="h5-sk-card" aria-hidden="true">
        <i class="sk-title" />
        <div v-for="row in 3" :key="row" class="sk-field"><i /><i :class="{ 'sk-input': type === 'form' }" /></div>
      </div>
    </template>
    <template v-else>
      <i class="sk-search" aria-hidden="true" />
      <div class="h5-sk-card" aria-hidden="true">
        <div v-for="row in 3" :key="row" class="sk-record">
          <i class="sk-thumb" /><div class="sk-lines"><i /><i class="sk-short" /></div><i class="sk-status" />
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.sk-announcement { position:absolute; width:1px; height:1px; overflow:hidden; clip-path:inset(50%); white-space:nowrap; }
.h5-page-skeleton, .h5-sk-card, .sk-lines { display: grid; gap: 12px; min-width: 0; }
.h5-sk-card { padding: 16px; border-radius: var(--h5-radius); background: var(--h5-surface); }
i { display: block; height: 12px; border-radius: 5px; background: var(--h5-skeleton); }
.sk-title { width: 32%; height: 17px; }
.sk-amount { width: 44%; height: 30px; }
.sk-short { width: 62%; }
.sk-metrics { display: grid; gap: 14px; padding-block: 10px; }
.sk-summary { grid-template-columns: repeat(3, minmax(0, 1fr)); padding: 16px; }
.sk-chat i { width: 58%; height: 32px; border-radius: 12px; }
.sk-chat i:nth-child(2) { justify-self: end; width: 44%; }
.sk-metrics .sk-short { height: 20px; }
.sk-search { height: 44px; border-radius: var(--h5-control-radius); }
.sk-field, .sk-record { display: grid; align-items: center; gap: 16px; padding-block: 6px; }
.sk-field { grid-template-columns: 28% 1fr; }
.sk-input { height: 38px; }
.sk-record { grid-template-columns: 42px minmax(0, 1fr) 14%; min-height: 64px; }
.sk-record + .sk-record { border-top: 1px solid var(--h5-line); }
.sk-thumb { height: 42px; border-radius: 10px; }
.sk-status { height: 18px; }
@media (prefers-reduced-motion: no-preference) {
  .h5-sk-card, .sk-search { position: relative; overflow: hidden; }
  .h5-sk-card::after, .sk-search::after {
    content: ""; position: absolute; inset: 0; pointer-events: none;
    background: linear-gradient(100deg, transparent 30%, var(--h5-highlight) 50%, transparent 70%);
    opacity: .52; animation: h5-shimmer 1600ms ease-in-out 3;
  }
}
@keyframes h5-shimmer { from { transform: translateX(-100%); } to { transform: translateX(100%); } }
</style>
