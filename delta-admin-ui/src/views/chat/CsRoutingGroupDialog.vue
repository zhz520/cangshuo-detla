<script setup>
import { computed, reactive, watch } from 'vue'
import { ElMessage } from '@/utils/confirmation-service'
const groupVisible = defineModel({ type: Boolean, required: true })
const props = defineProps({ seed: Object, staffOptions: { type: Array, required: true }, saving: Boolean })
const emit = defineEmits(['save'])
const groupForm = reactive({ id: null, name: '', leaderId: null, memberIds: [], enabled: 1, remark: '' })
watch(() => props.seed, seed => {
  if (seed) Object.assign(groupForm, seed, { memberIds: [...seed.memberIds] })
}, { immediate: true })
const selectedMembers = computed(() => {
  const byId = new Map(props.staffOptions.map(s => [s.value, s]))
  return groupForm.memberIds.map(id => byId.get(id)).filter(Boolean)
})
function submit() {
  if (props.saving || !groupVisible.value) return
  const name = groupForm.name.trim()
  if (!name) return ElMessage.warning('请输入客服组名称')
  if (!groupForm.memberIds.length) return ElMessage.warning('请选择至少一名客服')
  emit('save', { ...groupForm, name, memberIds: [...groupForm.memberIds] })
}
</script>

<template>
  <el-dialog v-model="groupVisible" :title="groupForm.id ? '编辑客服组' : '新建客服组'" width="min(560px, calc(100vw - 32px))" destroy-on-close>
    <el-form :disabled="saving" label-position="top" @submit.prevent>
      <el-form-item label="客服组名称" required>
        <el-input v-model="groupForm.name" maxlength="64" placeholder="例如：白班组、晚班组、售后组" />
      </el-form-item>
      <el-form-item label="组长">
        <el-select v-model="groupForm.leaderId" clearable placeholder="可选" style="width:100%">
          <el-option v-for="s in selectedMembers" :key="s.value" :label="s.label" :value="s.value" />
        </el-select>
      </el-form-item>
      <el-form-item label="组内客服" required>
        <el-select v-model="groupForm.memberIds" multiple filterable placeholder="选择至少一名客服" style="width:100%">
          <el-option v-for="s in staffOptions" :key="s.value" :label="s.label" :value="s.value" />
        </el-select>
        <div class="form-tip">只有当前“上班中”的成员会参与新订单分配；组内无人上班时订单进入公共池。</div>
      </el-form-item>
      <el-form-item label="启用">
        <el-switch v-model="groupForm.enabled" :active-value="1" :inactive-value="0" />
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="groupForm.remark" maxlength="200" show-word-limit placeholder="可选" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="groupVisible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存客服组</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.form-tip { margin-top: 6px; color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.5; }
</style>
