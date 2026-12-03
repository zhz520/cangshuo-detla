<script>
// This trusted local sprite is the single artwork source. Inline its geometry:
// CSS cannot address individual paths inside an external <use> shadow tree.
import artwork from '../../assets/h5-v4/icons.svg?raw'
let glyphs
function drawing(name) {
  if (!glyphs) {
    const xml = new DOMParser().parseFromString(artwork, 'image/svg+xml')
    glyphs = new Map([...xml.querySelectorAll('symbol')].map(symbol => [symbol.id,
      [...symbol.children].map(shape => ({ tag: shape.localName,
        attrs: Object.fromEntries([...shape.attributes].map(attr => [attr.name, attr.value])) }))]))
  }
  return glyphs.get(name)
}
</script>

<script setup>
import { computed, nextTick, onMounted, onBeforeUnmount, ref, watch } from 'vue'
const props = defineProps({
  name: { type: String, required: true },
  active: { type: Boolean, default: undefined }, animated: Boolean,
  size: { type: [Number, String], default: 24 }
})
const outline = computed(() => drawing(props.name))
const solid = computed(() => props.active && drawing(props.name + '-active'))
const icon = ref(null), run = ref(0), playing = ref(false)
let control
async function play() {
  if (!control || control.closest(':disabled,[aria-disabled="true"],[inert]') ||
      matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const ticket = ++run.value
  playing.value = true
  await nextTick()
  const animations = icon.value?.getAnimations({ subtree: true }) || []
  await Promise.allSettled(animations.map(animation => animation.finished))
  if (run.value === ticket) playing.value = false
}
function clicked(event) {
  if (event.button !== 0 || event.ctrlKey || event.metaKey || event.altKey || event.shiftKey || props.active === false) return
  play()
}
watch(() => [props.active, props.name], () => {
  ++run.value
  playing.value = false
  if (props.active) play()
})
onMounted(() => {
  const owner = icon.value.closest('button,a[href],summary,[role="button"],[role="tab"],[role="menuitem"],[role="switch"]')
  // The representative glyph draws once per activation. Trailing chevrons,
  // duplicate glyphs and illustrations with no owning action stay static.
  if (owner && owner.querySelector('.h5-icon') === icon.value) {
    control = owner
    control.addEventListener('click', clicked)
  }
})
onBeforeUnmount(() => { ++run.value; control?.removeEventListener('click', clicked) })
</script>

<template>
  <svg ref="icon" class="h5-icon" :class="{ 'is-playing': playing, 'is-solid': solid }" :data-icon="name"
    aria-hidden="true" focusable="false" :width="size" :height="size" viewBox="0 0 24 24" fill="none"
    stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round">
    <g :key="run" class="h5-icon-outline">
      <component v-for="(shape, i) in outline" :key="i" :is="shape.tag" v-bind="shape.attrs"
        pathLength="1" :style="{ '--part': i }" />
    </g>
    <g v-if="solid" :key="'solid-' + run" class="h5-icon-solid">
      <component v-for="(shape, i) in solid" :is="shape.tag" :key="i" v-bind="shape.attrs" />
    </g>
  </svg>
</template>

<style scoped>
.h5-icon { display: inline-block; flex: none; vertical-align: middle; overflow: visible; pointer-events: none; }
.is-solid .h5-icon-outline { opacity: 0; }
@media (prefers-reduced-motion: no-preference) {
  .is-playing .h5-icon-outline > * {
    --delay: calc(var(--part) * 70ms);
    animation: h5-trace calc(640ms - var(--delay)) cubic-bezier(.38,.05,.24,1) var(--delay) backwards;
  }
  .is-playing .h5-icon-outline > :first-child { animation-duration: 540ms; }
  [data-icon="user"].is-playing .h5-icon-outline > :nth-child(2),
  [data-icon="home"].is-playing .h5-icon-outline > :nth-child(2) { --delay: 130ms; }
  .is-playing .h5-icon-outline > [fill="currentColor"] { animation-name: h5-light; }
  .is-playing.is-solid .h5-icon-outline { animation: h5-ink-out 640ms cubic-bezier(.38,.05,.24,1); }
  .is-playing .h5-icon-solid { transform-origin: center; animation: h5-ink-in 640ms cubic-bezier(.38,.05,.24,1); }
  [data-icon="box"].is-playing .h5-icon-outline > :last-child,
  [data-icon="wallet"].is-playing .h5-icon-outline > :nth-child(2) { animation-name: h5-lift; }
  [data-icon="settings"].is-playing .h5-icon-outline > path,
  [data-icon="bell"].is-playing .h5-icon-outline > path { transform-origin: 12px 8px; animation-name: h5-tilt; }
}
@keyframes h5-trace { from { stroke-dasharray: 1 1; stroke-dashoffset: 1; } to { stroke-dasharray: 1 1; stroke-dashoffset: 0; } }
@keyframes h5-light { from { opacity: .2; } }
@keyframes h5-ink-out { 0%, 78% { opacity: 1; } to { opacity: 0; } }
@keyframes h5-ink-in { 0%, 66% { opacity: 0; transform: scale(.94); } 92% { opacity: 1; transform: scale(1.04); } to { transform: none; } }
@keyframes h5-lift { 45% { transform: translateY(-1.5px); } }
@keyframes h5-tilt { 32% { transform: rotate(-12deg); } 70% { transform: rotate(5deg); } }
</style>
