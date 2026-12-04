<template>
  <div class="identity-review-panel" :aria-busy="loading">
    <LoadFeedback shape="detail" :loading="loading" :error="readError" label="认证资料" @retry="load" />
    <el-empty v-if="!loading && !readError && !detail" description="该用户尚未提交实名认证" />
    <template v-else-if="detail">
      <el-descriptions :column="1" border>
        <el-descriptions-item label="姓名">{{ detail.real_name || '-' }}</el-descriptions-item>
        <el-descriptions-item label="证件号码">{{ detail.id_number_masked || '-' }}</el-descriptions-item>
        <el-descriptions-item label="状态"><el-tag :type="tag(detail.status)">{{ labels[detail.status] || detail.status }}</el-tag></el-descriptions-item>
        <el-descriptions-item label="提交时间">{{ detail.submitted_at || '-' }}</el-descriptions-item>
        <el-descriptions-item label="审核时间">{{ detail.reviewed_at || '-' }}</el-descriptions-item>
        <el-descriptions-item label="失败次数">{{ detail.failed_attempts || 0 }}</el-descriptions-item>
        <el-descriptions-item v-if="detail.locked_until" label="锁定至">{{ detail.locked_until }}</el-descriptions-item>
        <el-descriptions-item v-if="detail.review_note" label="审核说明">{{ detail.review_note }}</el-descriptions-item>
      </el-descriptions>
      <div v-if="detail.frontImage || detail.backImage" class="documents">
        <el-image v-if="detail.frontImage" :src="detail.frontImage" :preview-src-list="[detail.frontImage, detail.backImage].filter(Boolean)" fit="contain" />
        <el-image v-if="detail.backImage" :src="detail.backImage" :preview-src-list="[detail.frontImage, detail.backImage].filter(Boolean)" fit="contain" />
      </div>
      <el-form v-if="detail.status === 'PENDING'" label-position="top" class="review-form">
        <el-form-item label="审核结果"><el-radio-group v-model="decision.approved"><el-radio :value="true">通过</el-radio><el-radio :value="false">驳回</el-radio></el-radio-group></el-form-item>
        <el-form-item label="审核说明"><el-input v-model="decision.note" type="textarea" maxlength="500" :placeholder="decision.approved ? '可选' : '驳回时必须填写原因'" /></el-form-item>
      </el-form>
      <div v-if="detail.status === 'PENDING'" class="actions">
        <el-button type="primary" :loading="saving" @click="submit">确认审核</el-button>
      </div>
    </template>
  </div>
</template>

<script setup>
import LoadFeedback from './LoadFeedback.vue'
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useWorkbenchStore } from '@/stores/workbench'
import { getIdentityApplication, reviewIdentityApplication } from '@/api/identity'

const props = defineProps({ userId: { type: [Number, String], required: true } })
const workbench = useWorkbenchStore()
const emit = defineEmits(['reviewed'])
const loading = ref(false), saving = ref(false), detail = ref(null)
const readError = ref('')
const decision = reactive({ approved: true, note: '' })
const labels = { PENDING: '待审核', APPROVED: '已通过', REJECTED: '已驳回' }
const tag = value => value === 'APPROVED' ? 'success' : value === 'REJECTED' ? 'danger' : 'warning'

async function load() {
  const userId = props.userId
  if (!userId) return
  readError.value = ''
  loading.value = true
  detail.value = null
  decision.approved = true
  decision.note = ''
  try {
    const result = (await getIdentityApplication(userId)).data
    if (userId === props.userId) detail.value = result
  } catch (error) {
    if (userId === props.userId && error?.code !== 404 && error?.response?.status !== 404) readError.value = error?.message || '暂时无法读取'
  } finally { if (userId === props.userId) loading.value = false }
}

// 只提交当前用户尚待审核的申请；驳回必须填写原因，回执成功后再刷新待办。
async function submit() {
  const userId = props.userId
  if (saving.value || loading.value || detail.value?.status !== 'PENDING' || String(detail.value.user_id) !== String(userId)) return
  if (!decision.approved && !decision.note.trim()) return ElMessage.warning('驳回时必须填写原因')
  saving.value = true
  try {
    await reviewIdentityApplication(userId, { approved: decision.approved, note: decision.note })
    ElMessage.success('审核结果已保存')
    workbench.changed()
    emit('reviewed', userId)
    if (props.userId === userId) await load()
  } catch (error) { ElMessage.error(error?.message || '审核失败') }
  finally { saving.value = false }
}

watch(() => props.userId, load, { immediate: true })
</script>

<style scoped>
.identity-review-panel { min-height: 80px; }
.documents { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18px; margin: 20px 0; }
.documents :deep(.el-image) { width: 100%; height: 240px; border: 1px solid #e6e7e9; border-radius: 12px; background: #f7f8f9; }
.review-form { margin-top: 16px; }
.actions { display: flex; justify-content: flex-end; }
@media (max-width: 640px) { .documents { grid-template-columns: 1fr; } .documents :deep(.el-image) { height: 200px; } }
</style>
