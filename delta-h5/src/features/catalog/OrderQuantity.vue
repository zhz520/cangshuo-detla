<script setup lang="ts">
import { computed, useId } from 'vue'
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
</script>

<template>
  <div class="quantity-field">
    <div class="quantity-control" role="group" aria-label="购买数量" :aria-describedby="hint">
      <span>购买数量</span>
      <div class="stepper">
        <button type="button" class="button" aria-label="减少购买数量" :disabled="disabled || shortage || value <= bounds.min" @click="adjust(-1)">−</button>
        <output aria-label="当前购买数量">{{ value }}</output>
        <button type="button" class="button" aria-label="增加购买数量" :disabled="disabled || shortage || value >= bounds.max" @click="adjust(1)">+</button>
      </div>
    </div>
    <p :id="hint" :class="shortage ? 'quantity-error' : 'muted'">{{ shortage ? '当前可用库存不满足最小下单数量。' : instructions }}</p>
  </div>
</template>

<style scoped>
.quantity-field { display:grid;gap:var(--ui-space-2);min-inline-size:0; }
.quantity-control { display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:var(--ui-space-2); }
.stepper { display:grid;grid-template-columns:var(--ui-touch) minmax(2.5rem,auto) var(--ui-touch);gap:var(--ui-space-2);align-items:center; }
.stepper .button { min-width:var(--ui-touch);min-height:var(--ui-touch);padding:0;font-size:1.25rem; }
.stepper output { text-align:center;font-variant-numeric:tabular-nums; }
.quantity-field p { font-size:var(--ui-font-caption); }
.quantity-error { color:var(--ui-error); }
</style>
