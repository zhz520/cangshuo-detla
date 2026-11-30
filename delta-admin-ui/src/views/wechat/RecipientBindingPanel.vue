<template>
  <div class="recipients-toolbar">
    <div class="recipient-stats">
      <span>已绑定接收人 <strong>{{ state.total }}</strong> 位</span>
      <el-tag v-for="(count, role) in state.byRole" :key="role" size="small" type="info">
        {{ roleLabel(role) }}：{{ count }}
      </el-tag>
    </div>
    <div class="recipient-actions">
      <el-button size="small" @click="copyBindLink">复制客户/打手绑定链接</el-button>
      <el-button size="small" @click="copyStaffBindLink">复制管理员/客服绑定链接</el-button>
      <el-button size="small" :loading="loading" @click="emit('refresh')">刷新绑定</el-button>
    </div>
  </div>
  <div class="bind-origin-hint" v-if="state.customerOrigin || state.staffOrigin">
    <span v-if="state.customerOrigin">客户/打手端绑定页：<code>{{ state.customerOrigin }}/account/wechat-notifications</code></span>
    <span v-if="state.staffOrigin">管理员/客服绑定页：<code>{{ state.staffOrigin }}/h5/wechat-binding</code></span>
  </div>
  <DataTable :loading="loading" :data="state.items" empty-text="当前发件公众号暂无已绑定接收人">
    <el-table-column label="角色" width="120">
      <template #default="{ row }">{{ roleLabel(row.userType) }}</template>
    </el-table-column>
    <el-table-column prop="userId" label="账号 ID" width="120" />
    <el-table-column prop="displayName" label="接收人昵称 / 账号" min-width="220" />
  </DataTable>
</template>

<script setup>
import { ElMessage } from '@/utils/confirmation-service'
import DataTable from '@/components/DataTable.vue'

const props = defineProps({
  state: { type: Object, required: true },
  loading: Boolean,
  roleLabel: { type: Function, required: true }
})
const emit = defineEmits(['refresh'])

async function copyBindLink() {
  const origin = props.state.customerOrigin || ''
  if (!origin) return ElMessage.warning('请先在系统配置 → 站点入口填写“客户 H5 地址”')
  const link = `${origin}/account/wechat-notifications`
  try { await navigator.clipboard.writeText(link); ElMessage.success('客户/打手微信绑定链接已复制') }
  catch { ElMessage.warning(`请手动复制链接：${link}`) }
}
async function copyStaffBindLink() {
  const origin = props.state.staffOrigin || window.location.origin
  const link = `${origin}/h5/wechat-binding`
  try { await navigator.clipboard.writeText(link); ElMessage.success('管理员/客服微信绑定链接已复制') }
  catch { ElMessage.warning(`请手动复制链接：${link}`) }
}
</script>

<style scoped>
.bind-origin-hint { display:flex; flex-wrap:wrap; gap:8px 20px; margin-bottom:12px; padding:10px 14px; border-radius:8px; background:var(--el-fill-color-lighter); color:var(--el-text-color-secondary); font-size:12px; }
.bind-origin-hint code { color:var(--el-text-color-primary); overflow-wrap:anywhere; }
.recipients-toolbar { display:flex; align-items:center; justify-content:space-between; gap:12px; flex-wrap:wrap; margin-bottom:12px; }
.recipient-stats { display:flex; align-items:center; gap:8px; flex-wrap:wrap; font-size:13px; color:var(--el-text-color-secondary); }
.recipient-actions { display:flex; gap:8px; }
</style>
