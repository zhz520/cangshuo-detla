<script setup lang="ts">
import { ref,watchEffect } from 'vue'
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'
import { orderNoticeFragment } from './orderNoticeContent'

const props = defineProps<{open: boolean; html: string; blocked?: boolean}>()
const emit = defineEmits<{confirm: []; dismiss: []}>()
const container = ref<HTMLElement>()
const readable = ref(false)
watchEffect(() => {
  const target = container.value
  if (!target || !props.open) return
  const fragment = orderNoticeFragment(props.html)
  readable.value = Boolean(fragment.textContent?.trim() || fragment.querySelector('img[src]'))
  target.replaceChildren(fragment)
}, { flush:'post' })
</script>

<template>
  <ConfirmPrompt sheet hide-title :open="open" title="下单前提示" action-label="我已知晓，继续下单"
    :action-disabled="blocked || !readable" :error="open && (blocked || !readable) ? '暂时无法完整读取下单提示，请稍后重试或联系客服。' : undefined"
    @dismiss="emit('dismiss')" @confirm="emit('confirm')">
    <div ref="container" class="order-notice-content legal" />
  </ConfirmPrompt>
</template>

<style scoped>
.order-notice-content { min-inline-size:0;overflow-wrap:anywhere;line-height:var(--ui-leading); }
.order-notice-content :deep(img) { display:block;max-inline-size:100%;block-size:auto;border-radius:var(--ui-radius-sm); }
.order-notice-content :deep(a[href]) { display:inline-block;min-inline-size:var(--ui-touch);min-block-size:var(--ui-touch);align-content:center;text-decoration:underline; }
.order-notice-content :deep(ul),.order-notice-content :deep(ol) { padding-inline-start:var(--ui-space-5); }
</style>
