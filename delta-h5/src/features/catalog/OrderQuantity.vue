<script setup lang="ts">
import { computed, useId, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { attachQuantity, quantityMotion } from '../../../../contracts/elastic-quantity'
import { MAX_QUANTITY, inQuantityRange, type QuantityBounds } from './purchaseRules'

const value = defineModel<number>({ required: true })
const props = defineProps<{ bounds: QuantityBounds; disabled?: boolean }>()
const hint = useId()
const shortage = computed(() => props.bounds.max < props.bounds.min)
const instructions = computed(() => [
  '至少拍 ' + props.bounds.min + ' 件',
  props.bounds.limit ? '最多拍 ' + props.bounds.limit + ' 件' : '',
  props.bounds.max < (props.bounds.limit || MAX_QUANTITY) ? '此规格库存 ' + props.bounds.max + ' 件' : '',
].filter(Boolean).join(' · '))
function adjust(delta: number) {
  const next = value.value + delta
  if (!props.disabled && inQuantityRange(next, props.bounds)) value.value = next
}
const root=ref<HTMLElement>(), number=ref<HTMLElement>()
let motion:ReturnType<typeof attachQuantity>|undefined, timer:ReturnType<typeof setTimeout>|undefined, held=false, active=0
function clear(){clearTimeout(timer);if(active)motion?.release(active);active=0}
function down(event:PointerEvent,side:number){
  if(!event.isPrimary || event.button!==0 || props.disabled || shortage.value)return
  clear();held=false;active=side;motion?.press(side)
  const repeat=()=>{held=true;adjust(side);timer=setTimeout(repeat,quantityMotion.repeatMs)}
  timer=setTimeout(repeat,quantityMotion.holdMs)
}
function click(event:MouseEvent,side:number){if(!held||event.detail===0)adjust(side);held=false}
onMounted(()=>{motion=attachQuantity(root.value!,number.value!,()=>String(value.value));window.addEventListener('blur',clear)})
onBeforeUnmount(()=>{clear();motion?.dispose();window.removeEventListener('blur',clear)})
watch(value,()=>motion?.update(),{flush:'post'})
</script>

<template>
  <div class="quantity-field">
    <div class="quantity-control" role="group" aria-label="购买数量" :aria-describedby="hint">
      <span>购买数量</span>
      <div ref="root" class="stepper" @pointerleave="clear" @pointercancel="clear" @pointerup="clear">
        <button type="button" class="button" aria-label="减少购买数量" :disabled="disabled || shortage" :aria-disabled="value <= bounds.min" @pointerdown="down($event,-1)" @click="click($event,-1)">−</button>
        <output ref="number" aria-label="当前购买数量">{{ value }}</output>
        <button type="button" class="button" aria-label="增加购买数量" :disabled="disabled || shortage" :aria-disabled="value >= bounds.max" @pointerdown="down($event,1)" @click="click($event,1)">+</button>
      </div>
    </div>
    <p :id="hint" :class="shortage ? 'quantity-error' : 'muted'">{{ shortage ? '当前可用库存不满足最小下单数量。' : instructions }}</p>
  </div>
</template>

<style scoped>
.quantity-field { display:grid;gap:var(--ui-space-2);min-inline-size:0; }
.quantity-control { display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:var(--ui-space-2); }
.stepper { position:relative;display:grid;grid-template-columns:var(--ui-touch) minmax(2.5rem,auto) var(--ui-touch);gap:var(--ui-space-2);align-items:center; }
.stepper .button { min-width:var(--ui-touch);min-height:var(--ui-touch);padding:0;font-size:1.25rem; }
.stepper output { text-align:center;font-variant-numeric:tabular-nums; }
.quantity-field p { font-size:var(--ui-font-caption); }
.quantity-error { color:var(--ui-error); }
.stepper .button[aria-disabled=true] { opacity:.45 }
.stepper :deep(.elastic-ink-hidden) { color:transparent!important }
</style>
