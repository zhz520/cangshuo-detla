import { shallowRef, type Component } from 'vue'

/** Load an overlay only when an interaction requires it. A failed import is retryable. */
export function lazyPanel<T extends Component>(resolve:()=>Promise<{ default:T }>) {
  const view = shallowRef<T>()
  let request:Promise<T>|undefined
  function load(): Promise<T> {
    if (view.value) return Promise.resolve(view.value)
    return request ??= resolve().then(module => (view.value=module.default)).finally(()=>{request=undefined})
  }
  return { view, load }
}
