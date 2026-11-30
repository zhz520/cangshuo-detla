<template>
  <div class="page-container">
    <el-card>
      <template #header>
        <div class="notice-heading">
          <span>公告管理</span>
          <div class="notice-policy">
            <label for="notice-repeat">{{ repeatLabel }}</label>
            <el-switch id="notice-repeat" :aria-label="repeatLabel" :model-value="popupSetting?.configValue === 'true'"
              :disabled="configState !== 'ready'" :loading="configState === 'saving'" @change="syncPopupSetting" />
            <span role="status" class="notice-policy-status">{{ configMessage }}</span>
            <el-button v-if="configState === 'error'" link type="primary" aria-label="重新读取弹窗设置"
              @click="syncPopupSetting()">重新读取</el-button>
          </div>
          <el-button type="primary" @click="openDialog(null, $event)">新增</el-button>
        </div>
      </template>
      <el-table :data="list" v-loading="loading" stripe>
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="title" label="标题" />
        <el-table-column prop="type" label="类型" width="120" />
        <el-table-column prop="status" label="状态" width="100"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? '已发布' : '草稿' }}</el-tag></template></el-table-column>
        <el-table-column prop="popupDisplay" label="首页弹窗" width="100"><template #default="{ row }"><el-tag :type="row.popupDisplay === 1 ? 'warning' : 'info'" size="small">{{ row.popupDisplay === 1 ? '展示' : '不展示' }}</el-tag></template></el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="180" />
        <el-table-column label="操作" width="180">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDialog(row, $event)">编辑</el-button>
            <el-button v-if="row.status === 1" link type="success" :loading="pushing.has(row.id)" @click="handlePush(row.id)">推送</el-button>
            <el-popconfirm title="确认删除？" @confirm="handleDelete(row.id)"><template #reference><el-button link type="danger">删除</el-button></template></el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="total" v-model:page="query.pageNum" v-model:limit="query.pageSize" @pagination="fetchData" />
    </el-card>
    <el-dialog v-model="dialogVisible" :title="editingId == null ? '新增公告' : '编辑公告'"
      class="notice-editor-dialog" modal-class="notice-editor-overlay" width="min(820px, 100%)"
      align-center append-to-body destroy-on-close :close-on-click-modal="!submitting"
      :close-on-press-escape="!submitting" :show-close="!submitting" @closed="restoreOpener">
      <el-form ref="formRef" :model="form" :rules="rules" :label-position="isNarrow ? 'top' : 'left'"
        label-width="80px" @submit.prevent>
        <el-form-item label="标题" prop="title"><el-input v-model="form.title" /></el-form-item>
        <el-form-item label="类型"><el-select v-model="form.type" placeholder="选择类型"><el-option label="系统公告" value="system" /><el-option label="活动公告" value="activity" /></el-select></el-form-item>
        <el-form-item label="内容" prop="content"><RichTextEditor v-model="form.content" /></el-form-item>
        <el-form-item label="状态"><el-switch v-model="form.status" aria-label="发布公告" :active-value="1" :inactive-value="0" active-text="发布" inactive-text="草稿" /></el-form-item>
        <el-form-item label="首页弹窗">
          <el-switch v-model="form.popupDisplay" aria-label="在首页弹窗展示" :active-value="1" :inactive-value="0" active-text="展示" inactive-text="不展示" />
          <p class="notice-policy-hint">已发布的公告在同一弹窗内翻页，站内切页不重弹。关闭「{{ repeatLabel }}」时，关闭弹窗后，本浏览器会跳过本批未更新的公告。</p>
        </el-form-item>
        <p v-if="submitError" role="alert">{{ submitError }}</p>
      </el-form>
      <template #footer>
        <el-button :disabled="submitting" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getNoticeList, addNotice, updateNotice, deleteNotice, pushNotice, getSysConfigList, batchUpdateSysConfig } from '@/api/system'
import Pagination from '@/components/Pagination.vue'
import RichTextEditor from '@/components/RichTextEditor.vue'
import { useResponsive } from '@/utils/responsive'

const { isNarrow } = useResponsive()
const loading = ref(false), list = ref([]), total = ref(0)
const query = reactive({ pageNum: 1, pageSize: 10 })
let listRequest = 0, disposed = false

async function fetchData() {
  const request = ++listRequest
  loading.value = true
  try {
    const res = await getNoticeList({ ...query })
    if (request !== listRequest) return
    list.value = res.data.records
    total.value = Number(res.data.total)
  } catch { /* The shared read feedback offers a page retry. */ }
  finally { if (request === listRequest) loading.value = false }
}

