import { computed, nextTick, ref, watch } from 'vue'
import { createLayoutMorph } from '../../../contracts/grid-list-morph'

export function useGridListView(initial = 'grid') {
  const container = ref(null)
  const mode = ref(initial)
  let morph
  watch(container, (element, _, cleanup) => {
    if (!element || typeof IntersectionObserver === 'undefined') return
    const controller = createLayoutMorph(element)
    morph = controller
    cleanup(() => { controller.dispose(); morph = undefined })
  }, { flush: 'post' })

  const view = computed({
    get: () => mode.value,
    set(next) {
      if (next === mode.value) return
      const apply = async () => { mode.value = next; await nextTick() }
      if (morph) void morph.switchTo(next, apply)
      else void apply()
    },
  })
  return { container, view }
}
