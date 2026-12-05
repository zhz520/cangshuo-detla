<template>
  <section class="media-library" aria-label="媒体库">
    <header class="media-toolbar">
      <h1 v-if="!h5">媒体库</h1>
      <el-tag v-if="readOnly" effect="plain" type="info">演示账号仅可查看</el-tag>
      <div v-if="canWrite" class="media-actions">
        <el-button type="primary" :disabled="busy" @click="start('upload')">上传图片</el-button>
        <el-button :disabled="busy || loading || maintenanceActive" @click="start('inventory')">同步磁盘</el-button>
        <el-button :disabled="busy || loading || maintenanceActive" @click="start('maintenanceCompress')">一键全量压缩</el-button>
        <el-button v-if="canDelete" :disabled="busy || loading || maintenanceActive" @click="start('cleanup')">清理无引用图片</el-button>
      </div>
    </header>

    <section v-if="canWrite && (maintenanceJob || maintenanceError)" class="media-maintenance" aria-label="媒体维护进度">
      <template v-if="maintenanceJob">
        <strong>{{ maintenanceName }} · {{ maintenanceLabel }}</strong>
        <progress :value="maintenanceJob.total > 0 || !maintenanceActive ? maintenanceJob.percent : undefined" max="100"
          :aria-label="maintenanceName + '进度'" />
        <span>已扫描 {{ maintenanceJob.scanned }} / {{ maintenanceJob.total }} 张 · {{ maintenanceJob.percent }}%</span>
        <span>同步 {{ maintenanceJob.indexed }} · 压缩 {{ maintenanceJob.compressed }} · 删除 {{ maintenanceJob.deleted }} ·
          跳过 {{ maintenanceJob.skipped }} · 释放 {{ formatSize(maintenanceJob.freedBytes) }}</span>
        <el-button v-if="maintenanceActive" plain :disabled="stopPending" @click="stopTask">
          {{ stopPending ? '正在停止' : '停止任务' }}
        </el-button>
      </template>
      <span v-if="maintenanceError || maintenanceJob?.error" role="alert">{{ maintenanceError || maintenanceJob.error }}</span>
    </section>
    <dl v-if="summary" class="media-summary" aria-label="媒体概览">
      <div><dt>已索引图片</dt><dd>{{ summary.totalCount.toLocaleString('zh-CN') }} 张</dd></div>
      <div><dt>已索引占用</dt><dd>{{ formatSize(summary.totalBytes) }}</dd></div>
    </dl>
    <form class="media-filters" aria-label="筛选图片" @submit.prevent="search">
      <label class="media-field">搜索图片
        <input v-model.trim="keyword" type="search" placeholder="名称或路径" maxlength="120" :disabled="busy" />
      </label>
      <label class="media-field">保留状态
        <select v-model="pinFilter" :disabled="busy" @change="search">
          <option value="">全部</option>
          <option value="true">已保留</option>
          <option value="false">未保留</option>
        </select>
      </label>
      <label class="media-field">排序
        <select v-model="sort" :disabled="busy" @change="search">
          <option value="created_desc">最新上传</option>
          <option value="size_desc">从大到小</option>
          <option value="size_asc">从小到大</option>
        </select>
      </label>
      <details class="media-date-filter">
        <summary>上传日期</summary>
        <label class="media-field">开始日期
          <input v-model="createdFrom" :max="createdTo || undefined" type="date" :disabled="busy" />
        </label>
        <label class="media-field">结束日期
          <input v-model="createdTo" :min="createdFrom || undefined" type="date" :disabled="busy" />
        </label>
      </details>
      <el-button native-type="submit" :disabled="busy || invalidDateRange">搜索</el-button>
      <GridListToggle admin v-if="records.length" v-model="view" />
    </form>

    <LoadFeedback :shape="records.length ? undefined : view" :loading="loading" :error="readError" label="媒体库" @retry="load" />
    <div v-if="canWrite && selectableRows.length" class="media-selection">
      <label class="media-check">
        <input type="checkbox" :checked="allSelected" :indeterminate="selectedOnPage > 0 && !allSelected"
          :disabled="busy || loading" @change="selectPage($event.target.checked)" />
        选择本页图片
      </label>
      <div v-if="selectedRows.length" class="media-actions">
        <span role="status">已选 {{ selectedRows.length }} 张</span>
        <el-button :disabled="busy || loading || maintenanceActive || !selectedCompressible.length" @click="start('compress', selectedCompressible)">批量压缩</el-button>
        <el-button v-if="canDelete" type="danger" plain :disabled="busy || loading"
          @click="start('deleteBatch', selectedRows)">批量删除</el-button>
      </div>
    </div>
    <ul v-if="records.length" ref="container" class="media-grid" :data-view="view" aria-label="图片列表" :aria-busy="loading">
      <li v-for="row in records" :key="row.id" :data-morph-key="row.id" class="media-card">
        <button type="button" class="media-thumbnail" data-morph-cover :aria-label="'预览 ' + row.name" @click="start('preview', [row])">
          <img v-if="tilePreview(row)" :src="tilePreview(row)" alt="" loading="lazy" decoding="async"
            @error="failedPreviews.add($event.target.getAttribute('src'))" />
          <span v-else>无可用预览</span>
        </button>
        <div class="media-card-body">
          <div class="media-name">
            <label v-if="canWrite && (canDelete || row.compressAllowed)" class="media-check">
              <input type="checkbox" :aria-label="'选择 ' + row.name" :checked="selected.has(row.id)"
                :disabled="busy || loading" @change="selectRow(row, $event.target.checked)" />
              <strong>{{ row.name }}</strong>
            </label>
            <strong v-else>{{ row.name }}</strong>
            <el-tag v-if="row.pinned" effect="plain" size="small">已保留</el-tag>
            <el-tag v-else-if="row.retention === 'GRACE_PERIOD'" effect="plain" type="info" size="small">保护期</el-tag>
          </div>
          <p class="media-meta">{{ row.width }} × {{ row.height }} · {{ formatSize(row.sizeBytes) }}<template v-if="row.source === 'HISTORICAL'"> · 历史图片</template></p>
          <div class="media-actions">
            <el-button :disabled="busy || !canonicalMediaPath(row.path)" @click="copyUrl(row)">复制链接</el-button>
            <el-button :disabled="busy || loading" @click="start('references', [row])">查引用</el-button>
            <template v-if="canWrite">
              <el-button :disabled="busy || loading" @click="start('rename', [row])">改名</el-button>
              <el-button v-if="row.source === 'MANAGED'" :disabled="busy || loading" @click="start('replace', [row])">替换</el-button>
              <el-button v-if="row.compressAllowed" :disabled="busy || loading" @click="start('compress', [row])">压缩</el-button>
              <el-button :disabled="busy || loading" @click="start('pin', [row])">{{ row.pinned ? '取消保留' : '保留' }}</el-button>
              <el-button v-if="canDelete" type="danger" plain :disabled="busy || loading" @click="start('delete', [row])">删除</el-button>
            </template>
          </div>
        </div>
      </li>
    </ul>
    <p v-else-if="!loading && !readError" class="media-empty" role="status">未找到图片</p>
    <nav v-if="records.length || pageCount > 1" class="media-actions media-pagination" aria-label="媒体分页">
      <el-button :disabled="busy || loading || page === 1" @click="changePage(page - 1)">上一页</el-button>
      <span aria-live="polite">{{ page }} / {{ pageCount }}</span>
      <label class="media-field">
        每页张数
        <select v-model.number="pageSize" :disabled="busy || loading" @change="changePage(1)">
          <option v-for="size in [24, 60, 120]" :key="size" :value="size">{{ size }}</option>
        </select>
      </label>
      <el-button :disabled="busy || loading || page >= pageCount" @click="changePage(page + 1)">下一页</el-button>
    </nav>

    <el-dialog v-model="dialogOpen" :title="dialogTitle" width="min(580px, calc(100% - 28px))"
      align-center append-to-body destroy-on-close :close-on-click-modal="false" :close-on-press-escape="!busy"
      :show-close="!busy" class="media-dialog" :data-presentation="action === 'preview' ? 'media' : undefined" @closed="resetDialog">
      <div class="media-dialog-content">
        <template v-if="action === 'preview' && target">
          <img v-if="preview(target) && !failedPreviews.has(preview(target))" :src="preview(target)" :alt="target.name"
            class="media-full-preview" @error="failedPreviews.add($event.target.getAttribute('src'))" />
          <p v-else role="status">无可用预览</p>
        </template>
        <label v-if="action === 'link'" class="media-field">
          原始链接
          <input :value="linkToCopy" readonly @focus="$event.target.select()" />
        </label>
        <template v-if="action === 'upload' || action === 'replace'">
          <p v-if="action === 'replace'"><strong>{{ target?.name }}</strong>：请选择相同格式的图片。原始链接不变；外部 CDN 和浏览器缓存不一定立即刷新。</p>
          <label class="media-field">
            选择图片
            <input type="file" :accept="acceptedTypes" :disabled="busy" :multiple="action === 'upload'" @change="chooseFiles($event.target.files)" />
          </label>
          <label v-if="action === 'upload'" class="media-check">
            <input v-model="uploadPinned" type="checkbox" :disabled="busy" />锁定保留
          </label>
          <progress v-if="action === 'upload' && busy && uploadFiles.length" :value="uploadProgress" max="100" aria-label="上传进度" />
          <p v-if="action === 'upload' && uploadFiles.length" role="status">
            已选择 {{ uploadFiles.length }} 张<span v-if="busy"> · 已处理 {{ uploadedCount }} / {{ uploadFiles.length }}</span>
          </p>
          <p v-if="fileError" class="media-warning" role="alert">{{ fileError }}</p>
        </template>
        <form v-if="action === 'rename'" @submit.prevent="submit">
          <label class="media-field">
            显示名称
            <input v-model="displayName" type="text" required :disabled="busy" />
          </label>
          <p v-if="nameError" class="media-warning" role="alert">{{ nameError }}</p>
        </form>
        <p v-if="action === 'pin'">
          {{ target?.pinned ? '取消保留后，此图片可再次成为清理候选。' : '保留此图片，使其不进入清理候选。' }}
        </p>
        <p v-if="action === 'compress'">压缩 {{ targets.length }} 张图片，保留原始链接。外部 CDN 和浏览器缓存不一定立即刷新。</p>
        <template v-if="action === 'delete' || action === 'deleteBatch'">
          <p v-if="action === 'delete'">删除「{{ target?.name }}」？系统将先检查引用。</p>
          <p v-else>删除已选 {{ targets.length }} 张图片？系统将批量检查引用。</p>
          <p>删除后无法恢复。</p>
        </template>
        <template v-if="action === 'deleteResult' || action === 'forceDelete'">
          <p v-if="action === 'deleteResult'" role="status">{{ resultSummary }}</p>
          <p v-else class="media-warning">这些图片正在使用。删除后，原有引用可能无法显示，且无法恢复。</p>
          <ul v-if="visibleBlocked.length" class="media-results" aria-label="删除受限图片">
            <li v-for="item in visibleBlocked" :key="item.id">
              <strong>{{ item.name }}</strong>
              <p>{{ item.message }}<template v-if="item.referenceCount > 0">（{{ item.referenceCount }} 处）</template></p>
              <ul v-if="item.references?.length" aria-label="引用位置">
                <li v-for="ref in item.references" :key="ref.table + '.' + ref.column">{{ ref.table }}.{{ ref.column }}</li>
              </ul>
            </li>
          </ul>
          <label v-if="action === 'forceDelete'" class="media-field">
            输入「强制删除」确认
            <input ref="forceInput" v-model="forceText" type="text" autocomplete="off" :disabled="busy" />
          </label>
        </template>
        <p v-if="maintenanceActions[action]">{{ maintenanceActions[action].description }}</p>
        <template v-if="action === 'references'">
          <p><strong>{{ target?.name }}</strong></p>
          <LoadFeedback :loading="referenceLoading" :error="referenceError" label="引用" @retry="loadReferences" />
          <p v-if="references" class="media-warning" role="status">{{ referenceMessage }}</p>
          <ul v-if="references?.references?.length" class="media-results" aria-label="引用位置">
            <li v-for="reference in references.references" :key="reference.table + '.' + reference.column">
              {{ reference.table }}.{{ reference.column }}
            </li>
          </ul>
        </template>
        <template v-if="action === 'result'">
          <p role="status">{{ resultSummary }}</p>
          <ul v-if="reports.length" class="media-results" aria-label="未完成项">
            <li v-for="item in reports" :key="item.id">
              <strong>{{ item.name }}</strong>
              <p>{{ item.message }}</p>
            </li>
          </ul>
        </template>
        <p v-if="dialogError" class="media-warning" role="alert">{{ dialogError }}</p>
      </div>
      <template #footer>
        <div class="media-actions media-dialog-footer">
          <el-button :disabled="busy" @click="dialogOpen = false">{{ isMutation ? '取消' : '关闭' }}</el-button>
          <el-button v-if="action === 'deleteResult' && canDelete && forceable.length" type="danger" plain :disabled="busy"
            @click="prepareForce">继续强制删除</el-button>
          <el-button v-if="isMutation" :type="deleteActions.includes(action) || action === 'cleanup' ? 'danger' : 'primary'" :loading="busy"
            :disabled="!canSubmit" @click="submit">{{ submitLabel }}</el-button>
        </div>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, nextTick, onMounted, onScopeDispose, ref } from 'vue'
