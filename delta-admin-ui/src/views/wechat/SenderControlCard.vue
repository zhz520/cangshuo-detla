<template>
  <div class="account-toolbar sender-toolbar">
    <div>
      <div class="sender-heading">
        <strong>公众号业务通知开关</strong>
        <el-tag size="small" :type="senderStatusTag.type">{{ senderStatusTag.label }}</el-tag>
      </div>
      <span>{{ senderLabel }}（关闭后暂停所有角色公众号模板推送，不影响微信登录与支付）</span>
    </div>
    <div class="sender-controls">
      <el-switch
        aria-label="启用公众号业务通知"
        :model-value="senderEnabled"
        :disabled="busy"
        inline-prompt
        active-text="已启用"
        inactive-text="已停用"
        @change="emit('toggle', $event)"
      />
      <el-select aria-label="业务通知发件号" :disabled="busy || !senderEnabled" :model-value="sender.mode === 'MANUAL' ? sender.accountId : sender.mode" @change="emit('choose', $event)">
        <el-option value="AUTO" label="自动选择（保留已有发件号）"/>
        <el-option v-for="item in sender.candidates" :key="item.id" :value="item.id" :label="item.name + ' · ' + item.appId"/>
        <el-option value="DISABLED" label="停用公众号业务通知"/>
      </el-select>
      <el-button link type="primary" @click="emit('open-market')">功能商城总开关</el-button>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  sender: { type: Object, required: true },
  accounts: { type: /** @type {import('vue').PropType<{id: string, name: string}[]>} */ (Array), required: true },
  busy: Boolean
})
const emit = defineEmits(['toggle', 'choose', 'open-market'])

const senderEnabled = computed(() => Boolean(props.sender && props.sender.mode !== 'DISABLED' && props.sender.status !== 'DISABLED'))
const senderStatusTag = computed(() => {
  const status = props.sender?.status
  if (status === 'DISABLED') return { type: 'info', label: '已停用' }
  if (status === 'CHOICE_REQUIRED') return { type: 'warning', label: '待选择发件号' }
  if (status === 'UNAVAILABLE') return { type: 'warning', label: '暂无可用发件号' }
  return { type: 'success', label: '运行中' }
})
const senderLabel = computed(() => {
  const s = props.sender
  if (s?.status === 'CHOICE_REQUIRED') return '有多个可用公众号，请选择发件号'
  if (s?.status === 'DISABLED') return '已停用'
  if (s?.status === 'UNAVAILABLE') return '暂无可用发件号'
  return props.accounts.find(a=>a.id === s?.accountId)?.name || s?.appId || ''
})
</script>

<style scoped>
.account-toolbar { display:flex; align-items:center; justify-content:space-between; gap:16px; padding:18px 20px; border-bottom:1px solid var(--el-border-color-lighter); }
.sender-heading { display:flex; align-items:center; gap:8px; }
.sender-controls { display:flex; align-items:center; gap:12px; flex-wrap:wrap; justify-content:flex-end; }
.sender-controls :deep(.el-select) { width:260px; }
.account-toolbar strong, .account-toolbar span { display:block; }
.account-toolbar strong { color:var(--el-text-color-primary); font-size:14px; }
.sender-heading strong { display:inline-block; }
.account-toolbar span { margin-top:4px; color:var(--el-text-color-secondary); font-size:12px; }
@media(max-width:768px) {
  .account-toolbar { align-items:stretch; flex-direction:column; }
  .account-toolbar :deep(.el-select) { width:100% !important; }
}
</style>