const repeatLabel = '刷新首页时重复弹出'
const popupSetting = ref(null), configState = ref('idle'), configMessage = ref('')
// A retry is always a read. A write stays locked through read-back; never replay
// an uncertain PUT or let an earlier visit publish feedback in the next view.
async function syncPopupSetting(value) {
  const write = typeof value === 'boolean'
  if (disposed || !['idle', 'error', 'ready'].includes(configState.value)) return
  if (write && (configState.value !== 'ready' || !popupSetting.value)) return
  const row = popupSetting.value
  try {
    if (write) {
      configState.value = 'saving'
      configMessage.value = '正在保存…'
      await batchUpdateSysConfig([{ ...row, configValue: String(value) }])
      if (disposed) return
    }
    configState.value = 'reading'
    configMessage.value = write ? '正在核对设置…' : '正在读取设置…'
    popupSetting.value = null
    const { data } = await getSysConfigList({ silent: true, dedupe: false })
    if (disposed) return
    const current = Array.isArray(data) && data.find(item => item?.configKey === 'notice.popup_every_visit')
    if (current?.id == null || !['true', 'false'].includes(current.configValue)) {
      configState.value = 'error'
      configMessage.value = current ? '弹窗设置无效' : '未找到弹窗设置'
      return
    }
    popupSetting.value = current
    configState.value = 'ready'
    configMessage.value = ''
    if (write) {
      if (current.configValue === String(value)) ElMessage.success('弹窗设置已保存')
      else ElMessage.warning('回读值与提交值不同，已显示当前设置')
    }
  } catch {
    if (disposed) return
    popupSetting.value = null
    configState.value = 'error'
    configMessage.value = write ? '未能确认保存结果' : '弹窗设置读取失败'
  }
}

function editableFields(row) {
  return { title: row?.title ?? '', type: row?.type ?? 'system', content: row?.content ?? '',
    status: row?.status ?? 1, popupDisplay: row?.popupDisplay ?? 0 }
}
const form = ref(editableFields())
const rules = { title: [{ required: true, message: '请输入标题', trigger: 'blur' }], content: [{ required: true, message: '请输入内容', trigger: 'blur' }] }
const dialogVisible = ref(false), editingId = ref(null), submitting = ref(false), formRef = ref(null), submitError = ref('')
let opener
function openDialog(row, event) {
  if (submitting.value) return
  opener = event.currentTarget
  editingId.value = row?.id ?? null
  form.value = editableFields(row)
  submitError.value = ''
  dialogVisible.value = true
}
function restoreOpener() {
  const focused = document.activeElement
  if (opener?.isConnected && (focused === document.body || focused?.closest('.notice-editor-dialog'))) opener.focus({ preventScroll: true })
}
async function handleSubmit() {
  if (submitting.value || !dialogVisible.value) return
  submitting.value = true
  submitError.value = ''
  try {
    if (!await formRef.value.validate().catch(() => false) || disposed) return
    const payload = { ...form.value }
    if (editingId.value == null) await addNotice(payload)
    else await updateNotice({ ...payload, id: editingId.value })
    if (disposed) return
    ElMessage.success('公告已保存')
    dialogVisible.value = false
    await fetchData()
  } catch {
    if (!disposed) submitError.value = '未能确认保存结果，请核对公告列表。'
  } finally { submitting.value = false }
}
async function handleDelete(id) {
  await deleteNotice(id)
  if (!disposed) { ElMessage.success('删除成功'); await fetchData() }
}
const pushing = reactive(new Set())
async function handlePush(id) {
  if (pushing.has(id)) return
  pushing.add(id)
  try { await pushNotice(id); if (!disposed) ElMessage.success('推送成功') }
  finally { pushing.delete(id) }
}
onMounted(() => { fetchData(); syncPopupSetting() })
onBeforeUnmount(() => { disposed = true; ++listRequest })
</script>

<style scoped>
.notice-heading { display: grid; grid-template-columns: 1fr auto auto; align-items: center; gap: 8px 16px; }
.notice-heading > span { font-weight: 600; }
.notice-policy { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 8px; min-width: 0; }
.notice-policy label, .notice-policy-status, .notice-policy-hint { color: var(--el-text-color-regular); font-size: 13px; }
.notice-policy-status:empty { display: none; }
.notice-policy-hint { flex-basis: 100%; margin: 4px 0 0; line-height: 1.6; }
@media (max-width: 600px) {
  .notice-heading { grid-template-columns: 1fr auto; }
  .notice-heading > .el-button { grid-column: 2; grid-row: 1; }
  .notice-policy { grid-column: 1 / -1; grid-row: 2; }
  .notice-heading :is(.el-button, .el-switch) { min-height: 44px; }
}
</style>

<style>
/* Keep the existing Element dialog, focus trap, themes and visual-viewport
   variables. Only this teleported card overrides the shared top-aligned margin. */
.notice-editor-overlay .el-overlay-dialog {
  box-sizing: border-box;
  align-items: center;
  justify-content: center;
  padding: calc(12px + var(--app-safe-top)) calc(12px + var(--app-safe-right)) calc(12px + var(--app-safe-bottom)) calc(12px + var(--app-safe-left));
}
.notice-editor-overlay .notice-editor-dialog {
  display: flex;
  flex-direction: column;
  max-width: 100%;
  max-height: 100%;
  margin: 0 !important;
  padding: 0;
  overflow: hidden;
}
.notice-editor-dialog .el-dialog__header, .notice-editor-dialog .el-dialog__footer { flex: none; }
.notice-editor-dialog .el-dialog__body { min-height: 0; overflow: auto; overscroll-behavior: contain; }
.notice-editor-dialog .el-dialog__footer { display: flex; justify-content: flex-end; gap: 8px; }
.notice-editor-dialog .el-dialog__footer .el-button + .el-button { margin-left: 0; }
@media (max-width: 600px) {
  .notice-editor-dialog .el-dialog__footer .el-button { flex: 1; min-height: 44px; }
  .notice-editor-dialog .toolbar .el-button-group { display: flex; flex-wrap: wrap; }
}
</style>
