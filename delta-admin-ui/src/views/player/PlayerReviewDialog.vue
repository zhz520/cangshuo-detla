<template>
  <el-dialog v-model="visible" class="player-review-window" :title="approve ? '通过入驻审核' : '驳回入驻申请'"
    :width="approve ? 'min(520px, 94vw)' : 'min(420px, 94vw)'" destroy-on-close
    :show-close="!saving" :close-on-click-modal="!saving" :close-on-press-escape="!saving"
    @opened="focusInitial" @closed="emit('closed')">
    <p ref="summary" class="review-summary" tabindex="-1">{{ approve
      ? '请再次核对申请资料，通过后该打手可立即接单。'
      : `驳回「${name}」的入驻申请，原因会通过站内通知发送给申请人。` }}</p>
    <template v-if="approve && row">
      <el-descriptions class="review-fields" :column="1" border size="small">
        <el-descriptions-item label="接单名">{{ row.nickname || '-' }}</el-descriptions-item>
        <el-descriptions-item label="真实姓名">{{ row.realName || '未填写' }}</el-descriptions-item>
        <el-descriptions-item label="手机号">{{ row.phone || '-' }}</el-descriptions-item>
        <el-descriptions-item label="游戏ID/段位">{{ row.gameLevel || '未填写' }}</el-descriptions-item>
        <el-descriptions-item label="擅长服务">{{ row.serviceTypes || '未填写' }}</el-descriptions-item>
      </el-descriptions>
      <el-form v-if="isAdmin" label-position="top" class="review-level" @submit.prevent>
        <el-form-item label="分配等级">
          <el-select v-model="levelId" clearable placeholder="不选择则保持当前等级">
            <el-option v-for="level in levels.filter(item => item.status !== 0)"
              :key="level.id" :label="level.name" :value="level.id" />
          </el-select>
        </el-form-item>
      </el-form>
    </template>
    <el-form v-else label-position="top" @submit.prevent>
      <el-form-item label="驳回原因" required>
        <el-input ref="reasonInput" v-model="reason" type="textarea" :rows="3" maxlength="255"
          show-word-limit placeholder="请输入驳回原因，例如：证明截图不清晰，请重新上传" />
      </el-form-item>
    </el-form>
    <template #footer>
      <div class="review-actions">
        <el-button :disabled="saving" @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!approve && !reason.trim()"
          @click="emit('submit', { levelId, reason })">{{ approve ? '确认通过' : '确定驳回' }}</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

const visible = defineModel({ type: Boolean, required: true })
const props = defineProps({
  row: Object, mode: String, isAdmin: Boolean, saving: Boolean,
  levels: { type: Array, required: true }
})
const emit = defineEmits(['submit', 'closed'])
const approve = computed(() => props.mode === 'approve')
const name = computed(() => props.row?.nickname || props.row?.realName || ('ID ' + props.row?.id))
const levelId = ref(null), reason = ref(''), summary = ref(null), reasonInput = ref(null)
watch(visible, open => {
  if (open) { levelId.value = null; reason.value = '' }
})

function focusInitial() {
  // Do not steal focus if the operator already moved to a control during the transition.
  const dialog = summary.value?.closest('.el-dialog')
  // The closing row menu may have returned focus *behind* this dialog.
  if (!dialog || (dialog.contains(document.activeElement) && document.activeElement !== dialog)) return
  if (approve.value) summary.value.focus()
  else reasonInput.value?.focus()
}
</script>

<style scoped>
/* The overlay can be teleported; scope theme corrections to this dialog only. */
:global(html[data-theme='dark'] .el-dialog.player-review-window .el-dialog__title) { color: var(--el-text-color-primary); }
:global(html[data-theme='dark'] .el-dialog.player-review-window .el-dialog__header),
:global(html[data-theme='dark'] .el-dialog.player-review-window .el-dialog__footer) {
  background: var(--el-bg-color);
  border-color: var(--el-border-color);
}
.review-summary { margin: 0 0 12px; line-height: 1.6; overflow-wrap: anywhere; color: var(--el-text-color-regular); }
.review-summary:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.review-fields :deep(.el-descriptions__table) { table-layout: fixed; width: 100%; }
.review-fields :deep(.el-descriptions__label) { width: 6rem; }
.review-fields :deep(.el-descriptions__cell) { overflow-wrap: anywhere; }
.review-level { margin-top: 16px; }
.review-level .el-form-item { margin-bottom: 0; }
.review-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
.review-actions .el-button + .el-button { margin-left: 0; }
@media (max-width: 480px) {
  .review-actions .el-button { flex: 1; min-height: 44px; }
}
</style>
