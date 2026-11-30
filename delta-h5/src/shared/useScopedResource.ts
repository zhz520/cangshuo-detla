import { onScopeDispose, ref, shallowRef, watch, type WatchSource } from 'vue'

/** Private data belongs to the active route/credential pair, never to the public cache. */
export function useScopedResource<T>(scope: WatchSource<string>, read: (signal: AbortSignal) => Promise<T>, takeReady?:()=>T|undefined) {
  const data = shallowRef<T>(), pending = ref(false), error = ref('')
  let job: AbortController | undefined
  let enabled = false
  async function reload() {
    job?.abort()
    if (!enabled) return
    const { signal } = job = new AbortController()
    pending.value = true; error.value = ''
    try {
      const prepared = takeReady?.()
      const value = prepared === undefined ? await read(signal) : prepared
      if (!signal.aborted) data.value = value
    } catch (err) {
      if (!signal.aborted) {
        data.value = undefined
        error.value = err instanceof Error ? err.message : '读取失败'
      }
    } finally { if (!signal.aborted) pending.value = false }
  }
  watch(scope, value => {
    job?.abort(); enabled = !!value
    data.value = undefined; pending.value = false; error.value = ''
    if (enabled) void reload()
  }, { immediate:true, flush:'sync' })
  onScopeDispose(() => job?.abort())
  return { data, pending, error, reload }
}
