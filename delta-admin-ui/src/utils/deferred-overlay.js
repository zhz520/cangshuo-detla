import { computed, defineAsyncComponent, defineComponent, h } from 'vue'

// A closed account/workbench overlay has no startup work. Keep its instance
// after the first open so close transitions and subsequent v-models still run.
export function deferredOverlay(load) {
  const Overlay = defineAsyncComponent(load)
  return defineComponent({
    inheritAttrs: false,
    props: { modelValue: Boolean },
    setup(props, { attrs, slots }) {
      const mounted = computed(wasOpen => wasOpen || props.modelValue)
      return () => mounted.value ? h(Overlay, { ...attrs, modelValue: props.modelValue }, slots) : null
    }
  })
}

export const DeferredDrawer = deferredOverlay(() => import('./element-drawer'))
