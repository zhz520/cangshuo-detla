<script setup lang="ts">
import { computed, onBeforeUnmount, ref, useId, watch } from 'vue'
import {
  GOO_COLLAPSE_LEAD,
  GOO_COLLAPSE_TRAIL,
  GOO_COLOR_MATRIX,
  GOO_EASE_OUT,
  GOO_EXPAND_LEAD,
  GOO_EXPAND_TRAIL,
  GOO_FIELD_DELAY_MS,
  GOO_FIELD_IN_MS,
  GOO_FIELD_OUT_MS,
  gooLiquidStretch,
  sampleGooSpring,
} from '../../../contracts/gooey-search'
import UiIcon from './UiIcon.vue'

const props = withDefaults(defineProps<{
  modelValue: string
  placeholder?: string
  ariaLabel?: string
  inputAriaLabel?: string
  maxlength?: number
  className?: string
  showCancel?: boolean
  submitButton?: boolean
  tag?: 'form' | 'div'
  inputType?: 'search' | 'text'
}>(), {
  placeholder: '搜索',
  ariaLabel: '搜索',
  inputAriaLabel: '搜索',
  maxlength: 50,
  className: 'home-search',
  showCancel: false,
  submitButton: false,
  tag: 'form',
  inputType: 'search',
})

const emit = defineEmits<{
  (e: 'update:modelValue', v: string): void
  (e: 'submit'): void
  (e: 'focus'): void
  (e: 'cancel'): void
  (e: 'clear'): void
  (e: 'focusout', ev: FocusEvent): void
}>()

const uid = useId().replace(/[^a-zA-Z0-9_-]/g, '')
const filterId = `goo-${uid}`
const inputEl = ref<HTMLInputElement>()
const searchEl = ref<HTMLElement>()
const leadBlobEl = ref<HTMLElement>()
const trailBlobEl = ref<HTMLElement>()
const formEl = ref<HTMLFormElement>()
const expanded = ref(Boolean(props.modelValue || props.showCancel))
const focused = ref(false)
const running = new Set<Animation>()

const isOpen = computed(() => focused.value || props.showCancel || Boolean(props.modelValue))
const reduced = () => typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches

function track(anim: Animation | undefined) {
  if (!anim) return
  running.add(anim)
  anim.onfinish = anim.oncancel = () => running.delete(anim)
}

function playMorph(open: boolean) {
  if (reduced() || typeof Element.prototype.animate !== 'function') return
  for (const a of running) a.cancel()
  running.clear()

  const sCurve = sampleGooSpring(open ? GOO_EXPAND_LEAD : GOO_COLLAPSE_TRAIL, open ? 0 : 1, open ? 1 : 0, 0.56, 32)
  const tCurve = sampleGooSpring(open ? GOO_EXPAND_TRAIL : GOO_COLLAPSE_LEAD, open ? 0 : 1, open ? 1 : 0, 0.56, 32)

  if (leadBlobEl.value && trailBlobEl.value && formEl.value) {
    const w = formEl.value.offsetWidth || 300
    const h = formEl.value.offsetHeight || 44
    const leadFrames = sCurve.map((s, idx) => {
      const g = gooLiquidStretch(w, h, 8, s, tCurve[idx] ?? s)
      return { transform: `scaleX(${Math.max(0.25, g.searchRight / w).toFixed(3)}) scaleY(${Math.max(0.84, (h - g.thin) / h).toFixed(3)})` }
    })
    const trailFrames = tCurve.map((t, idx) => {
      const g = gooLiquidStretch(w, h, 8, sCurve[idx] ?? t, t)
      return { transform: `translate3d(${(g.beadX - w / 2).toFixed(1)}px,0,0) scale(${(0.3 + g.transit * 0.9).toFixed(3)})`, opacity: Number((0.45 * g.transit).toFixed(2)) }
    })
    track(leadBlobEl.value.animate(leadFrames, { duration: 540, easing: 'linear' }))
    track(trailBlobEl.value.animate(trailFrames, { duration: 540, easing: 'linear' }))
  }
  if (inputEl.value) {
    track(inputEl.value.animate(
      open ? [{ opacity: 0.35, transform: 'translateX(-6px)' }, { opacity: 1, transform: 'translateX(0)' }]
           : [{ opacity: 1 }, { opacity: 0.88 }],
      { duration: open ? GOO_FIELD_IN_MS : GOO_FIELD_OUT_MS, delay: open ? GOO_FIELD_DELAY_MS : 0, easing: GOO_EASE_OUT, fill: 'both' },
    ))
  }
}

watch(isOpen, (next, prev) => {
  expanded.value = next
  if (next !== prev) playMorph(next)
})