import GridListToggle from '../../../../contracts/GridListToggle.vue'
import { useGridListView } from '@/composables/useGridListView'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { compressMedia, deleteMedia, deleteMediaBatch, getMediaReferences, getMediaMaintenance, listMedia, maintainMedia, stopMediaMaintenance, pinMedia, renameMedia, replaceMedia, uploadMedia } from '@/api/media-library'
import LoadFeedback from '@/components/LoadFeedback.vue'
import { useLoadTask } from '@/composables/useLoadTask'
import { canonicalMediaPath, mediaPreviewUrl } from '@/utils/media-preview'
import { isDemoSession } from '@/utils/staff-permissions'

const props = defineProps({ readOnly: Boolean })
const { container, view } = useGridListView()
const route = useRoute()
const h5 = computed(() => route.meta.h5Alias)
const keyword = ref(''), pinFilter = ref(''), page = ref(1), pageSize = ref(24)
const sort = ref('created_desc'), createdFrom = ref(''), createdTo = ref('')
const invalidDateRange = computed(() => Boolean(createdFrom.value && createdTo.value && createdFrom.value > createdTo.value))
let applied = {}, disposed = false, referenceRequest, pollingTimer, statusRequest
onScopeDispose(() => {
  disposed = true
  referenceRequest?.abort()
  statusRequest?.abort()
  clearTimeout(pollingTimer)
})

