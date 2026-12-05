import { onBeforeUnmount, onMounted } from 'vue'

export type PullRefreshHandler = () => unknown | Promise<unknown>

const stack: PullRefreshHandler[] = []

export function currentPullRefresh(): PullRefreshHandler | undefined {
  return stack[stack.length - 1]
}

export function usePullRefresh(refresh: PullRefreshHandler): void {
  onMounted(() => {
    stack.push(refresh)
  })
  onBeforeUnmount(() => {
    const idx = stack.lastIndexOf(refresh)
    if (idx >= 0) stack.splice(idx, 1)
  })
}