function focus(options?: FocusOptions) { inputEl.value?.focus(options) }
function onFocus() { focused.value = true; emit('focus') }
function onFocusOut(ev: FocusEvent) {
  if (!formEl.value?.contains(ev.relatedTarget as Node | null)) focused.value = false
  emit('focusout', ev)
}
function onInput(ev: Event) { emit('update:modelValue', (ev.target as HTMLInputElement).value) }
function onEnter(ev: KeyboardEvent) {
  if (props.tag === 'form' && !ev.isComposing) {
    ev.preventDefault()
    emit('submit')
  }
}
function onClear() {
  emit('update:modelValue', '')
  emit('clear')
  inputEl.value?.focus()
}
function onCancel() {
  focused.value = false
  emit('update:modelValue', '')
  emit('cancel')
}

defineExpose({ focus, el: inputEl, button: searchEl })

onBeforeUnmount(() => {
  for (const a of running) a.cancel()
  running.clear()
})
</script>

<template>
  <div
    ref="formEl"
    :class="['goo-search-form', className, { 'is-expanded': expanded }]"
    :role="tag === 'form' ? 'search' : undefined"
    :aria-label="tag === 'form' ? ariaLabel : undefined"
    @keydown.esc="!$event.isComposing && onCancel()"
    @focusout="onFocusOut"
  >
    <svg class="goo-svg-defs" width="0" height="0" aria-hidden="true">
      <defs>
        <filter :id="filterId" color-interpolation-filters="sRGB">
          <feGaussianBlur in="SourceGraphic" stdDeviation="5" result="blur" />
          <feColorMatrix in="blur" mode="matrix" :values="GOO_COLOR_MATRIX" result="goo" />
          <feComposite in="SourceGraphic" in2="goo" operator="atop" />
        </filter>
      </defs>
    </svg>
    <span class="goo-liquid-stage" :style="{ filter: `url(#${filterId})` }" aria-hidden="true">
      <span ref="leadBlobEl" class="goo-capsule" />
      <span ref="trailBlobEl" class="goo-bead" />
    </span>
    <button
      ref="searchEl"
      class="icon-button goo-lens"
      type="button"
      :aria-label="submitButton ? undefined : '搜索'"
      :aria-hidden="submitButton || undefined"
      :tabindex="submitButton ? -1 : undefined"
      @click="submitButton ? focus() : (tag === 'form' && emit('submit'))"
    >
      <UiIcon name="header-search" :size="18" />
    </button>
    <input
      ref="inputEl"
      :value="modelValue"
      :type="inputType"
      enterkeyhint="search"
      :maxlength="maxlength"
      :aria-label="inputAriaLabel"
      :placeholder="placeholder"
      @input="onInput"
      @focus="onFocus"
      @keydown.enter="onEnter"
    />
    <button v-if="modelValue" class="goo-clear" type="button" aria-label="清空搜索" @click="onClear">
      <UiIcon name="ui-close" :size="15" />
    </button>
    <button v-if="showCancel" class="cancel-search goo-cancel" type="button" @click="onCancel">取消</button>
    <button v-else-if="submitButton" class="button primary goo-submit" :type="tag === 'form' ? 'button' : 'submit'" @click="tag === 'form' && emit('submit')">搜索</button>
  </div>
</template>

<style scoped>
.goo-search-form {
  position: relative; display: flex; align-items: center; gap: 4px;
  min-width: 0; min-height: 44px; padding-inline: 6px; border-radius: var(--ui-radius-pill, 999px);
  background: var(--surface); border: 1px solid color-mix(in srgb, var(--line) 85%, transparent);
  transition: border-color 220ms cubic-bezier(0, 0, 0.58, 1), box-shadow 220ms cubic-bezier(0, 0, 0.58, 1);
}
.goo-search-form.is-expanded {
  border-color: color-mix(in srgb, var(--accent) 45%, var(--line));
  box-shadow: 0 2px 12px color-mix(in srgb, var(--accent) 12%, transparent);
}
.goo-svg-defs { position: absolute; width: 0; height: 0; pointer-events: none; }
.goo-liquid-stage {
  position: absolute; inset: 0; pointer-events: none; overflow: hidden; border-radius: inherit;
}
.goo-capsule {
  position: absolute; inset: 2px; border-radius: 999px; transform-origin: left center;
  background: color-mix(in srgb, var(--accent) 7%, transparent);
}
.goo-bead {
  position: absolute; left: 50%; top: 50%; width: 22px; height: 22px; margin: -11px 0 0 -11px;
  border-radius: 999px; opacity: 0; background: color-mix(in srgb, var(--accent) 18%, transparent);
}
.goo-lens, .goo-clear {
  position: relative; z-index: 1; flex: none; display: grid; place-items: center;
  min-width: 36px; min-height: 36px; padding: 0; border: 0; border-radius: 999px;
  background: transparent; color: var(--muted); cursor: pointer;
}
.goo-search-form input {
  position: relative; z-index: 1; flex: 1 1 auto; min-width: 0; min-height: 40px; border: 0;
  background: transparent; color: var(--text); font-size: .9375rem; outline: none;
}
.goo-cancel, .goo-submit { position: relative; z-index: 1; flex: none; }
@media (prefers-reduced-motion: reduce) {
  .goo-liquid-stage { display: none; }
  .goo-search-form { transition: none; }
}
</style>
