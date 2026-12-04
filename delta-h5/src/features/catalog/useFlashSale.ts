import { computed, onMounted, onScopeDispose, ref, watch } from 'vue'
import { useScopedResource } from '../../shared/useScopedResource'
import { getFlashSale, getHomeFlashSales } from './api'
import { flashWindowState, nextFlashBoundary } from './flashWindow'
import { saleRows } from './flashPresentation'

const REFRESH_MS = 30_000

// Flash windows are server-clock data, not entries in the shared public TTL cache.
function useFlashResource<T extends {serverNow?:number}>(
  scope:()=>string, read:(signal:AbortSignal)=>Promise<T>, next:(data:T,now:number)=>number|undefined,
  tickWhile?:(data:T,now:number)=>boolean
) {
  const mounted = ref(false), now = ref(0)
  const resource = useScopedResource(() => mounted.value ? scope() : '', read)
  let server = 0, anchor = 0
  let timer: ReturnType<typeof setTimeout>, tick: ReturnType<typeof setTimeout>
  const current = () => server + Math.max(0, performance.now() - anchor)
  // The display clock is local to this view; it does not perform network reads.
  function tickClock() {
    clearTimeout(tick)
    const data = resource.data.value
    if (!server || !mounted.value || !scope() || document.hidden || !data || !tickWhile) return
    now.value = current()
    if (tickWhile(data, now.value)) tick = setTimeout(tickClock, 1000 - (now.value % 1000))
  }
  function refresh() {
    clearTimeout(timer)
    tickClock()
    if (!mounted.value || !scope() || document.hidden) return
    if (server) now.value = current()
    if (!resource.pending.value) void resource.reload()
    schedule()
  }
  function schedule() {
    clearTimeout(timer)
    if (!mounted.value || !scope() || document.hidden) return
    const data = resource.data.value
    const boundary = server && data ? next(data,current()) : undefined
    if (resource.pending.value && boundary === undefined) return
    timer = setTimeout(refresh,boundary === undefined ? REFRESH_MS : Math.max(1,Math.min(REFRESH_MS,boundary-current())))
  }
  watch(resource.data,data=>{
    const sample = data?.serverNow
    // An in-flight response sampled before a boundary must not roll the clock back.
    server = typeof sample === 'number' && Number.isFinite(sample)
      ? Math.max(sample, server ? current() : 0) : 0
    anchor = performance.now()
    now.value = server
    tickClock()
  },{flush:'sync'})
  watch([resource.pending,resource.data],schedule,{flush:'post'})
  onMounted(()=>{
    mounted.value = true
    document.addEventListener('visibilitychange',refresh)
  })
  onScopeDispose(()=>{
    clearTimeout(timer)
    clearTimeout(tick)
    if (mounted.value) document.removeEventListener('visibilitychange',refresh)
  })
  return { ...resource, now }
}

export function useHomeFlashSales(enabled:()=>boolean) {
  const feed = useFlashResource(() => enabled() ? 'flash-home' : '', getHomeFlashSales,
    (data, now) => {
      const items = data.items ?? []
      const boundary = nextFlashBoundary(items,now)
      const awaitingPublication = items.some(item => !item.published && flashWindowState(item,now) === 'LIVE')
      return awaitingPublication ? Math.min(boundary ?? Infinity,now + 1_000) : boundary
    }, (data,now) => (data.items ?? []).some(item => item.endsAtMs > now))
  const items = computed(() => saleRows(feed.data.value?.items ?? [], feed.now.value))
  return { items, now:feed.now }
}

// 秒杀库存和领取状态按商品与当前凭据读取；指定活动不匹配时阻止继续购买，不回退为普通价。
export function useProductFlashSale(id:()=>string, token:()=>string, expected:()=>unknown = () => undefined) {
  const flash = useFlashResource(() => id() ? JSON.stringify([id(),token()]) : '',
    signal => getFlashSale(id(),signal,token()),
    (data,now) => typeof data.nextTransitionAt === 'number' && data.nextTransitionAt > now ? data.nextTransitionAt : undefined)
  const active = computed(() => {
    const data = flash.data.value
    return !!data?.active && typeof data.startsAtMs === 'number' && typeof data.endsAtMs === 'number'
      && data.startsAtMs <= flash.now.value && flash.now.value < data.endsAtMs
  })
  const blocked = computed(() => {
    const data = flash.data.value, wanted = expected()
    if (!data || (wanted !== undefined && (!active.value || wanted !== String(data.id)))) return true
    return active.value ? data.claimed === true || data.remainingStock === 0 : data.purchaseRestricted === true
  })
  return {...flash,active,blocked}
}
