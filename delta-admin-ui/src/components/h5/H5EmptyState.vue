<script setup>
import emptyImage from '../../assets/h5-v4/states/empty-illustration.svg'
import errorImage from '../../assets/h5-v4/states/error-illustration.svg'

defineProps({ type: { type: String, default: 'empty' }, label: { type: String, default: '' }, retryable: { type: Boolean, default: true } })
defineEmits(['retry'])
</script>

<template>
  <section class="h5-empty-state">
    <img :src="type === 'error' ? errorImage : emptyImage" width="132" height="132" alt="" />
    <p :role="type === 'error' ? 'alert' : 'status'">{{ label || (type === 'error' ? '加载失败' : '暂无数据') }}</p>
    <button v-if="type === 'error' && retryable" type="button" @click="$emit('retry')">重新加载</button>
    <slot />
  </section>
</template>

<style scoped>
.h5-empty-state { display: grid; justify-items: center; gap: 14px; padding: 32px 16px; text-align: center; color: var(--h5-text); }
p { margin: 0; max-width: 100%; overflow-wrap: anywhere; font-size: 1rem; font-weight: 650; }
button { min-height: 44px; padding: 0 20px; border: 0; border-radius: var(--h5-control-radius); background: var(--h5-text); color: var(--h5-bg); font: inherit; cursor: pointer; }
button:focus-visible { outline: 2px solid var(--h5-blue); outline-offset: 3px; }
button:active { opacity: .82; }
</style>
