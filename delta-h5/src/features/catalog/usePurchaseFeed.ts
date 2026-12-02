import { onMounted, onScopeDispose, ref, watch } from 'vue'
import { request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import type { PurchaseFeed } from './purchaseFeed'

// A scoped snapshot rather than the shared TTL cache: turning the feature off
// or withdrawing consent must remove stale capsules while home stays open.
export function usePurchaseFeed(active: () => boolean) {
  const started = ref(false), visible = ref(false)
  const feed = useScopedResource(() => started.value && active() ? 'home-purchases' : '',
    signal => request<PurchaseFeed>('/app/display/purchase-feed',{signal}))
  watch(() => visible.value && active(), (on, _, clean) => {
    if (!on) return
    const timer = setInterval(() => { if (!feed.pending.value) void feed.reload() }, 45_000)
    clean(() => clearInterval(timer))
  })
  function sync() {
    visible.value = !document.hidden
    if (!visible.value) return
    if (!started.value) started.value = true
    else if (active()) void feed.reload()
  }
  onMounted(() => { sync(); document.addEventListener('visibilitychange', sync) })
  onScopeDispose(() => {
    if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', sync)
  })
  return feed
}
