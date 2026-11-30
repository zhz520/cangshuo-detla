<template>
  <el-dialog v-model="visible" class="routing-rule-window" :title="draft.id ? '编辑分配规则' : '新增分配规则'" width="min(560px, calc(100vw - 32px))" destroy-on-close
    :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving"
    @opened="focusMatch" @closed="emit('closed')">
    <el-form class="rule-form" label-position="top" @submit.prevent>
      <el-form-item label="匹配方式">
        <el-radio-group ref="matchPicker" v-model="draft.matchType" @change="resetRuleTargets">
          <el-radio-button value="PRODUCT">指定商品</el-radio-button>
          <el-radio-button value="CATEGORY">商品分类</el-radio-button>
          <el-radio-button value="DEFAULT">默认规则</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="draft.matchType === 'PRODUCT'" label="选择商品" required>
        <el-select
          ref="targetPicker" v-model="draft.targetId"
          filterable remote clearable
          :remote-method="keyword => emit('search-products', keyword)"
          :loading="productLoading"
          placeholder="输入商品名搜索"
        >
          <el-option v-for="p in productsWithSelection" :key="p.id" :label="p.name + '（ID ' + p.id + '）'" :value="p.id" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="draft.matchType === 'CATEGORY' && draft.id" label="选择分类" required>
        <el-tree-select
          ref="targetPicker" v-model="draft.targetId"
          :data="categoryTree"
          node-key="id"
          :props="{ label: 'name', children: 'children' }"
          check-strictly
          placeholder="选择商品分类"
        />
      </el-form-item>
      <el-form-item v-if="draft.matchType === 'CATEGORY' && !draft.id" label="选择分类（可多选）" required>
        <el-tree-select
          ref="targetPicker" v-model="draft.targetIds"
          :data="categoryTree"
          node-key="id"
          :props="{ label: 'name', children: 'children' }"
          multiple
          show-checkbox
          check-strictly
          default-expand-all
          collapse-tags
          collapse-tags-tooltip
          :max-collapse-tags="3"
          placeholder="可同时选择大分类和小分类"
        />
        <div class="field-hint">小分类没有独立规则时，沿用上级规则。已有规则的分类请在列表里单独编辑。</div>
      </el-form-item>
      <el-form-item label="分配给" required>
        <el-radio-group v-model="draft.assigneeType" @change="draft.assigneeId = null">
          <el-radio-button value="GROUP">客服组</el-radio-button>
          <el-radio-button value="CS">指定客服</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="draft.assigneeType === 'GROUP'" label="客服组" required>
        <el-select ref="assigneePicker" v-model="draft.assigneeId" placeholder="选择客服组">
          <el-option v-for="g in groupOptions" :key="g.value" :label="g.label" :value="g.value" />
        </el-select>
        <div v-if="!groupOptions.length" class="form-tip">还没有启用的客服组，请先到“客服组”标签创建。</div>
      </el-form-item>
      <el-form-item v-else label="指定客服" required>
        <el-select ref="assigneePicker" v-model="draft.assigneeId" placeholder="选择客服" filterable>
          <el-option v-for="s in staffOptions" :key="s.value" :label="s.label" :value="s.value" />
        </el-select>
      </el-form-item>
      <el-form-item label="启用">
        <el-switch v-model="draft.enabled" :active-value="1" :inactive-value="0" />
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="draft.remark" maxlength="200" show-word-limit placeholder="可选，例如：A类商品固定由晚班组处理" />
      </el-form-item>
    </el-form>
    <template #footer>
      <div class="rule-actions">
        <el-button :disabled="saving" @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存规则</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from '@/utils/confirmation-service'

const visible = defineModel({ type: Boolean, required: true })
const props = defineProps({
  rule: Object, saving: Boolean, productLoading: Boolean,
  products: { type: Array, required: true }, categoryTree: { type: Array, required: true },
  groupOptions: { type: Array, required: true }, staffOptions: { type: Array, required: true }
})
const emit = defineEmits(['save', 'search-products', 'closed'])
const matchPicker = ref(null), targetPicker = ref(null), assigneePicker = ref(null)
const draft = reactive({})
watch(visible, open => {
  if (!open) return
  const row = props.rule
  Object.assign(draft, {
    id: row?.id ?? null, matchType: row?.matchType || 'PRODUCT',
    targetId: row?.targetId ?? null, targetIds: [],
    assigneeType: row?.assigneeType || (props.groupOptions.length ? 'GROUP' : 'CS'),
    assigneeId: row?.assigneeId ?? null, enabled: row?.enabled ?? 1, remark: row?.remark || ''
  })
})
const productsWithSelection = computed(() => {
  const row = props.rule
  if (row?.matchType !== 'PRODUCT' || props.products.some(item => item.id === row.targetId)) return props.products
  return [{ id: row.targetId, name: row.targetName || ('商品 ' + row.targetId) }, ...props.products]
})

function focusMatch() {
  const group = matchPicker.value?.$el
  if (group && document.activeElement === group.closest('.el-dialog')) group.querySelector('input:checked')?.focus()
}
function resetRuleTargets() {
  draft.targetId = null
  draft.targetIds = []
}
function warn(message, field) {
  ElMessage.warning(message)
  field.value?.focus()
}
function submit() {
  if (props.saving) return
  const batch = draft.matchType === 'CATEGORY' && !draft.id
  if (batch && !draft.targetIds.length) return warn('请至少选择一个分类', targetPicker)
  if (!batch && draft.matchType !== 'DEFAULT' && !draft.targetId) return warn('请选择要匹配的商品或分类', targetPicker)
  if (!draft.assigneeId) return warn('请选择客服或客服组', assigneePicker)
  const target = batch
    ? { targetIds: [...draft.targetIds] }
    : { id: draft.id, targetId: draft.matchType === 'DEFAULT' ? 0 : draft.targetId }
  emit('save', { ...target, matchType: draft.matchType, assigneeType: draft.assigneeType,
    assigneeId: draft.assigneeId, enabled: draft.enabled, remark: draft.remark })
}
</script>

<style scoped>
/* The overlay can be teleported; scope theme corrections to this dialog only. */
:global(html[data-theme='dark'] .el-dialog.routing-rule-window .el-dialog__title) { color: var(--el-text-color-primary); }
:global(html[data-theme='dark'] .el-dialog.routing-rule-window .el-dialog__header),
:global(html[data-theme='dark'] .el-dialog.routing-rule-window .el-dialog__footer) {
  background: var(--el-bg-color);
  border-color: var(--el-border-color);
}
.rule-form .el-select { width: 100%; }
.field-hint, .form-tip { margin-top: 6px; color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.5; }
.rule-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
.rule-actions .el-button + .el-button { margin-left: 0; }
@media (max-width: 480px) {
  .rule-form .el-radio-group { width: 100%; display: grid; grid-auto-columns: minmax(0, 1fr); grid-auto-flow: column; gap: 0; }
  .rule-form :deep(.el-radio-button__inner) {
    display: grid; align-content: center; width: 100%; min-height: 44px;
    padding: 6px 4px; line-height: 1.4; white-space: normal;
  }
  .rule-actions .el-button { flex: 1; min-height: 44px; }
}
</style>
