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

  const sCurve = sampleGooSpring(open ? GOO_EXPAND_LEAD : GOO_COLLAPSE_TRAIL, open ? 0 : 1, open ? 1 : 0, 0.58, 34)
  const tCurve = sampleGooSpring(open ? GOO_EXPAND_TRAIL : GOO_COLLAPSE_LEAD, open ? 0 : 1, open ? 1 : 0, 0.58, 34)

  if (leadBlobEl.value && trailBlobEl.value && formEl.value) {
    const w = formEl.value.offsetWidth || 300
    const h = formEl.value.offsetHeight || 44
    const leadFrames = sCurve.map((s, idx) => {
      const g = gooLiquidStretch(w, h, 10, s, tCurve[idx] ?? s)
      const sx = Math.max(0.76, Math.min(1.03, 0.84 + 0.16 * (g.searchRight / w)))
      const sy = Math.max(0.82, (h - g.thin * 1.15) / h)
      return { transform: `scaleX(${sx.toFixed(3)}) scaleY(${sy.toFixed(3)})` }
    })
    const trailFrames = tCurve.map((t, idx) => {
      const s = sCurve[idx] ?? t
      const g = gooLiquidStretch(w, h, 10, s, t)
      const shiftX = (g.beadX - w + h * 0.6) * 0.55
      const sc = 0.45 + g.transit * 0.85
      return {
        transform: `translate3d(${shiftX.toFixed(1)}px,0,0) scale(${sc.toFixed(3)})`,
        opacity: Number(Math.min(0.92, 0.22 + 0.7 * g.transit).toFixed(2)),
      }
    })
    track(leadBlobEl.value.animate(leadFrames, { duration: 540, easing: 'linear' }))
    track(trailBlobEl.value.animate(trailFrames, { duration: 540, easing: 'linear' }))
  }
  if (searchEl.value) {
    track(searchEl.value.animate(
      open
        ? [{ transform: 'scale(0.86) translateX(4px)' }, { transform: 'scale(1.12) translateX(-1px)', offset: 0.55 }, { transform: 'scale(1) translateX(0)' }]
        : [{ transform: 'scale(1.06)' }, { transform: 'scale(0.92)', offset: 0.5 }, { transform: 'scale(1)' }],
      { duration: 360, easing: GOO_EASE_OUT },
    ))
  }
  if (inputEl.value) {
    track(inputEl.value.animate(
      open ? [{ opacity: 0.45, transform: 'translateX(-8px)' }, { opacity: 1, transform: 'translateX(0)' }]
           : [{ opacity: 1 }, { opacity: 0.9 }],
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
  position: relative;
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  min-width: 0;
  min-height: 44px;
  padding: 3px 6px 3px 8px;
  border-radius: var(--ui-radius-pill, 999px);
  background: var(--ui-subtle);
  border: 1px solid transparent;
  transition: background-color 240ms cubic-bezier(0.22, 0.61, 0.36, 1),
    border-color 240ms cubic-bezier(0.22, 0.61, 0.36, 1),
    box-shadow 240ms cubic-bezier(0.22, 0.61, 0.36, 1);
}
.goo-search-form.is-expanded {
  background: var(--surface);
  border-color: color-mix(in srgb, var(--accent) 26%, var(--line));
  box-shadow: 0 4px 16px color-mix(in srgb, var(--accent) 10%, transparent);
}
.goo-svg-defs { position: absolute; width: 0; height: 0; pointer-events: none; }
.goo-liquid-stage {
  position: absolute;
  inset: -2px;
  pointer-events: none;
  overflow: hidden;
  border-radius: inherit;
}
.goo-capsule {
  position: absolute;
  inset: 3px;
  border-radius: 999px;
  transform-origin: left center;
  background: color-mix(in srgb, var(--accent) 7%, transparent);
  opacity: 0;
  transition: opacity 220ms ease;
}
.goo-search-form.is-expanded .goo-capsule {
  opacity: 1;
}
.goo-bead {
  position: absolute;
  right: 12px;
  top: 50%;
  width: 28px;
  height: 28px;
  margin-top: -14px;
  border-radius: 999px;
  opacity: 0;
  background: color-mix(in srgb, var(--accent) 26%, transparent);
}
.goo-lens, .goo-clear {
  position: relative;
  z-index: 1;
  flex: none;
  display: grid;
  place-items: center;
  min-width: 34px;
  min-height: 34px;
  width: 34px;
  height: 34px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--muted);
  cursor: pointer;
  transition: color 180ms ease, background-color 180ms ease, transform 180ms ease;
}
.goo-search-form.is-expanded .goo-lens {
  color: var(--text);
}
.goo-clear {
  width: 28px;
  height: 28px;
  min-width: 28px;
  min-height: 28px;
  background: color-mix(in srgb, var(--muted) 16%, transparent);
  color: var(--text);
}
.goo-clear:active { transform: scale(0.9); }
.goo-search-form input:not([type=checkbox]):not([type=radio]) {
  position: relative;
  z-index: 1;
  flex: 1 1 auto;
  width: 100%;
  min-width: 0;
  min-height: 36px;
  height: 36px;
  padding: 0 2px;
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  color: var(--text);
  font-size: .9375rem;
  line-height: 1.4;
  outline: none;
  -webkit-appearance: none;
  appearance: none;
}
.goo-search-form input:not([type=checkbox]):not([type=radio]):focus,
.goo-search-form input:not([type=checkbox]):not([type=radio]):focus-visible {
  border: 0;
  background: transparent;
  box-shadow: none;
  outline: none;
}
.goo-search-form input::-webkit-search-cancel-button {
  -webkit-appearance: none;
}
.goo-cancel {
  position: relative;
  z-index: 1;
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 34px;
  padding: 0 10px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--muted);
  font-size: .875rem;
  font-weight: 550;
  white-space: nowrap;
  cursor: pointer;
  transition: color 180ms ease, background-color 180ms ease;
}
.goo-cancel:active {
  background: color-mix(in srgb, var(--muted) 12%, transparent);
  color: var(--text);
}
.goo-submit {
  position: relative;
  z-index: 1;
  flex: none;
  min-height: 34px;
  padding: 0 14px;
  border: 0;
  border-radius: 999px;
  font-size: .8125rem;
  font-weight: 600;
  white-space: nowrap;
}
@media (prefers-reduced-motion: reduce) {
  .goo-liquid-stage { display: none; }
  .goo-search-form, .goo-lens, .goo-clear, .goo-cancel { transition: none; }
}
</style>
