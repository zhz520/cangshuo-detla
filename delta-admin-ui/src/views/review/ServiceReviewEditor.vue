<template>
  <el-dialog v-model="visible" append-to-body :title="row ? '编辑评价' : '新增评价'"
    width="min(640px, calc(100vw - 24px))" class="service-review-editor" top="min(7vh, 56px)"
    :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy">
    <el-form ref="formRef" :model="form" :rules="rules" :disabled="busy" label-position="top" @submit.prevent="save">
      <div class="editor-grid">
        <el-form-item label="商品" prop="productId">
          <ReviewReferenceSelect v-model="form.productId" kind="product" :selected-label="row?.productName" />
        </el-form-item>
        <el-form-item label="打手" prop="playerId">
          <ReviewReferenceSelect v-model="form.playerId" kind="player" :selected-label="row?.playerName" />
        </el-form-item>
        <el-form-item label="关联客户" prop="userId">
          <ReviewReferenceSelect v-model="form.userId" kind="user" :selected-label="row?.userNickname" :disabled="linkedOrder" />
        </el-form-item>
        <el-form-item label="自定义展示昵称" prop="displayNickname">
          <el-input v-model="form.displayNickname" maxlength="100" placeholder="未关联客户时填写" />
        </el-form-item>
        <el-form-item label="评分" prop="rating">
          <el-select v-model="form.rating" placeholder="选择评分">
            <el-option v-for="score in reviewScores" :key="score" :value="score" :label="`${score} 星`" />
          </el-select>
        </el-form-item>
        <el-form-item label="展示时间">
          <el-input v-model="form.createdAt" type="datetime-local" step="1" />
        </el-form-item>
      </div>
      <el-form-item label="评价内容" prop="content">
        <el-input v-model="form.content" type="textarea" :rows="4" maxlength="500" show-word-limit />
      </el-form-item>
      <el-form-item label="评价图片">
        <div class="editor-images">
          <ReviewImages :images="form.images" editable :disabled="busy" @remove="index => form.images.splice(index, 1)" />
          <input type="file" multiple accept=".jpg,.jpeg,.png,.gif" aria-label="上传评价图片"
            :disabled="busy || form.images.length >= maxReviewImages" @change="addImages" />
          <span class="field-note" aria-live="polite">{{ uploading ? '正在上传…' : `${form.images.length}/${maxReviewImages} 张 · 单张最大 5 MB` }}</span>
          <p v-if="uploadError" class="editor-error" role="alert">{{ uploadError }}</p>
        </div>
      </el-form-item>
      <el-form-item>
        <el-checkbox v-model="form.anonymous">匿名发布</el-checkbox>
      </el-form-item>
      <p v-if="saveError" class="editor-error" role="alert">{{ saveError }}</p>
    </el-form>
    <template #footer>
      <div class="editor-actions">
        <el-button :disabled="busy" @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="uploading" @click="save">保存评价</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref } from 'vue'
import { uploadFile } from '@/api/file-upload'
import { adminReviewCreate, adminReviewUpdate } from '@/api/reviews'
import { ElMessage } from '@/utils/confirmation-service'
import ReviewImages from './ReviewImages.vue'
import ReviewReferenceSelect from './ReviewReferenceSelect.vue'
import { maxReviewImages, reviewDraft, reviewId, reviewImages, reviewPayload, reviewScores } from './service-review-model.js'

const visible = defineModel({ type: Boolean, required: true })
const props = defineProps({ row: Object })
const emit = defineEmits(['saved'])
const form = ref(reviewDraft(props.row ?? {})), formRef = ref(null)
const saving = ref(false), uploading = ref(false), saveError = ref(''), uploadError = ref('')
const busy = computed(() => saving.value || uploading.value)
const linkedOrder = computed(() => Boolean(reviewId(props.row?.orderId)))
const rules = {
  productId: [{ required: true, message: '请选择商品', trigger: 'change' }],
  playerId: [{ required: true, message: '请选择打手', trigger: 'change' }],
  rating: [{ required: true, type: 'number', min: 1, max: 5, message: '请选择 1–5 星', trigger: 'change' }],
  displayNickname: [{ validator: (_rule, value) => Boolean(props.row || form.value.userId || value.trim()), message: '请关联客户或填写展示昵称' }],
  content: [{ required: true, whitespace: true, message: '请填写评价内容', trigger: 'blur' }]
}

async function addImages(event) {
  const files = Array.from(event.target.files ?? [])
  event.target.value = ''
  if (!files.length || busy.value) return
  uploadError.value = ''
  if (files.length + form.value.images.length > maxReviewImages) {
    uploadError.value = `最多上传 ${maxReviewImages} 张评价图片。`
    return
  }
  if (files.some(file => !/\.(jpe?g|png|gif)$/i.test(file.name) || !file.size || file.size > 5 * 1024 * 1024)) {
    uploadError.value = '请选择不超过 5 MB 的 JPG、PNG 或 GIF 图片。'
    return
  }
  uploading.value = true
  const failed = []
  try {
    for (const file of files) {
      try {
        const { data } = await uploadFile(file)
        const [url] = reviewImages([data])
        if (!url) throw new Error('未收到有效图片地址')
        if (!form.value.images.includes(url)) form.value.images.push(url)
      } catch { failed.push(file.name) }
    }
    if (failed.length) uploadError.value = `上传失败：${failed.join('、')}。请重新选择失败的图片。`
  } finally { uploading.value = false }
}

async function save() {
  if (busy.value || !formRef.value) return
  saving.value = true
  saveError.value = ''
  try {
    if (!await formRef.value.validate().catch(() => false)) return
    const payload = reviewPayload(form.value, props.row)
    if (props.row) await adminReviewUpdate(props.row.id, payload)
    else await adminReviewCreate(payload)
    ElMessage.success(props.row ? '评价已更新' : '评价已新增')
    visible.value = false
    emit('saved')
  } catch (error) {
    saveError.value = error.response?.data?.msg || error.message || '保存失败，请核对后重试。'
  } finally { saving.value = false }
}
</script>

<style scoped>
.editor-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); column-gap: 16px; }
.editor-grid :deep(.el-select) { width: 100%; }
.editor-images { display: grid; gap: 6px; width: 100%; min-width: 0; }
.editor-images input { max-width: 100%; color: var(--el-text-color-regular); }
.field-note { color: var(--el-text-color-secondary); font-size: 13px; }
.editor-error { margin: 0; overflow-wrap: anywhere; color: var(--el-color-danger); }
.editor-actions { display: flex; justify-content: flex-end; gap: 8px; }
.editor-actions :deep(.el-button + .el-button) { margin-left: 0; }
:global(.el-dialog.service-review-editor .el-dialog__body) { max-height: 68vh; overflow-y: auto; }
@media (max-width: 560px) {
  .editor-grid { grid-template-columns: 1fr; }
  .editor-actions :deep(.el-button) { min-height: 44px; }
  .editor-images input { min-height: 44px; }
}
</style>
