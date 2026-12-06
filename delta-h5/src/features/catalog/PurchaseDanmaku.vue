<script setup lang="ts">
import { computed, onMounted, onScopeDispose, ref, watch } from 'vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import UiIcon from '../../shared/UiIcon.vue'
import { publicPurchases, purchaseLabel, type PurchaseFeed } from './purchaseFeed'

const props = defineProps<{feed?: PurchaseFeed | null; inline?: boolean}>()
const rows = computed(() => publicPurchases(props.feed))
const turn = ref(0), dismissed = ref(false), hidden = ref(true)
const item = computed(() => rows.value[turn.value % rows.value.length])
const now = ref(Date.now())
const label = computed(() => item.value ? purchaseLabel(item.value, now.value) : '')
// Update at minute boundaries even if keyboard focus holds the same capsule.
watch([hidden, dismissed, item], ([off, closed, row], _, clean) => {
  if (off || closed || !row) return
  let clock: ReturnType<typeof setTimeout>
  function update() {
    now.value = Date.now()
    clock = setTimeout(update, 60_000 - now.value % 60_000)
  }
  update()
  clean(() => clearTimeout(clock))
})
// An identical refreshed snapshot must not interrupt a focused or moving pill.
function syncVisibility() { hidden.value = document.hidden }
onMounted(() => {
  syncVisibility()
  document.addEventListener('visibilitychange', syncVisibility)
})
onScopeDispose(() => {
  if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', syncVisibility)
})
// One independent lane: launch only after the preceding capsule leaves. CSS's
// animation clock also pauses mid-flight when hidden, hovered or keyboard-focused.
function finish(event: AnimationEvent) {
  if (!hidden.value && event.target === event.currentTarget) turn.value++
}
</script>

<template>
  <Transition name="danmaku-collapse">
    <aside v-if="item && !dismissed" class="purchase-danmaku" :class="{inline}" :data-paused="hidden" aria-label="最近购买动态">
      <div class="flight-lane">
        <RouterLink :key="turn" class="purchase-capsule" :to="{name:'product',params:{id:String(item.productId)}}"
          :aria-label="label" @animationend="finish">
          <AvatarImage class="buyer-avatar" :src="item.avatar" alt="" />
          <span class="purchase-label">{{ label }}</span>
        </RouterLink>
      </div>
      <button type="button" class="dismiss" aria-label="关闭购买动态" @click="dismissed=true">
        <UiIcon name="ui-close" :size="14"/>
      </button>
    </aside>
  </Transition>
</template>

<style scoped>
.purchase-danmaku {
  position:absolute; z-index:2; inset:var(--ui-space-1) var(--ui-space-1) auto;
  display:grid; grid-template-columns:minmax(0,1fr) var(--ui-touch); align-items:center;
  pointer-events:none; color:var(--text);
}
.purchase-danmaku.inline { position:relative; inset:auto; }
.flight-lane { container-type:inline-size; position:relative; height:var(--ui-touch); overflow:hidden; }
.purchase-capsule,.dismiss { pointer-events:auto; touch-action:manipulation; }
.purchase-capsule {
  display:flex; align-items:center; width:max-content; max-width:100%; height:var(--ui-touch);
  padding:0 var(--ui-space-3) 0 var(--ui-space-1); gap:var(--ui-space-1); isolation:isolate;
  font-size:var(--ui-font-caption); line-height:1.25; font-weight:600;
  animation:purchase-flight 9s linear both;
}
.purchase-capsule::before,.dismiss::before {
  content:''; position:absolute; z-index:-1; inset:5px 0; border-radius:var(--ui-radius-pill);
  background:var(--surface); background:color-mix(in srgb,var(--surface) 88%,transparent);
  border:1px solid color-mix(in srgb,var(--line) 80%,transparent); backdrop-filter:blur(7px);
}
.buyer-avatar { width:24px; height:24px; border-radius:50%; flex:none; }
.purchase-label { min-width:0; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.dismiss { position:relative; isolation:isolate; width:var(--ui-touch); height:var(--ui-touch); display:grid;
  place-items:center; border:0; padding:0; background:transparent; color:inherit; }
.dismiss::before { inset:8px; }
.purchase-capsule:focus-visible,.dismiss:focus-visible { outline:2px solid var(--focus); outline-offset:-3px; border-radius:var(--ui-radius-pill); }
.purchase-capsule:focus-visible { transform:none !important; opacity:1 !important; }
.purchase-danmaku[data-paused=true] .purchase-capsule,.purchase-danmaku:focus-within .purchase-capsule { animation-play-state:paused; }
@media (hover:hover) { .purchase-capsule:hover { animation-play-state:paused; } }
@keyframes purchase-flight { from { transform:translateX(100cqi); } to { transform:translateX(-100%); } }
.danmaku-collapse-leave-active { transition: opacity .22s ease, max-height .24s cubic-bezier(.22,1,.36,1), margin .24s ease; overflow: hidden; max-height: 52px; }
.danmaku-collapse-leave-to { opacity: 0; max-height: 0; margin: 0; }
@media (prefers-reduced-motion:reduce) { .purchase-capsule { animation:purchase-fade 6s ease both; } }
@keyframes purchase-fade { 0%,100% { opacity:0; } 4%,96% { opacity:1; } }
</style>
