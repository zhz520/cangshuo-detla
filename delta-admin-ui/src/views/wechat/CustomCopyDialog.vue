<template>
  <el-dialog v-model="visible" title="编辑个性化通知文案" width="min(580px, 94vw)" destroy-on-close>
    <el-form label-position="top" class="dialog-form">
      <div class="form-grid">
        <el-form-item label="接收角色"><el-input :model-value="edit?.roleLabel" disabled /></el-form-item>
        <el-form-item label="业务场景"><el-input :model-value="edit?.scenarioLabel" disabled /></el-form-item>
      </div>
      <el-form-item label="个性化摘要模板（留空使用系统默认）">
        <el-input v-model="text" type="textarea" :rows="3" maxlength="200" show-word-limit
          placeholder="例如：【{siteName}】新订单 {orderNo}（{productName} ¥{amount}）待处理，请及时查看" />
      </el-form-item>
      <div class="placeholder-chips">
        <span class="chip-label">点击插入变量：</span>
        <el-button v-for="ph in placeholders" :key="ph.key" size="small" @click="appendPlaceholder(ph.key)">
          {{ ph.label }} {{ ph.key }}
        </el-button>
      </div>
      <div class="copy-preview">
        <span>效果预览</span>
        <p>{{ preview }}</p>
      </div>
    </el-form>
    <template #footer>
      <el-button @click="emit('reset')" :loading="saving">恢复默认</el-button>
      <el-button @click="visible=false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="emit('save', text.trim())">保存文案</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

const visible = defineModel({ type: Boolean, required: true })
const props = defineProps({
  edit: Object,
  siteName: String,
  placeholders: { type: /** @type {import('vue').PropType<{key: string, label: string}[]>} */ (Array), required: true },
  saving: Boolean
})
const emit = defineEmits(['save', 'reset'])
const text = ref('')
watch(() => props.edit, edit => { text.value = edit?.text || '' })

const preview = computed(() => {
  const tpl = text.value.trim()
  if (!tpl) return '（未自定义，将发送系统默认业务摘要）'
  return tpl
    .replaceAll('{siteName}', props.siteName || 'KK电竞')
    .replaceAll('{orderNo}', 'D202611280001')
    .replaceAll('{productName}', '双排护航')
    .replaceAll('{amount}', '68.00')
    .replaceAll('{status}', props.edit?.scenarioLabel)
    .replaceAll('{customerName}', '小张')
    .replaceAll('{playerName}', '阿哲')
    .replaceAll('{message}', '订单状态更新示例')
})
function appendPlaceholder(token) {
  if ((text.value + token).length <= 200) text.value += token
}
</script>

<style scoped>
.placeholder-chips { display:flex; flex-wrap:wrap; gap:6px; align-items:center; margin-bottom:12px; }
.chip-label { color:var(--el-text-color-secondary); font-size:12px; }
.copy-preview { padding:10px 12px; border-radius:8px; border:1px solid var(--el-border-color-lighter); background:var(--el-fill-color-lighter); }
.copy-preview span { display:block; font-size:12px; color:var(--el-text-color-secondary); margin-bottom:4px; }
.copy-preview p { margin:0; font-size:13px; color:var(--el-text-color-primary); line-height:1.5; }
.dialog-form { display:grid; gap:2px; }
.form-grid { display:grid; grid-template-columns:1fr 1fr; gap:12px; }
@media(max-width:768px) {
  .form-grid { grid-template-columns:1fr; }
}
</style>