function message(error) {
  const response = error?.response
  if (response?.status === 403 || error?.code === 403) return '没有权限执行此操作'
  return response?.data?.msg || (error?.code === 'ECONNABORTED' ? '请求超时，请先刷新核对结果' : error?.message) || '操作失败'
}
const { data, loading, error: readError, run } = useLoadTask(async () => {
  try {
    const { data } = await listMedia({ ...applied, page: page.value, size: pageSize.value })
    return data
  } catch (error) { throw new Error(message(error)) }
})
const records = computed(() => data.value?.records || [])
const summary = computed(() => data.value?.summary)
const readOnly = computed(() => props.readOnly || isDemoSession() || data.value?.readOnly === true)
const canWrite = computed(() => data.value?.readOnly === false && !readOnly.value && !readError.value)
const canDelete = computed(() => canWrite.value && data.value?.deletionEnabled === true)
const deleteBatchSize = 2000
const pageCount = computed(() => Math.max(1, Math.ceil((data.value?.total || 0) / pageSize.value)))
const selected = ref(new Map())
const selectableRows = computed(() => records.value.filter(row => canDelete.value || row.compressAllowed === true))
const selectedRows = computed(() => [...selected.value.values()])
const selectedCompressible = computed(() => selectedRows.value.filter(row => row.compressAllowed === true))
const selectedOnPage = computed(() => selectableRows.value.filter(row => selected.value.has(row.id)).length)
const allSelected = computed(() => selectableRows.value.length > 0 && selectedOnPage.value === selectableRows.value.length)
const failedPreviews = ref(new Set())
// Also cover consecutive edits within one backend timestamp tick.
const latestWrites = ref(new Map())

