<template>
  <div class="read-skeleton" :data-shape="shape" role="status" :aria-label="label">
    <span class="sr-only">{{ label }}</span>
    <div class="read-skeleton__parts" aria-hidden="true">
      <template v-if="kind === 'dashboard'">
        <div class="sk-kpis"><div v-for="n in 4" :key="n" class="sk-card"><i /><i class="sk-number" /><i class="sk-short" /></div></div>
        <div class="sk-columns">
          <div class="sk-card"><i class="sk-title" /><div class="sk-plot"><i v-for="n in 9" :key="n" /></div></div>
          <div class="sk-card"><i class="sk-title" /><div v-for="n in 5" :key="n" class="sk-rank"><i /><i /></div></div>
        </div>
        <div class="sk-card sk-tail"><i class="sk-title" /><i /><i /></div>
      </template>
      <template v-else-if="kind === 'grid'">
        <div class="sk-toolbar"><i /><i /><i /></div>
        <div class="sk-card sk-overview"><i /><i /><i /></div>
        <div class="sk-grid"><div v-for="n in 8" :key="n" class="sk-card"><i class="sk-thumb" /><i /><i class="sk-short" /></div></div>
      </template>
      <template v-else-if="kind === 'detail'">
        <div v-for="n in 3" :key="n" class="sk-card"><i class="sk-title" />
          <div class="sk-fields"><div v-for="field in 4" :key="field"><i /><i /></div></div>
        </div>
        <div class="sk-actions"><i /><i /></div>
      </template>
      <div v-else-if="kind === 'chat'" class="sk-chat">
        <div class="sk-card sk-conversations"><i class="sk-title" /><div v-for="n in 6" :key="n"><i /><i /></div></div>
        <div class="sk-card sk-thread"><i class="sk-title" /><i v-for="n in 6" :key="n" class="sk-bubble" /><i class="sk-composer" /></div>
      </div>
      <template v-else>
        <div class="sk-toolbar"><i /><i /><i /></div>
        <div class="sk-table sk-card">
          <div class="sk-table-row sk-table-head"><i v-for="n in 5" :key="n" /></div>
          <div v-for="n in 8" :key="n" class="sk-table-row"><i v-for="c in 5" :key="c" /></div>
        </div>
        <div class="sk-page"><i v-for="n in 5" :key="n" /></div>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
const props = defineProps({
  shape: { type: String, default: 'list' },
  label: { type: String, default: '正在加载' }
})
const kind = computed(() => ({ stat: 'dashboard', form: 'detail', table: 'list' }[props.shape] || props.shape))
</script>

<style scoped>
.read-skeleton { min-width:0; padding:8px 0; pointer-events:none; --sk-fill:var(--app-border); --sk-card:var(--app-surface-soft); }
.read-skeleton__parts,.sk-card { display:grid; gap:14px; min-width:0; }
.sk-card { padding:clamp(10px,2vw,20px); background:var(--sk-card); border:1px solid var(--app-border); border-radius:12px; }
i { display:block; width:100%; height:12px; min-width:0; border-radius:6px; background:var(--sk-fill); }
.sk-title { width:min(44%,180px); height:17px; }
.sk-short { width:52%; }
.sk-number { height:30px; width:78%; }
.sk-kpis,.sk-columns,.sk-grid,.sk-fields,.sk-chat { display:grid; gap:14px; min-width:0; }
.sk-kpis,.sk-grid { grid-template-columns:repeat(4,minmax(0,1fr)); }
.sk-kpis .sk-card { min-height:92px; }
.sk-columns { grid-template-columns:minmax(0,1.5fr) minmax(0,1fr); }
.sk-tail { min-height:104px; }
.sk-tail i:not(:first-child) { width:82%; }
.sk-plot { display:grid; align-items:end; grid-template-columns:repeat(9,minmax(0,1fr)); gap:4%; height:188px; border-bottom:1px solid var(--app-border); }
.sk-plot i { height:44%; border-radius:5px 5px 0 0; }
.sk-plot i:nth-child(3n) { height:76%; }
.sk-plot i:nth-child(4n) { height:60%; }
.sk-rank { display:grid; grid-template-columns:minmax(0,1fr) 18%; gap:12px; }
.sk-toolbar,.sk-page,.sk-actions,.sk-overview { display:flex; align-items:center; gap:10px; flex-wrap:wrap; }
.sk-toolbar i { width:min(25%,134px); height:34px; }
.sk-toolbar i:first-child { width:min(42%,240px); }
.sk-table { padding:0; gap:0; }
.sk-table-row { display:grid; grid-template-columns:1.4fr 1.2fr 1fr .8fr .6fr; gap:clamp(6px,2vw,22px); padding:14px clamp(8px,2vw,18px); border-top:1px solid var(--app-border); }
.sk-table-head { border-top:0; }
.sk-table-head i { height:15px; width:70%; }
.sk-table-row:nth-child(even) i:nth-child(odd) { width:72%; }
.sk-page,.sk-actions { justify-content:flex-end; padding-top:2px; }
.sk-page i { width:26px; height:26px; }
.sk-actions i { width:82px; height:36px; }
.sk-overview i { width:24%; }
.sk-thumb { height:auto; aspect-ratio:4/3; }
.sk-fields { grid-template-columns:repeat(2,minmax(0,1fr)); }
.sk-fields div { display:grid; gap:8px; }
.sk-fields i:first-child { width:46%; }
.sk-fields i:last-child { height:34px; }
.sk-chat { grid-template-columns:minmax(0,1fr) minmax(0,2.2fr); }
.sk-conversations { align-content:start; }
.sk-conversations div { display:grid; align-items:center; grid-template-columns:32px minmax(0, 1fr); gap:10px; min-height:42px; }
.sk-conversations div i:first-child { height:32px; border-radius:50%; }
.sk-bubble { height:37px; width:68%; border-radius:12px; }
.sk-bubble:nth-of-type(odd) { justify-self:end; width:52%; }
.sk-composer { height:53px; margin-top:7px; }
@media(max-width:670px) {
  .sk-kpis,.sk-grid { grid-template-columns:repeat(2,minmax(0,1fr)); }
  .sk-columns { grid-template-columns:minmax(0,1fr); }
}
@media(prefers-reduced-motion:no-preference) {
  .read-skeleton__parts { position:relative; overflow:hidden; }
  .read-skeleton__parts::after { content:""; position:absolute; inset:0; background:linear-gradient(105deg,transparent 35%,var(--app-surface,#fff) 51%,transparent 68%); opacity:.38; animation:read-shimmer 2s ease-in-out infinite; }
  @keyframes read-shimmer { from { transform:translateX(-100%); } to { transform:translateX(100%); } }
}
</style>
