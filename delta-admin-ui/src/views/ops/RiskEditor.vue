<template>
  <el-dialog :model-value="true" :title="title" width="min(440px, 94vw)" append-to-body
    :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy" @close="cancel">
    <form :id="formId" class="risk-editor" @submit.prevent="save">
      <p v-if="row">打手 #{{ row.playerId }}<template v-if="mode === 'review'"> · 事件 #{{ row.id }}</template></p>
      <label v-if="mode === 'add'">打手 ID<input v-model.trim="form.playerId" inputmode="numeric" pattern="[1-9][0-9]*" maxlength="19" required></label>
      <label v-if="mode === 'review'">复核结论<select v-model="form.status" required>
        <option value="" disabled>请选择结论</option><option v-for="choice in reviewChoices" :key="choice.value" :value="choice.value">{{ choice.label }}</option>
      </select></label>
      <label v-if="mode === 'add' || mode === 'edit'">到期时间（北京时间，最长 30 天）<input v-model="form.expiresAt" type="datetime-local" required></label>
      <label v-if="mode !== 'remove'">{{ mode === 'review' ? '复核说明' : '白名单原因' }}
        <textarea v-model.trim="form.note" rows="3" maxlength="240" required></textarea>
      </label>
      <p v-else>移除后，这条白名单不再标记后续事件。已有事件的白名单标记和复核状态不变。</p>
      <p v-if="error" role="alert" class="field-error">{{ error }}</p>
    </form>
    <template #footer>
      <el-button :disabled="busy" @click="cancel">取消</el-button>
      <el-button :type="mode === 'remove' ? 'danger' : 'primary'" :form="formId" native-type="submit" :loading="busy">{{ action }}</el-button>
    </template>
  </el-dialog>
</template>
<script setup>
import { computed, reactive, ref } from 'vue'
import { reviewChoices, riskPayload } from './risk-model'
import { readError } from './topic-model'
const props = defineProps({ mode: String, row: Object, submit: { type: Function, required: true } })
const emit = defineEmits(['close', 'saved'])
const busy = ref(false), error = ref(''), formId = 'grab-risk-editor-form'
const title = computed(() => ({ review: '复核风险事件', add: '添加限时白名单', edit: '调整白名单期限', remove: '移除白名单' })[props.mode])
const action = computed(() => ({ review: '提交复核', add: '保存白名单', edit: '保存期限', remove: '确认移除' })[props.mode])
const form = reactive({ playerId: String(props.row?.playerId ?? ''), status: '', note: props.mode === 'edit' ? props.row.reason : '',
  expiresAt: props.mode === 'edit' ? String(props.row.expiresAt).replace(' ', 'T').slice(0, 16) : '' })
function cancel() { if (!busy.value) emit('close') }
async function save() {
  if (busy.value) return
  busy.value = true
  try {
    error.value = ''
    await props.submit(props.mode, props.row, riskPayload(props.mode, form))
    emit('saved')
  } catch (e) { error.value = readError(e) }
  finally { busy.value = false }
}
</script>