async function load() {
  await run()
  if (!disposed && !loading.value && !readError.value && page.value > pageCount.value) {
    page.value = pageCount.value
    await run()
  }
}
function search() {
  if (busy.value || invalidDateRange.value) return
  applied = {
    keyword: keyword.value || undefined,
    pinned: pinFilter.value === '' ? undefined : pinFilter.value === 'true',
    sort: sort.value,
    createdFrom: createdFrom.value || undefined,
    createdTo: createdTo.value || undefined
  }
  selected.value.clear()
  changePage(1)
}
function changePage(value) {
  page.value = value
  load()
}
function selectRow(row, checked) {
  if (checked) selected.value.set(row.id, row)
  else selected.value.delete(row.id)
}
function selectPage(checked) {
  for (const row of selectableRows.value) selectRow(row, checked)
}
function preview(row, width) {
  const url = mediaPreviewUrl(row.path, row.previewUrl, width, row.updatedAt)
  const latest = Math.max(latestWrites.value.get(row.id) || 0, inventoryPreviewRevision.value)
  return url && latest ? url + (url.includes('?') ? '&' : '?') + 'r=' + latest : url
}
function tilePreview(row) {
  for (const width of [320, undefined]) {
    const url = preview(row, width)
    if (url && !failedPreviews.value.has(url)) return url
  }
  return ''
}
function formatSize(bytes) {
  if (bytes >= 1024 * 1024) return (bytes / (1024 * 1024)).toFixed(1) + ' MB'
  if (bytes >= 1024) return (bytes / 1024).toFixed(1) + ' KB'
  return bytes + ' B'
}

const dialogOpen = ref(false), action = ref(''), targets = ref([]), file = ref(null), busy = ref(false)
const uploadFiles = ref([]), uploadedCount = ref(0), uploadFraction = ref(0)
const uploadProgress = computed(() => Math.floor((uploadedCount.value + uploadFraction.value) * 100 / (uploadFiles.value.length || 1)))
const maintenanceJob = ref(null), maintenanceError = ref(''), stopPending = ref(false)
const maintenanceActive = computed(() => ['QUEUED', 'RUNNING'].includes(maintenanceJob.value?.status))
const maintenanceName = computed(() => ({ daily: '每日媒体维护', inventory: '同步磁盘', compress: '一键全量压缩', cleanup: '清理无引用图片' })[maintenanceJob.value?.action])
const maintenanceLabel = computed(() => ({ QUEUED: '排队中', RUNNING: '运行中', DONE: '已完成', STOPPED: '已停止', FAILED: '失败' })[maintenanceJob.value?.status])
const uploadPinned = ref(false)
const displayName = ref('')
const dialogError = ref(''), linkToCopy = ref(''), reports = ref([]), resultSummary = ref('')
const references = ref(null), referenceError = ref(''), referenceLoading = ref(false)
const blocked = ref([]), forceText = ref(''), deletionKind = ref('')
const forceInput = ref(null)
const inventoryPreviewRevision = ref(0)
const target = computed(() => targets.value[0])
const deleteActions = ['delete', 'deleteBatch', 'forceDelete']
const maintenanceActions = {
  inventory: { key: 'inventory', title: '同步磁盘', description: '将磁盘上的图片同步到媒体库索引，不删除原图。' },
  maintenanceCompress: { key: 'compress', title: '一键全量压缩', description: '压缩符合条件的库存图片，保留原始链接。外部缓存不一定立即刷新。' },
  cleanup: { key: 'cleanup', title: '清理无引用图片', description: '仅清理可确认无引用、未保留且已过保护期的图片。删除后无法恢复。' }
}
const titles = { upload: '上传图片', rename: '修改显示名称', replace: '替换图片', pin: '设置保留', compress: '压缩图片', references: '图片引用',
  delete: '删除图片', deleteBatch: '批量删除图片', deleteResult: '删除结果', forceDelete: '强制删除确认',
  result: '处理结果', preview: '图片预览', link: '复制原始链接' }
