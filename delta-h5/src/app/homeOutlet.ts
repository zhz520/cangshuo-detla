import { defineComponent, h, onScopeDispose, ref, shallowRef } from 'vue'
import { START_LOCATION, type NavigationGuard } from 'vue-router'

import { availableHome, loadHomeView } from './homeViewCode'

export const enterHome: NavigationGuard = (_to, from) => {
  if (availableHome()) return
  if (from === START_LOCATION) {
    // The real router can commit the first URL, install its live links and mount
    // the gate without waiting for the storefront implementation and its CSS.
    void loadHomeView().catch(() => {}) // displayed by the admitted outlet
    return
  }
  // A failed subsequent navigation must not replace the working current page.
  return loadHomeView().then(() => {})
}

export const homeOutlet = defineComponent({
  name: 'HomeOutlet',
  setup() {
    const view = shallowRef(availableHome()), failed = ref(false)
    let current = true
    onScopeDispose(() => { current = false })
    if (!view.value) void loadHomeView().then(
      component => { if (current) view.value = component },
      () => { if (current) failed.value = true },
    )
    return () => view.value ? h(view.value) : failed.value
      ? h('section', { class: 'card stack', role: 'alert' }, [
          h('h2', '页面未能打开'), h('p', '检查网络后重新打开本页，或使用底栏切换。'),
          h('button', { type: 'button', class: 'button primary', onClick: () => location.reload() }, '重新打开'),
        ])
      : h('div', { role: 'status', 'aria-label': '正在加载首页', 'aria-busy': 'true' }, [
          h('delta-skeleton', { path: '/', scope: 'page', 'aria-hidden': 'true' }),
        ])
  },
})
