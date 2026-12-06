import { onActivated, onBeforeUnmount, onDeactivated, onMounted } from 'vue'

export type PullRefreshHandler = () => unknown | Promise<unknown>

const stack: PullRefreshHandler[] = []

export function currentPullRefresh(): PullRefreshHandler | undefined {
  return stack[stack.length - 1]
}

export function usePullRefresh(refresh: PullRefreshHandler, fallback = false): void {
  const register = () => {
    if (stack.includes(refresh)) return
    if (fallback) stack.unshift(refresh)
    else stack.push(refresh)
  }
  const unregister = () => {
    const idx = stack.lastIndexOf(refresh)
    if (idx >= 0) stack.splice(idx, 1)
  }
  onMounted(register)
  onActivated(register)
  onDeactivated(unregister)
  onBeforeUnmount(unregister)
}