const dialogTitle = computed(() => titles[action.value] || maintenanceActions[action.value]?.title || '')
const submitLabel = computed(() => ({ upload: '上传', rename: '保存', replace: '确认替换', compress: '确认压缩',
  delete: '确认删除', deleteBatch: '确认删除', forceDelete: '确认强制删除',
  inventory: '开始同步', maintenanceCompress: '开始压缩', cleanup: '确认清理',
  pin: target.value?.pinned ? '取消保留' : '确认保留' })[action.value])
const isMutation = computed(() => canWrite.value && Boolean(submitLabel.value) &&
  (!(deleteActions.includes(action.value) || action.value === 'cleanup') || canDelete.value))
const forceable = computed(() => blocked.value.filter(item => item.complete === true &&
  item.referenceCount > 0 && isKnownReferenceReason(item.reason)))
const visibleBlocked = computed(() => action.value === 'forceDelete' ? forceable.value : blocked.value)
const trimmedName = computed(() => displayName.value.trim())
const nameError = computed(() => {
  if ([...trimmedName.value].length > 200) return '显示名称最多 200 字'
  if (/[\/\\\p{Cc}\p{Cf}]/u.test(trimmedName.value)) return '显示名称不能包含路径分隔符或控制字符'
  return ''
})
const extensions = { 'image/jpeg': ['jpg', 'jpeg'], 'image/png': ['png'], 'image/gif': ['gif'] }
const acceptedExtensions = computed(() => action.value === 'replace' ? extensions[target.value?.mime] || [] : ['jpg', 'jpeg', 'png', 'gif'])
const acceptedTypes = computed(() => acceptedExtensions.value.map(ext => '.' + ext).join(','))
const fileError = computed(() => {
  if (!file.value) return ''
  if (!file.value.size || file.value.size > 10 * 1024 * 1024) return '请选择 10 MiB 以内的非空图片'
  if (!acceptedExtensions.value.includes(file.value.name.split('.').pop()?.toLowerCase())) {
    return action.value === 'replace' ? '替换图片必须与原图格式相同' : '仅支持 JPEG、PNG 或 GIF 图片'
  }
  return ''
})
const canSubmit = computed(() => isMutation.value && !busy.value &&
  (action.value !== 'upload' || uploadFiles.value.length > 0) &&
  (action.value !== 'replace' || (Boolean(file.value) && !fileError.value)) &&
  (!maintenanceActions[action.value] || !maintenanceActive.value) &&
  (action.value !== 'forceDelete' || (forceable.value.length > 0 && forceText.value === '强制删除')) &&
  (action.value !== 'deleteBatch' || (targets.value.length > 0)) &&
  (action.value !== 'rename' || (trimmedName.value && trimmedName.value !== target.value?.name && !nameError.value)))
