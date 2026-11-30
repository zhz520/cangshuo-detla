<template>
  <el-dialog v-model="visible" :title="templateForm.configured ? '编辑模板映射' : '配置模板映射'" width="min(760px, 96vw)" destroy-on-close>
    <el-form label-position="top" class="dialog-form">
      <div class="form-grid three">
        <el-form-item label="接收角色"><el-input :model-value="edit?.roleLabel" disabled /></el-form-item>
        <el-form-item label="业务场景"><el-input :model-value="edit?.scenarioLabel" disabled /></el-form-item>
        <el-form-item label="状态"><el-tag type="info">{{ templateForm.templateId ? '已选模板' : '待选模板' }}</el-tag></el-form-item>
      </div>
      <el-form-item label="微信模板 ID">
        <el-select v-model="templateForm.templateId" filterable :allow-create="mode === 'DIRECT'" default-first-option clearable style="width:100%"
          :placeholder="mode === 'DIRECT' ? '选择已同步的微信模板或填写模板 ID' : '选择本公众号已同步的模板'" @change="applyCatalogMapping">
          <el-option v-for="item in catalog" :key="item.templateId" :label="`${item.title} · ${item.templateId}`" :value="item.templateId" />
        </el-select>
      </el-form-item>
      <el-alert v-if="templateForm.replaceMissing" title="原模板不在本公众号目录中，请选本号模板后保存" type="warning" :closable="false" />
      <el-alert v-if="templateForm.templateHint" :title="`授权中心建议：${templateForm.templateHint}`" type="info" :closable="false" show-icon />
      <p v-if="templateForm.example" class="template-example">默认文案例：{{ templateForm.example }}</p>
      <div class="field-heading"><span>模板参数映射</span><small>左侧填写微信模板变量，右侧选择系统数据源</small></div>
      <div v-for="(field, index) in templateForm.fields" :key="index" class="field-row">
        <el-input v-model="field.key" maxlength="64" placeholder="例如 thing1" />
        <el-select v-model="field.source" filterable clearable placeholder="系统数据源">
          <el-option-group v-for="group in sourceGroups" :key="group.label" :label="group.label">
            <el-option v-for="source in group.sources" :key="source.source" :label="`${source.label}（${source.source}）`" :value="source.source" />
          </el-option-group>
        </el-select>
        <el-button text type="danger" :disabled="templateForm.fields.length <= 1" @click="templateForm.fields.splice(index, 1)">删除</el-button>
      </div>
      <el-button plain size="small" @click="templateForm.fields.push({ key: '', source: '' })">添加参数</el-button>
      <el-form-item label="消息点击链接（选填）"><el-input v-model="templateForm.url" maxlength="2000" placeholder="https://当前客户域名/订单详情" /></el-form-item>
      <div class="form-grid">
        <el-form-item label="小程序 AppID（选填）"><el-input v-model="templateForm.miniAppId" maxlength="64" /></el-form-item>
        <el-form-item label="小程序页面路径（选填）"><el-input v-model="templateForm.miniPagepath" maxlength="200" /></el-form-item>
      </div>
      <el-checkbox v-model="templateForm.enabled">启用此场景</el-checkbox>
    </el-form>
    <template #footer><el-button @click="visible=false">取消</el-button><el-button type="primary" :loading="saving" @click="submit">保存映射</el-button></template>
  </el-dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from '@/utils/confirmation-service'
import { notificationConfigGuide } from '@/utils/notification-examples'
import { existingFieldsForTemplate, suggestWechatFields, suggestWechatTemplate } from './template-mapping'

const visible = defineModel({ type: Boolean, required: true })
const props = defineProps({
  edit: Object,
  mode: String,
  catalog: { type: /** @type {import('vue').PropType<{templateId: string, title: string, content: string}[]>} */ (Array), required: true },
  saving: Boolean
})
const emit = defineEmits(['save'])

const templateForm = ref({
  configured: false, replaceMissing: false, role: 'ADMIN', scenario: 'new_order', templateId: '',
  templateHint: '', example: '', suggestions: [], fields: [{ key: 'thing1', source: 'message' }],
  url: '', miniAppId: '', miniPagepath: '', enabled: true
})
const roleKeys = { USER: 'user', PLAYER: 'player', ADMIN: 'admin', CS: 'cs' }
const sourceGroups = computed(() => notificationConfigGuide('wechat.official.templates.admin')?.sourceGroups || [])
let mappedTemplateId = ''

/** @param {Record<string, string>} fields */
function fieldRows(fields) {
  return Object.entries(fields).map(([key, source]) => ({ key, source }))
}

