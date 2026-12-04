<script setup>
import { computed } from 'vue'
const props = defineProps({ type: { type: String, default: 'list' }, label: {type: String, default: '正在加载'} })
const kind = computed(() => ({stat:'dashboard',table:'list'}[props.type] || props.type))
</script>

<template>
  <section class="h5-page-skeleton" :data-type="type" role="status" aria-live="polite" aria-atomic="true">
    <span class="sk-announcement">{{ label }}</span>
    <template v-if="kind === 'dashboard'">
      <div v-for="(cols, index) in [3, 4, 4, 3]" :key="index" class="h5-sk-card" aria-hidden="true">
        <i class="sk-title" /><i v-if="index === 1" class="sk-amount" />
        <div class="sk-metrics" :style="{ gridTemplateColumns: 'repeat(' + cols + ', 1fr)' }">
          <div v-for="n in cols" :key="n" class="sk-lines"><i class="sk-short" /><i /></div>
        </div>
      </div>
    </template>
    <div v-else-if="kind === 'grid'" class="h5-sk-card sk-metrics sk-summary" aria-hidden="true">
      <div v-for="n in 6" :key="n" class="sk-tile"><i /><i class="sk-short" /></div>
    </div>
    <div v-else-if="kind === 'chat'" class="h5-sk-card sk-chat" aria-hidden="true"><i v-for="n in 8" :key="n" /><i class="sk-chat-input" /></div>
    <template v-else-if="type === 'detail' || type === 'form'">
      <div v-for="n in 3" :key="n" class="h5-sk-card" aria-hidden="true">
        <i class="sk-title" />
        <div v-for="row in 3" :key="row" class="sk-field"><i /><i :class="{ 'sk-input': type === 'form' }" /></div>
      </div>
      <i class="sk-search" aria-hidden="true" />
    </template>
    <template v-else>
      <i class="sk-search" aria-hidden="true" />
      <div class="sk-chips" aria-hidden="true"><i v-for="n in 4" :key="n" /></div>
      <div v-for="row in 6" :key="row" class="h5-sk-card sk-record" aria-hidden="true">
        <i class="sk-thumb" /><div class="sk-lines"><i /><i class="sk-short" /></div><i class="sk-status" />
        <i class="sk-record-line" />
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
.sk-chat i:nth-child(even):not(.sk-chat-input) { justify-self: end; width: 44%; }
.sk-chat i.sk-chat-input { width:100%; height:44px; margin-top:6px; }
.sk-chips { display:flex; gap:8px; }
.sk-chips i { width:46px; height:23px; border-radius:20px; }
.sk-record-line { grid-column:1/-1; width:88%; }
.sk-tile { display:grid; gap:10px; }
.sk-tile i:first-child { height:auto; aspect-ratio:4/3; }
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
    opacity: .52; animation: h5-shimmer 2s ease-in-out infinite;
  }
}
@keyframes h5-shimmer { from { transform: translateX(-100%); } to { transform: translateX(100%); } }
</style>