const referenceMessage = computed(() => {
  const result = references.value
  if (!result) return ''
  if (result.complete === false || result.reason === 'SCAN_INCOMPLETE') return '引用扫描未完成，已禁止删除'
  if (isKnownReferenceReason(result.reason) || isKnownReferenceReason(result.status)) return '检测到引用，普通删除将被拒绝'
  if (result.complete === true && result.deleteAllowed === true) return '未发现引用；删除时会重新检查'
  return '尚无法确认全部引用，已禁止删除'
})
function start(kind, rows = []) {
  if (busy.value || (!canWrite.value && !['preview', 'link', 'references'].includes(kind))) return
  if (loading.value && !['preview', 'link'].includes(kind)) return
  if ((deleteActions.includes(kind) || kind === 'cleanup') && !canDelete.value) return
  if (kind === 'deleteBatch' && !rows.length) return
  if (maintenanceActions[kind] && maintenanceActive.value) return
  if (kind === 'replace' && rows[0]?.source !== 'MANAGED') return
  if (kind === 'compress' && (!rows.length || rows.some(row => row.compressAllowed !== true))) return
  resetDialog()
  action.value = kind
  targets.value = rows
  if (kind === 'rename') displayName.value = target.value.name
  if (kind === 'delete' || kind === 'deleteBatch') deletionKind.value = kind
  dialogOpen.value = true
  if (kind === 'references') loadReferences()
}
function resetDialog() {
  referenceRequest?.abort()
  referenceRequest = undefined
  references.value = null
  referenceError.value = ''
  referenceLoading.value = false
  file.value = null
  uploadFiles.value = []
  uploadedCount.value = 0
  uploadFraction.value = 0
  uploadPinned.value = false
  displayName.value = ''
  dialogError.value = ''
  reports.value = []
  blocked.value = []
  forceText.value = ''
  deletionKind.value = ''
  resultSummary.value = ''
}
async function loadReferences() {
  if (!target.value || referenceLoading.value) return
  const request = new AbortController()
  referenceRequest = request
  referenceError.value = ''
  referenceLoading.value = true
  try {
    const { data } = await getMediaReferences(target.value.id, request.signal)
    if (!request.signal.aborted) references.value = data
  } catch (error) {
    if (!request.signal.aborted) referenceError.value = message(error)
  } finally {
    if (!request.signal.aborted) referenceLoading.value = false
  }
}
async function copyUrl(row) {
  const path = canonicalMediaPath(row.path)
  if (!path) return
  const url = new URL(path, window.location.origin).href
  try {
    await navigator.clipboard.writeText(url)
    if (!disposed) ElMessage.success('已复制原始链接')
  } catch {
    if (disposed) return
    linkToCopy.value = url
    start('link')
  }
}
const compressionReasons = {
  WITHIN_LIMIT: '已符合体积上限',
  ANIMATED_OR_GIF: '保留动图或 GIF，不压缩',
  INPUT_TOO_LARGE: '原图过大，不压缩',
  TARGET_UNREACHABLE: '保留原格式时无法达到目标体积',
  NO_SAFE_REDUCTION: '无法在保留原格式的同时缩小体积'
}
async function compressSelection() {
  let changed = 0, skipped = 0, failed = 0, stopped = ''
  const details = []
  // One image at a time: protect memory and don't replay an uncertain write.
  for (const row of targets.value) {
    if (disposed) return
    if (!canWrite.value) { stopped = '权限已变更'; break }
    try {
      const { data } = await compressMedia(row.id)
      if (disposed) return
      if (data?.changed === true) {
        changed++
        latestWrites.value.set(row.id, Date.now())
      } else if (data?.changed === false) {
        skipped++
        details.push({ ...row, message: compressionReasons[data.reason] || '未改动原图' })
      } else {
        failed++
        details.push({ ...row, message: '无法确认压缩结果，请刷新核对' })
        stopped = '结果未确认'
        break
      }
    } catch (error) {
      if (disposed) return
      failed++
      details.push({ ...row, message: message(error) })
      const status = error?.response?.status || error?.code
      if ((!error?.response && !error?.requestHandled) || ![400, 404, 409, 422].includes(status)) {
        stopped = '请刷新核对结果'
        break
      }
    }
  }
  const remaining = targets.value.length - changed - skipped - failed
  reports.value = details
  resultSummary.value = `已压缩 ${changed} 张，跳过 ${skipped} 张，失败 ${failed} 张` +
    (remaining ? `，未处理 ${remaining} 张：${stopped}` : '')
  action.value = 'result'
}
function isKnownReferenceReason(reason) {
  return reason === 'REFERENCED' || reason === 'REFERENCES_FOUND'
}
function prepareForce() {
  if (!canDelete.value || !forceable.value.length || busy.value) return
  forceText.value = ''
  dialogError.value = ''
  action.value = 'forceDelete'
  nextTick(() => forceInput.value?.focus())
}
function blockedItem(item, row) {
  const reason = item?.reason || item?.status
  const label = ({ PINNED: '图片已保留', GRACE_PERIOD: '图片处于保护期', NOT_FOUND: '图片不存在',
    FILE_CHANGED: '原图已变化，请刷新后核对' })[reason] || (item?.complete === false ? '引用扫描未完成，已禁止删除'
    : isKnownReferenceReason(reason) ? '检测到引用，普通删除已被拒绝'
      : reason === 'UNKNOWN' ? '尚无法确认全部引用' : '无法确认删除结果')
  return { ...item, reason, id: row.id, name: row.name, message: label }
}
// 按服务端逐项结果区分已删除和被阻止的媒体；强制确认仅处理被列为可强制删除的项。
async function deleteSelection(kind) {
  const forced = kind === 'forceDelete'
  const rows = forced ? forceable.value : targets.value
  let rejected = [], deletedCount = 0
  if (deletionKind.value === 'delete') {
    const [row] = rows
    try {
      const { data } = await deleteMedia(row.id, forced)
      if (data?.status !== 'DELETED') throw new Error('无法确认删除结果，请刷新核对')
      deletedCount = 1
    } catch (error) {
      if (error?.response?.status !== 409) throw error
      rejected = [blockedItem(error.response.data?.data, row)]
    }
  } else {
    for (let offset = 0; offset < rows.length && !disposed; offset += deleteBatchSize) {
      const batch = rows.slice(offset, offset + deleteBatchSize)
      const { data } = await deleteMediaBatch(batch.map(row => row.id), forced)
      if (!Array.isArray(data?.deleted) || !Array.isArray(data?.blocked)) throw new Error('无法确认删除结果，请刷新核对')
      const deleted = new Set(data.deleted)
      const blockedById = new Map(data.blocked.map(item => [item.id, item]))
      rejected.push(...batch.filter(row => !deleted.has(row.id)).map(row => blockedItem(blockedById.get(row.id), row)))
      deletedCount += batch.filter(row => deleted.has(row.id)).length
    }
  }
  if (disposed) return
  // A failed forced request must not offer another bypass from stale evidence.
  blocked.value = forced ? rejected.map(item => ({ ...item, complete: false })) : rejected
  resultSummary.value = `已删除 ${deletedCount} 张，未删除 ${rejected.length} 张`
  action.value = 'deleteResult'
}
function chooseFiles(files) {
  if (action.value === 'upload') uploadFiles.value = Array.from(files || [])
  else file.value = files?.[0] || null
}
async function uploadSelection() {
  const failures = []
  for (const [index, image] of uploadFiles.value.entries()) {
    if (disposed) return
    let error
    if (!image.size || image.size > 10 * 1024 * 1024) error = '请选择 10 MiB 以内的非空图片'
    else if (!acceptedExtensions.value.includes(image.name.split('.').pop()?.toLowerCase())) error = '仅支持 JPEG、PNG 或 GIF 图片'
    else {
      try {
        await uploadMedia(image, uploadPinned.value, event => {
          if (event.total) uploadFraction.value = Math.min(1, event.loaded / event.total)
        })
      } catch (failure) { error = message(failure) }
    }
    if (error) failures.push({ id: index, name: image.name, message: error })
    uploadFraction.value = 0
    uploadedCount.value++
  }
  if (disposed) return
  reports.value = failures
  resultSummary.value = `上传成功 ${uploadedCount.value - failures.length} 张，失败 ${failures.length} 张`
  action.value = 'result'
}
function receiveMaintenance(job) {
  const previous = maintenanceJob.value
  maintenanceJob.value = job || null
  if (!job || previous?.id !== job.id || !maintenanceActive.value) stopPending.value = false
  if (!job || maintenanceActive.value) return false
  const newTerminalState = previous?.id !== job.id || previous?.status !== job.status
  if (newTerminalState && job.compressed > 0) inventoryPreviewRevision.value = Date.now()
  return newTerminalState
}
function schedulePolling() {
  clearTimeout(pollingTimer)
  if (!disposed && canWrite.value) pollingTimer = setTimeout(refreshMaintenance, 1000)
}
async function refreshMaintenance() {
  if (disposed || !canWrite.value) return
  statusRequest?.abort()
  const current = new AbortController()
  statusRequest = current
  try {
    const { data } = await getMediaMaintenance(current.signal)
    if (disposed || statusRequest !== current) return
    maintenanceError.value = ''
    if (receiveMaintenance(data)) await load()
    if (maintenanceActive.value) schedulePolling()
  } catch (error) {
    if (disposed || statusRequest !== current) return
    maintenanceError.value = message(error)
    schedulePolling()
  } finally {
    if (statusRequest === current) statusRequest = undefined
  }
}
async function stopTask() {
  if (!maintenanceActive.value || stopPending.value) return
  stopPending.value = true
  try {
    await stopMediaMaintenance(maintenanceJob.value.id)
    if (!disposed) schedulePolling()
  } catch (error) {
    if (!disposed) {
      stopPending.value = false
      maintenanceError.value = message(error)
      schedulePolling()
    }
  }
}
// 媒体维护由服务端异步执行；取得任务编号后才切换到状态轮询。
async function runMaintenance(kind, ids) {
  statusRequest?.abort()
  statusRequest = undefined
  clearTimeout(pollingTimer)
  const { data } = await maintainMedia(maintenanceActions[kind].key, ids)
  if (disposed) return
  if (!data?.id) throw new Error('无法确认任务是否启动，请刷新核对')
  maintenanceError.value = ''
  if (receiveMaintenance(data)) await load()
  dialogOpen.value = false
  schedulePolling()
}
async function submit() {
  if (!canSubmit.value) return
  const kind = action.value, row = target.value
  busy.value = true
  dialogError.value = ''
  try {
    if (kind === 'upload') await uploadSelection()
    else if (kind === 'rename') await renameMedia(row.id, trimmedName.value)
    else if (kind === 'replace') await replaceMedia(row.id, file.value)
    else if (kind === 'pin') await pinMedia(row.id, !row.pinned)
    else if (kind === 'compress') {
      if (targets.value.length > 1) {
        await runMaintenance('maintenanceCompress', targets.value.map(item => item.id))
        selected.value.clear()
        return
      }
      await compressSelection()
    }
    else if (deleteActions.includes(kind)) await deleteSelection(kind)
    else if (maintenanceActions[kind]) {
      await runMaintenance(kind)
      return
    }
    if (disposed) return
    if (kind === 'upload') page.value = 1
    if (kind === 'replace') latestWrites.value.set(row.id, Date.now())
    selected.value.clear()
    if (['rename', 'replace', 'pin'].includes(kind)) {
      dialogOpen.value = false
      ElMessage.success(({ rename: '显示名称已更新', replace: '图片已替换', pin: '保留状态已更新' })[kind])
    }
    await load()
  } catch (error) {
    if (disposed) return
    dialogError.value = message(error)
    if (deleteActions.includes(kind) || maintenanceActions[kind]) {
      blocked.value = []
      if (maintenanceActions[kind]) schedulePolling()
          resultSummary.value = '无法确认完整结果，已重新读取列表'
      action.value = deleteActions.includes(kind) ? 'deleteResult' : 'result'
      selected.value.clear()
      await load()
    }
  } finally {
    if (!disposed) busy.value = false
  }
}
onMounted(async () => {
  await load()
  await refreshMaintenance()
})
</script>