// Reset on a new edit, not on a catalog poll: unsaved fields belong to this account and template.
watch(() => props.edit, edit => {
  if (!edit) return
  const { row, authority } = edit
  const { role, scenario } = row
  const guide = notificationConfigGuide(`wechat.official.templates.${roleKeys[role] || 'admin'}`)
  const event = guide?.events?.find(item => item.key === scenario)
  const replaceMissing = props.mode === 'OPEN_PLATFORM' && row.configured && !props.catalog.some(item => item.templateId === row.templateId)
  const suggested = (!row.configured || replaceMissing) && props.mode === 'OPEN_PLATFORM'
    ? suggestWechatTemplate(props.catalog, authority) : null
  const defaults = props.mode === 'OPEN_PLATFORM' ? [{ key: '', source: '' }]
    : authority?.fields && Object.keys(authority.fields).length
    ? fieldRows(authority.fields)
    : event?.fields && Object.keys(event.fields).length
    ? fieldRows(event.fields)
    : [{ key: 'thing1', source: 'message' }]
  templateForm.value = {
    configured: Boolean(row?.configured), replaceMissing, role, scenario,
    templateId: (replaceMissing ? '' : row?.templateId) || suggested?.templateId || '', templateHint: authority?.templateHint || '', example:authority?.example || '',
    suggestions: authority?.fieldSuggestions || [], fields: suggested?.fields || defaults,
    url: row?.url || '', miniAppId: row?.miniprogram?.appid || '', miniPagepath: row?.miniprogram?.pagepath || '', enabled: !row?.configured || row?.enabled !== false
  }
  mappedTemplateId = templateForm.value.templateId
  if (row?.configured && !replaceMissing && row.fields && Object.keys(row.fields).length) {
    templateForm.value.fields = fieldRows(row.fields)
  }
  if (row?.status === 'FIELDS_MISMATCH') applyCatalogMapping()
})

function applyCatalogMapping() {
  const item = props.catalog.find(row => row.templateId === templateForm.value.templateId)
  const previous = existingFieldsForTemplate(templateForm.value.templateId, mappedTemplateId, templateForm.value.fields)
  const changedTemplate = Boolean(mappedTemplateId) && mappedTemplateId !== templateForm.value.templateId
  mappedTemplateId = templateForm.value.templateId
  if (!item) {
    if (changedTemplate) templateForm.value.fields = [{ key: '', source: '' }]
    return
  }
  const rows = suggestWechatFields(item.content, templateForm.value.suggestions, previous)
  templateForm.value.fields = rows.length ? rows : [{ key: '', source: '' }]
}

function submit() {
  if (!props.edit) return
  const draft = templateForm.value
  if (!draft.templateId.trim()) return ElMessage.warning('请选择微信模板')
  if (draft.fields.some(row => !row.key.trim() || !row.source)) return ElMessage.warning('请为每个模板字段选择数据来源')
  const fields = Object.fromEntries(draft.fields.filter(row => row.key.trim() && row.source).map(row => [row.key.trim(), row.source]))
  if (!Object.keys(fields).length) return ElMessage.warning('至少配置一个模板参数')
  if (Object.keys(fields).length !== draft.fields.length) return ElMessage.warning('模板变量不能重复')
  emit('save', props.edit.accountId, {
    role: draft.role, scenario: draft.scenario, templateId: draft.templateId.trim(),
    fields, url: draft.url.trim(),
    miniprogram: draft.miniAppId.trim()
      ? { appid: draft.miniAppId.trim(), pagepath: draft.miniPagepath.trim() } : {},
    enabled: draft.enabled
  })
}
</script>

<style scoped>
.template-example { color:var(--el-text-color-secondary); line-height:1.5; }
.dialog-form { display:grid; gap:2px; }
.form-grid { display:grid; grid-template-columns:1fr 1fr; gap:12px; }
.form-grid.three { grid-template-columns:repeat(3,minmax(0,1fr)); }
.field-heading { display:flex; align-items:baseline; justify-content:space-between; margin:4px 0 8px; color:var(--el-text-color-primary); font-size:13px; font-weight:700; }
.field-heading small { color:var(--el-text-color-secondary); font-size:11px; font-weight:400; }
.field-row { display:grid; grid-template-columns:160px minmax(0,1fr) 48px; gap:8px; margin-bottom:8px; }
@media(max-width:768px) {
  .form-grid, .form-grid.three { grid-template-columns:1fr; }
  .field-row { grid-template-columns:1fr; }
}
</style>
