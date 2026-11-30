import { onScopeDispose, ref, shallowRef, watch, type WatchSource } from 'vue'

const cache = new Map<string, { value: unknown; expires: number }>()
const active = new Map<string, Promise<unknown>>()
const TTL = 45000
const MAX_KEYS = 60

// Public reads only. Private or financial data cannot enter this cache.
export function usePublicResource<T>(key: WatchSource<string>, get: (key: string) => Promise<T>) {
  const data = shallowRef<T>()
  const pending = ref(false)
  const error = ref('')
  let generation = 0
  let current = ''
  async function load(id = current, refresh = false) {
    const captured = ++generation
    error.value = ''
    const hit = cache.get(id)
    if (!refresh && hit && hit.expires > Date.now()) {
      data.value = hit.value as T
      pending.value = false
      return
    }
    if (!refresh) data.value = undefined
    pending.value = true
    let job = active.get(id) as Promise<T> | undefined
    if (!job) {
      job = Promise.resolve().then(() => get(id)).then(value => {
        cache.delete(id)
        cache.set(id, { value, expires: Date.now() + TTL })
        if (cache.size > MAX_KEYS) cache.delete(cache.keys().next().value!)
        return value
      }).finally(() => active.delete(id))
      active.set(id, job)
    }
    try {
      const value = await job
      if (captured === generation) data.value = value
    } catch (e) {
      if (captured === generation) error.value = e instanceof Error ? e.message : '加载失败'
    } finally {
      if (captured === generation) pending.value = false
    }
  }
  // SSR renders only the gateway-provided bootstrap, never consults this browser cache.
  if(!import.meta.env.SSR)watch(key, value => { current = value; void load(value) }, { immediate: true })
  onScopeDispose(() => { generation++ })
  return { data, pending, error, refresh: () => load(current, true) }
}