<style scoped>
.media-library { display: grid; gap: 16px; min-width: 0; color: var(--app-text); }
.media-toolbar, .media-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; min-width: 0; }
.media-toolbar { justify-content: space-between; }
.media-toolbar:empty { display: none; }
.media-maintenance {
  display: grid; gap: 8px; justify-items: start; padding: 12px;
  border: 1px solid var(--app-border); border-radius: var(--h5-radius, 12px);
  background: var(--app-surface); overflow-wrap: anywhere;
}
.media-maintenance progress, .media-dialog-content progress { width: 100%; accent-color: var(--app-primary); }
.media-toolbar h1 { margin: 0; font-size: 1.25rem; font-weight: 650; }
.media-summary { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 8px; margin: 0; }
.media-summary > div { padding: 12px; border-radius: var(--h5-radius, 12px); background: var(--app-surface); }
.media-summary dt { font-size: .875rem; color: var(--el-text-color-secondary); }
.media-summary dd { margin: 4px 0 0; font-weight: 650; overflow-wrap: anywhere; }
.media-filters, .media-selection { display: flex; gap: 12px; align-items: end; flex-wrap: wrap; }
.media-filters .layout-switch { align-self:flex-end; }
.media-date-filter { min-width: 0; }
.media-date-filter summary { cursor: pointer; line-height: 32px; }
.media-date-filter .media-field { margin-top: 6px; }
.media-selection { justify-content: space-between; align-items: center; min-width: 0; }
.media-field { display: grid; gap: 6px; min-width: 0; color: var(--app-text); font-size: .875rem; }
.media-field:has([type=search]) { flex: 1 1 200px; max-width: 360px; }
.media-field :is(input,select) {
  box-sizing: border-box; width: 100%; min-height: 32px; min-width: 0; padding: 0 10px;
  border: 1px solid var(--app-border); border-radius: var(--h5-control-radius, 8px);
  color: var(--app-text); background: var(--app-surface); font: inherit;
}
.media-field input::placeholder { color: var(--el-text-color-secondary); }
.media-grid {
  display: grid; grid-template-columns: repeat(auto-fill,minmax(min(100%,276px),1fr));
  gap: 12px; list-style: none; margin: 0; padding: 0;
}
.media-grid[data-view=list] { grid-template-columns: minmax(0,1fr); }
.media-grid[data-view=list] .media-card { display: grid; grid-template-columns: clamp(64px,18%,148px) minmax(0,1fr); align-items: center; }
.media-grid[data-view=list] .media-thumbnail { aspect-ratio: 1; border-radius: inherit; }
.media-card {
  min-width: 0; border: 1px solid var(--app-border); border-radius: var(--h5-radius, 12px);
  background: var(--app-surface);
}
.media-thumbnail {
  width: 100%; aspect-ratio: 16 / 9; display: grid; place-items: center; overflow: hidden;
  padding: 0; border: 0; border-radius: inherit; border-end-start-radius: 0; border-end-end-radius: 0;
  color: var(--el-text-color-secondary); background: var(--app-surface-soft); cursor: pointer; font: inherit;
}
.media-thumbnail img { width: 100%; height: 100%; object-fit: contain; min-height: 0; }
.media-thumbnail:active { opacity: .8; }
.media-card-body { display: grid; gap: 8px; padding: 12px; min-width: 0; }
.media-name { display: flex; align-items: start; justify-content: space-between; gap: 8px; min-width: 0; }
.media-name strong { min-width: 0; overflow-wrap: anywhere; line-height: 1.4; }
.media-check { display: flex; align-items: center; align-self: start; gap: 8px; min-height: 32px; min-width: 0; cursor: pointer; }
.media-check input { width: 1rem; height: 1rem; flex: none; margin: 0; accent-color: var(--app-primary); cursor: pointer; }
.media-check:has(input:disabled), .media-check input:disabled { cursor: default; }
.media-meta, .media-empty { margin: 0; color: var(--el-text-color-secondary); }
.media-meta { font-size: .875rem; }
.media-empty { text-align: center; padding: 32px 12px; }
.media-pagination { justify-content: center; }
.media-dialog-content { display: grid; gap: 12px; overflow-wrap: anywhere; }
.media-dialog-content p { margin: 0; line-height: 1.5; }
.media-results { margin: 0; padding-inline-start: 20px; max-height: min(40vh,260px); overflow-y: auto; }
.media-results > li + li { margin-top: 8px; }
.media-dialog-footer { justify-content: end; }
.media-full-preview { max-width: 100%; max-height: min(58vh,520px); width: 100%; object-fit: contain; }
.media-warning {
  padding: 10px 12px; border-radius: 8px; background: var(--el-color-warning-light-9); color: var(--app-text);
}
.media-actions :deep(.el-button) { margin: 0; }
.media-library :is(input,select,button):focus-visible { outline: 2px solid var(--app-primary); outline-offset: 2px; }
:global(html[data-admin-shell="h5"] :is(.media-library,.media-dialog) .media-field :is(input,select)) { font-size: 1rem; }
:global(html[data-admin-shell="h5"] :is(.media-library,.media-dialog) :is(.media-field input,.media-field select,.media-check,.el-button)) { min-height: 44px; }
:global(html[data-admin-shell="h5"] .media-date-filter summary) { line-height: 44px; }
</style>
