<template>
  <div class="page-container">
    <el-card>
      <template #header>
        <div class="card-header">
          <div>
            <h2>会员等级</h2>
            <p class="subtitle">最低等级门槛必须为 0 元，且不能重复；等级越高折扣不能变差。</p>
          </div>
          <div class="header-actions">
            <el-switch v-model="enabled" active-text="启用会员权益" aria-label="启用会员权益" :disabled="!ready || saving" />
            <el-button type="primary" :loading="saving" :disabled="!dirty" @click="save">保存配置</el-button>
          </div>
        </div>
      </template>
      <LoadFeedback shape="list" :loading="loading" :error="loadError" label="会员等级" @retry="load" />
      <template v-if="ready">
        <el-table :data="rows" row-key="id" stripe>
          <el-table-column label="等级图标" min-width="116">
            <template #default="{ row }">
              <div class="badge-cell">
                <MembershipBadge :tier="badgeFor(row)" />
                <el-button link :disabled="saving" :aria-label="'设置 ' + (row.name || '该等级') + ' 图标'" @click="editIcon(row)">设置</el-button>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="等级编码" min-width="140">
            <template #default="{ row }">
              <el-input v-model="row.code" aria-label="等级编码" maxlength="32" :disabled="saving"
                @input="row.code = String(row.code || '').toUpperCase()" />
            </template>
          </el-table-column>
          <el-table-column label="等级名称" min-width="130">
            <template #default="{ row }">
              <el-input v-model="row.name" aria-label="等级名称" maxlength="30" :disabled="saving" />
            </template>
          </el-table-column>
          <el-table-column label="累计净消费门槛（元）" min-width="175">
            <template #default="{ row }">
              <el-input-number v-model="row.minSpend" aria-label="累计净消费门槛（元）" :disabled="saving"
                :min="0" :max="100000000" :precision="2" :step="100" />
            </template>
          </el-table-column>
          <el-table-column label="折扣率" min-width="145">
            <template #default="{ row }">
              <el-input-number v-model="row.discountRate" aria-label="折扣率" :disabled="saving"
                :min="0.01" :max="1" :precision="4" :step="0.01" />
              <span class="rate-hint">{{ rateText(row.discountRate) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="72">
            <template #default="{ $index }">
              <el-button link type="danger" :disabled="saving || rows.length <= 1" @click="rows.splice($index, 1)">删除</el-button>
            </template>
          </el-table-column>
          <el-table-column label="启用" width="84">
            <template #default="{ row }">
              <el-switch v-model="row.enabled" :aria-label="'启用 ' + (row.name || '该等级')"
                :disabled="saving || (row.minSpend === 0 && row.enabled)" />
            </template>
          </el-table-column>
        </el-table>
        <el-button class="add-button" :disabled="saving || rows.length >= 20" @click="addTier">新增等级</el-button>
      </template>
    </el-card>

    <el-dialog v-model="iconDialog" append-to-body title="设置等级图标" width="min(560px, calc(100vw - 24px))"
      :close-on-click-modal="false" :close-on-press-escape="!uploadingIcon" :show-close="!uploadingIcon">
      <template v-if="iconDraft && editingRow">
        <div class="icon-preview">
          <MembershipBadge :tier="badgeFor(iconDraft)" />
          <strong>{{ editingRow.name || '等级预览' }}</strong>
        </div>
        <fieldset class="badge-fieldset" :disabled="uploadingIcon">
          <legend>经典等级图标</legend>
          <el-radio-group v-model="iconDraft.iconKey" aria-label="内置图标" class="icon-options" :disabled="uploadingIcon">
            <el-radio value="" @change="iconDraft.iconUrl = null">按等级</el-radio>
            <el-radio v-for="key in iconKeys" :key="key" :value="key" @change="iconDraft.iconUrl = null">
              <MembershipBadge :tier="{ iconKey: key }" /> {{ key.toUpperCase() }}
            </el-radio>
          </el-radio-group>
        </fieldset>
        <fieldset class="badge-fieldset" :disabled="uploadingIcon">
          <legend>高级动效徽章（20 款）</legend>
          <div class="luxury-icon-grid" role="radiogroup" aria-label="高级动效徽章">
            <button
              v-for="item in luxuryIcons"
              :key="item.key"
              type="button"
              class="luxury-icon-item"
              :class="{ 'is-active': !iconDraft.iconUrl && iconDraft.iconKey === item.key }"
              :aria-checked="!iconDraft.iconUrl && iconDraft.iconKey === item.key"
              role="radio"
              :disabled="uploadingIcon"
              @click="selectLuxuryIcon(item.key)"
            >
              <MembershipBadge :tier="{ iconKey: item.key, iconSize: 22 }" />
              <span class="luxury-icon-label">{{ item.label }}</span>
            </button>
          </div>
        </fieldset>
        <div class="upload-controls">
          <label for="membership-icon-file">自定义图片（PNG / JPG，最多 2 MB）</label>
          <input id="membership-icon-file" type="file" accept="image/png,image/jpeg" :disabled="uploadingIcon" @change="uploadIcon" />
          <span v-if="uploadingIcon" role="status">正在上传…</span>
          <el-button v-if="iconDraft.iconUrl" link :disabled="uploadingIcon" @click="iconDraft.iconUrl = null">移除自定义图片</el-button>
          <span v-if="uploadError" role="alert" class="upload-error">{{ uploadError }}</span>
        </div>
        <div class="size-controls">
          <label for="membership-icon-size">尺寸（14–40 px）</label>
          <el-input-number id="membership-icon-size" v-model="iconDraft.iconSize" :min="14" :max="40"
            :precision="0" :disabled="uploadingIcon" />
        </div>
      </template>
      <template #footer>
        <el-button :disabled="uploadingIcon" @click="iconDialog = false">取消</el-button>
        <el-button type="primary" :disabled="uploadingIcon || !iconDraft?.iconSize" @click="applyIcon">应用</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import LoadFeedback from '@/components/LoadFeedback.vue'
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import { LUXURY_BADGE_ICONS } from '@/components/membership/luxuryBadgeIcons'
import { getMembershipConfig, saveMembershipConfig, uploadMembershipIcon } from '@/api/marketing'

const iconKeys = Array.from({ length: 8 }, (_, i) => `lv${i + 1}`)
const luxuryIcons = LUXURY_BADGE_ICONS
const loading = ref(false)
const loadError = ref('')
const saving = ref(false)
const enabled = ref(false)
const rows = ref([])
const baseline = ref(null)
const iconDialog = ref(false)
const iconDraft = ref(null)
const editingRow = ref(null)
const uploadingIcon = ref(false)
const uploadError = ref('')
let nextId = 0

const sortedRows = computed(() => [...rows.value].sort((a, b) => (a.minSpend ?? Infinity) - (b.minSpend ?? Infinity)))
const ranks = computed(() => new Map(sortedRows.value.map((item, i) => [item.id, i + 1])))
const ready = computed(() => baseline.value !== null)
const snapshot = () => JSON.stringify([enabled.value, rows.value])
const dirty = computed(() => ready.value && snapshot() !== baseline.value)

function badgeFor(row) {
  return { ...row, rank: ranks.value.get(row.id) }
}

function rateText(rate) {
  if (rate == null) return ''
  return rate >= 1 ? '无折扣' : `${Number((rate * 10).toFixed(3))} 折`
}

function applyConfig(data) {
  if (!Array.isArray(data?.tiers) || !data.tiers.length) throw new Error('Invalid tier configuration')
  const automatic = new Set(data.automaticIconCodes ?? [])
  enabled.value = data.enabled === true
  rows.value = data.tiers.map(item => ({
    id: ++nextId,
    code: item.code || '',
    name: item.name || '',
    enabled: item.enabled !== false,
    minSpend: Number(item.minSpend),
    discountRate: Number(item.discountRate),
    iconKey: automatic.has(item.code) ? '' : item.iconKey || '',
    iconUrl: item.iconUrl || null,
    iconSize: item.iconSize ?? 18,
  }))
  baseline.value = snapshot()
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const { data } = await getMembershipConfig()
    applyConfig(data)
  } catch {
    loadError.value = '请重试。'
  } finally {
    loading.value = false
  }
}

function addTier() {
  let ordinal = rows.value.length + 1
  while (rows.value.some(row => row.code === `TIER_${ordinal}` || row.name === `等级 ${ordinal}`)) ordinal++
  const last = sortedRows.value[sortedRows.value.length - 1]
  rows.value.push({
    id: ++nextId, code: `TIER_${ordinal}`, name: `等级 ${ordinal}`, enabled: true,
    minSpend: Math.min((last?.minSpend ?? -500) + 500, 100000000), discountRate: last?.discountRate ?? 1,
    iconKey: '', iconUrl: null, iconSize: 18,
  })
}

function selectLuxuryIcon(key) {
  if (!iconDraft.value || uploadingIcon.value) return
  iconDraft.value.iconKey = key
  iconDraft.value.iconUrl = null
}

function editIcon(row) {
  editingRow.value = row
  iconDraft.value = { ...row }
  uploadError.value = ''
  iconDialog.value = true
}

async function uploadIcon(event) {
  const file = event.target.files?.[0]
  event.target.value = ''
  if (!file || uploadingIcon.value) return
  uploadError.value = ''
  if (!/\.(png|jpe?g)$/i.test(file.name) || !['image/png', 'image/jpeg'].includes(file.type)) {
    uploadError.value = '请选择 PNG 或 JPG 图片。'
    return
  }
  if (!file.size || file.size > 2 * 1024 * 1024) {
    uploadError.value = '图片大小须在 2 MB 以内。'
    return
  }
  uploadingIcon.value = true
  try {
    const { data } = await uploadMembershipIcon(file)
    if (typeof data !== 'string' || !data) throw new Error('No image returned')
    iconDraft.value.iconUrl = data
  } catch {
    uploadError.value = '图片上传失败，请检查文件后重试。'
  } finally {
    uploadingIcon.value = false
  }
}

function applyIcon() {
  if (!editingRow.value || !iconDraft.value || uploadingIcon.value) return
  const { iconKey, iconUrl, iconSize } = iconDraft.value
  Object.assign(editingRow.value, { iconKey, iconUrl, iconSize })
  iconDialog.value = false
}

// 按等级顺序提交整套门槛与折扣配置，消费门槛为零的基础等级必须保持启用。
async function save() {
  if (!dirty.value || saving.value) return
  if (rows.value.some(row => row.minSpend == null || row.discountRate == null)) {
    ElMessage.warning('请填写每个等级的门槛和折扣率')
    return
  }
  if (sortedRows.value.some(row => row.minSpend === 0 && !row.enabled)) {
    ElMessage.warning('基础会员等级不能停用')
    return
  }
  const tiers = sortedRows.value.map(({ code, name, minSpend, discountRate, iconKey, iconUrl, iconSize, enabled }) =>
    ({ code: code.trim(), name: name.trim(), minSpend, discountRate, iconKey: iconKey || null, iconUrl, iconSize, enabled }))
  saving.value = true
  try {
    const { data } = await saveMembershipConfig({ enabled: enabled.value, tiers })
    applyConfig(data)
    ElMessage.success('会员等级已保存')
  } catch { /* The request layer reports API errors; keep the draft. */ }
  finally {
    saving.value = false
  }
}

function warnUnload(event) {
  if (dirty.value || uploadingIcon.value) event.preventDefault()
}
onBeforeRouteLeave(async to => {
  if (to.path.endsWith('/login')) return true
  if (uploadingIcon.value || saving.value) return false
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm('离开后将丢失未保存的会员等级配置。', '有未保存的修改', {
      confirmButtonText: '放弃修改', cancelButtonText: '继续编辑', autofocus: false,
    })
    return true
  } catch { return false }
})
onMounted(() => {
  window.addEventListener('beforeunload', warnUnload)
  load()
})
onUnmounted(() => window.removeEventListener('beforeunload', warnUnload))
</script>

