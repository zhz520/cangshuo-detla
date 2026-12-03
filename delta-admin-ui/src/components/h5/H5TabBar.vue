<script setup>
import { computed } from 'vue'
import H5Icon from './H5Icon.vue'

const props = defineProps({ items: { type: Array, required: true }, active: { type: String, required: true } })
defineEmits(['select'])
const index = computed(() => props.items.findIndex(item => item.key === props.active))
function badgeLabel(item) {
  if (item.badgeState === 'loading') return item.label + '，计数同步中'
  if (item.badgeState === 'error') return item.label + '，计数暂不可用'
  return item.badge > 0 ? item.label + '，' + item.badge + '项提醒' : item.label
}
</script>

<template>
  <nav v-if="items.length" class="h5-bottom-nav" aria-label="H5 快捷导航"
    :style="{ '--tab-count': items.length, '--tab-index': Math.max(0, index) }">
    <span class="h5-marker-track" aria-hidden="true" :hidden="index < 0">
      <span class="h5-tab-marker"><i :key="active" /></span>
    </span>
    <button v-for="item in items" :key="item.key" type="button" :class="{ active: item.key === active }"
      :aria-current="item.key === active ? 'page' : undefined"
      :aria-busy="item.badgeState === 'loading' || undefined" :aria-label="badgeLabel(item)"
      @click="$emit('select', item.key)">
      <span class="h5-tab-icon">
        <H5Icon :name="item.icon" :active="item.key === active" animated />
      </span>
      <span class="h5-tab-label">{{ item.label }}</span>
      <span v-if="item.badge > 0" class="nav-unread" aria-hidden="true">{{ item.badge > 99 ? '99+' : item.badge }}</span>
    </button>
  </nav>
</template>

<style scoped>
.h5-bottom-nav {
  position: fixed; z-index: 80; inset: auto 0 0; margin-inline: auto; box-sizing: border-box;
  display: flex; width: min(100%, 720px); min-height: calc(62px + var(--app-safe-bottom, env(safe-area-inset-bottom, 0px)));
  padding: 4px max(8px, env(safe-area-inset-right)) calc(4px + var(--app-safe-bottom, env(safe-area-inset-bottom, 0px))) max(8px, env(safe-area-inset-left));
  background: var(--h5-surface); border-top: 1px solid var(--h5-line);
}
.h5-marker-track {
  position: absolute; inset: 4px max(8px, env(safe-area-inset-right)) calc(4px + var(--app-safe-bottom, env(safe-area-inset-bottom, 0px))) max(8px, env(safe-area-inset-left));
  pointer-events: none;
}
.h5-tab-marker {
  display: grid; place-items: center; width: calc(100% / var(--tab-count)); height: 100%;
  transform: translateX(calc(var(--tab-index) * 100%));
}
.h5-tab-marker i { width: min(76%, 54px); height: 30px; align-self: start; margin-top: 1px; border-radius: 99px; background: var(--h5-blue-soft); }
.h5-bottom-nav button {
  position: relative; flex: 1 1 0; min-width: 0; min-height: 48px; display: grid; justify-items: center; align-content: center; gap: 3px;
  border: 0; border-radius: 8px; padding: 0; background: transparent; color: var(--h5-muted);
  font: inherit; cursor: pointer; touch-action: manipulation; -webkit-tap-highlight-color: transparent;
}
.h5-bottom-nav button.active { color: var(--h5-blue); font-weight: 700; }
.h5-bottom-nav button:focus-visible { outline: 2px solid var(--h5-blue); outline-offset: -2px; }
.h5-tab-icon { position: relative; display: grid; place-items: center; width: 26px; height: 26px; }
.h5-tab-label { max-width: 100%; font-size: .75rem; line-height: 1.25; text-align: center; overflow-wrap: anywhere; }
.nav-unread {
  position: absolute; top: calc(50% - 25px); left: calc(50% + 6px); padding: 1px 4px; color: var(--h5-on-badge); background: var(--h5-badge);
  border: 1px solid var(--h5-surface); border-radius: 99px; font-size: 10px; line-height: 1.25; font-weight: 700;
}
@media (prefers-reduced-motion: no-preference) {
  .h5-tab-marker { transition: transform 320ms var(--h5-ease); }
  .h5-tab-marker i { animation: h5-tab-stretch 320ms ease-out; }
  .h5-tab-icon { transition: transform 100ms ease; }
  button:active .h5-tab-icon { transform: scale(.96); }
}
@keyframes h5-tab-stretch {
  0%, 100% { transform: none; }
  35% { transform: scale(1.09, .95); }
  72% { transform: scale(.98, 1.02); }
}
</style>