<style scoped>
.card-header, .header-actions, .badge-cell, .icon-preview, .size-controls {
  display: flex; align-items: center; gap: 12px; flex-wrap: wrap;
}
.card-header { justify-content: space-between; }
.card-header h2 { margin: 0; font-size: 1.125rem; }
.subtitle { margin: 6px 0 0; color: var(--el-text-color-regular); font-size: .875rem; }
.rate-hint { display: block; margin-top: 4px; color: var(--el-text-color-regular); font-size: .8125rem; }
.el-table :deep(.el-input-number) { width: 100%; }
.add-button, .badge-fieldset, .upload-controls, .size-controls { margin-top: 16px; }
.badge-fieldset { border: 1px solid var(--el-border-color); border-radius: 8px; padding: 8px 12px; }
.icon-options { display: flex; flex-wrap: wrap; gap: 4px 12px; }
.icon-options :deep(.el-radio) { margin-right: 0; min-height: 36px; }
.luxury-icon-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(92px, 1fr));
  gap: 8px;
  max-height: 210px;
  overflow-y: auto;
  padding: 2px;
}
.luxury-icon-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 8px 6px;
  border-radius: 8px;
  border: 1px solid var(--el-border-color-lighter);
  background: transparent;
  color: var(--el-text-color-regular);
  cursor: pointer;
  transition: border-color .18s ease, box-shadow .18s ease;
}
.luxury-icon-item:hover {
  border-color: var(--el-color-primary-light-5);
}
.luxury-icon-item.is-active {
  border-color: var(--el-color-primary);
  box-shadow: 0 0 0 1px var(--el-color-primary);
  color: var(--el-text-color-primary);
  font-weight: 600;
}
.luxury-icon-label { font-size: 12px; line-height: 1.2; text-align: center; }
.upload-controls { display: grid; gap: 8px; justify-items: start; }
.upload-controls input { max-width: 100%; }
.upload-error { color: var(--el-color-danger); }
</style>
