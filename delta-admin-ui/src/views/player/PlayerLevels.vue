<template>
  <div class="page-container">
    <el-card>
      <template #header>
        <PageHeader title="打手等级分类">
          <template #actions><el-button type="primary" @click="edit()">新增分类</el-button></template>
        </PageHeader>
      </template>
      <p class="tip">分类名称与图标可自定义，排序值越小越靠前。停用后，该分类及其打手会从公开目录隐藏。</p>
      <AsyncState :empty="!loading && !list.length" empty-title="暂无等级分类" empty-description="新增分类后，打手可按等级归类。" @retry="load">
        <DataTable :loading="loading" :data="list" row-key="id">
          <el-table-column label="分类名称" min-width="200">
            <template #default="{ row }">
              <span class="level-name-cell">
                <img v-if="row.iconPreset === 'custom' && row.iconUrl" :src="row.iconUrl" alt="" class="level-icon-img" />
                <svg v-else-if="presetOf(row.iconPreset)" viewBox="0 0 24 24" class="level-icon-svg" :style="{ color: presetOf(row.iconPreset).color }" aria-hidden="true">
                  <path :d="presetOf(row.iconPreset).path" fill="currentColor" />
                </svg>
                <span>{{ row.name }}</span>
              </span>
            </template>
          </el-table-column>
          <el-table-column label="涨价比例" width="120"><template #default="{ row }">{{ Number(row.priceIncreaseRate || 0) }}%</template></el-table-column>
          <el-table-column label="提现押金" width="120"><template #default="{ row }">{{ Number(row.withdrawDepositAmount || 0) ? '¥' + Number(row.withdrawDepositAmount).toFixed(2) : '无需押金' }}</template></el-table-column>
          <el-table-column prop="sortOrder" label="排序" width="100" />
          <el-table-column label="状态" width="110"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? '启用' : '停用' }}</el-tag></template></el-table-column>
          <el-table-column label="抢单图形验证码" width="150"><template #default="{ row }">{{ row.grabCaptchaRequired === 0 ? '免验证' : '需要验证' }}</template></el-table-column>
          <el-table-column label="操作" width="180"><template #default="{ row }"><el-button link type="primary" @click="edit(row)">编辑</el-button><el-button link type="danger" @click="remove(row)">删除</el-button></template></el-table-column>
        </DataTable>
      </AsyncState>
    </el-card>

    <el-dialog v-model="visible" :title="form.id ? '编辑等级分类' : '新增等级分类'" width="560px">
      <el-form label-width="92px">
        <FormSection title="基础信息" description="名称、图标和排序决定该等级在公开目录中的展示效果。">
          <el-form-item label="名称"><el-input v-model="form.name" maxlength="30" placeholder="如九转仙蛊、金牌打手、魔王护" /></el-form-item>
          <el-form-item label="排序"><el-input-number v-elastic-count v-model="form.sortOrder" :min="0" :max="99999" :precision="0" /></el-form-item>
          <el-form-item label="启用"><el-switch v-model="form.status" :active-value="1" :inactive-value="0" /></el-form-item>
        </FormSection>

        <FormSection title="等级图标" description="可从系统内置的 16 款专属徽章图标中直接选择，或上传自定义图片（建议 1:1 透明 PNG/SVG，128×128 px）。">
          <el-form-item label="图标来源">
            <el-radio-group v-model="iconMode" @change="onIconModeChange">
              <el-radio value="none">不展示图标</el-radio>
              <el-radio value="builtin">内置图标（16 款）</el-radio>
              <el-radio value="custom">自定义图片</el-radio>
            </el-radio-group>
          </el-form-item>

          <el-form-item v-if="iconMode === 'builtin'" label="选择图标">
            <div class="icon-picker-grid">
              <button
                v-for="item in PLAYER_LEVEL_ICON_PRESETS"
                :key="item.key"
                type="button"
                class="icon-pick-btn"
                :class="{ active: form.iconPreset === item.key }"
                @click="form.iconPreset = item.key"
              >
                <svg viewBox="0 0 24 24" class="level-icon-svg" :style="{ color: item.color }" aria-hidden="true">
                  <path :d="item.path" fill="currentColor" />
                </svg>
                <span>{{ item.label }}</span>
              </button>
            </div>
          </el-form-item>

          <el-form-item v-if="iconMode === 'custom'" label="自定义图片">
            <div class="custom-icon-box">
              <ImageUpload v-model="form.iconUrl" />
              <el-input v-model="form.iconUrl" maxlength="512" clearable placeholder="或直接填写 /file/... 或 https://... 图片地址" />
            </div>
          </el-form-item>

          <el-form-item v-if="iconMode !== 'none'" label="效果预览">
            <div class="level-preview-chip">
              <img v-if="iconMode === 'custom' && form.iconUrl" :src="form.iconUrl" alt="" class="level-icon-img" />
              <svg v-else-if="presetOf(form.iconPreset)" viewBox="0 0 24 24" class="level-icon-svg" :style="{ color: presetOf(form.iconPreset).color }" aria-hidden="true">
                <path :d="presetOf(form.iconPreset).path" fill="currentColor" />
              </svg>
              <span>{{ form.name.trim() || '等级名称预览' }}</span>
            </div>
          </el-form-item>
        </FormSection>

        <FormSection title="计价与规则" description="涨价、提现押金和抢单验证仅作用于该等级打手。">
          <el-form-item label="涨价比例">
            <el-input-number v-model="form.priceIncreaseRate" :min="0" :max="100" :precision="2" /><span class="unit">%</span>
            <div class="tip-inline">商品100元，涨价10%后为110元；0表示不涨价。</div>
          </el-form-item>
          <el-form-item label="提现押金">
            <el-input-number v-model="form.withdrawDepositAmount" :min="0" :max="1000000" :precision="2" /><span class="unit">元</span>
            <div class="tip-inline">仅在“注册免押金、提现前补交”模式下生效；0表示该等级提现也无需押金。</div>
          </el-form-item>
          <el-form-item label="抢单验证">
            <el-radio-group v-model="form.grabCaptchaRequired">
              <el-radio :value="0">免验证</el-radio>
              <el-radio :value="1">需要图形验证码</el-radio>
            </el-radio-group>
            <div class="tip-inline">免验证后，该等级打手接单不再弹出图形验证码；打手管理里的个人设置优先于等级设置。</div>
          </el-form-item>
        </FormSection>
      </el-form>
      <template #footer><el-button @click="visible = false">取消</el-button><el-button type="primary" :loading="saving" @click="save">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { vElasticCount } from '@/utils/elastic-count.js'
import { ref, reactive, onMounted } from 'vue'
import { toast, confirmAction } from '@/utils/feedback'
import { playerLevelList, playerLevelCreate, playerLevelUpdate, playerLevelDelete } from '@/api/business'
import { PLAYER_LEVEL_ICON_PRESETS, getPlayerLevelIconPreset } from '@/utils/player-level-icons'
import PageHeader from '@/components/PageHeader.vue'
import FormSection from '@/components/FormSection.vue'
import AsyncState from '@/components/AsyncState.vue'
import DataTable from '@/components/DataTable.vue'
import ImageUpload from '@/components/ImageUpload.vue'

const list = ref([]), loading = ref(false), visible = ref(false), saving = ref(false), original = ref(null)
const iconMode = ref('none')
const form = reactive({
  id: null, name: '', sortOrder: 10, status: 1, grabCaptchaRequired: 1,
  priceIncreaseRate: 0, withdrawDepositAmount: 0, iconPreset: '', iconUrl: ''
})

const presetOf = key => getPlayerLevelIconPreset(key)

onMounted(load)
async function load() {
  loading.value = true
  try { list.value = (await playerLevelList()).data || [] } finally { loading.value = false }
}

function edit(row) {
  original.value = row ? { ...row } : null
  const preset = row?.iconPreset || ''
  const url = row?.iconUrl || ''
  Object.assign(form, row ? {
    id: row.id, name: row.name, sortOrder: row.sortOrder, status: row.status,
    grabCaptchaRequired: row.grabCaptchaRequired ?? 1,
    priceIncreaseRate: Number(row.priceIncreaseRate || 0),
    withdrawDepositAmount: Number(row.withdrawDepositAmount || 0),
    iconPreset: preset, iconUrl: url
  } : {
    id: null, name: '', sortOrder: 10, status: 1, grabCaptchaRequired: 1,
    priceIncreaseRate: 0, withdrawDepositAmount: 0, iconPreset: '', iconUrl: ''
  })
  iconMode.value = preset === 'custom' && url ? 'custom' : preset ? 'builtin' : 'none'
  visible.value = true
}

function onIconModeChange(mode) {
  if (mode === 'none') {
    form.iconPreset = ''
    form.iconUrl = ''
  } else if (mode === 'builtin') {
    if (!presetOf(form.iconPreset)) form.iconPreset = PLAYER_LEVEL_ICON_PRESETS[0].key
    form.iconUrl = ''
  } else {
    form.iconPreset = 'custom'
  }
}

async function save() {
  if (!form.name.trim()) return toast.warning('请输入分类名称')
  if (!Number.isFinite(form.priceIncreaseRate) || !Number.isFinite(form.withdrawDepositAmount)) return toast.warning('请输入有效的涨价比例和提现押金')
  if (iconMode.value === 'custom' && !String(form.iconUrl || '').trim()) return toast.warning('请上传或填写自定义图标地址')
  saving.value = true
  try {
    const data = {
      name: form.name.trim(),
      sortOrder: form.sortOrder,
      status: form.status,
      grabCaptchaRequired: form.grabCaptchaRequired,
      priceIncreaseRate: form.priceIncreaseRate,
      withdrawDepositAmount: form.withdrawDepositAmount,
      iconPreset: iconMode.value === 'none' ? '' : (iconMode.value === 'custom' ? 'custom' : form.iconPreset),
      iconUrl: iconMode.value === 'custom' ? String(form.iconUrl || '').trim() : ''
    }
    if (form.id && original.value && Number(form.grabCaptchaRequired) === Number(original.value.grabCaptchaRequired)) delete data.grabCaptchaRequired
    if (form.id) await playerLevelUpdate(form.id, data); else await playerLevelCreate(data)
    toast.success('已保存'); visible.value = false; load()
  } finally { saving.value = false }
}

async function remove(row) {
  if (!(await confirmAction(`删除「${row.name}」？分类下仍有打手时无法删除，可改为停用。`, '删除分类'))) return
  await playerLevelDelete(row.id); toast.success('已删除'); load()
}
</script>

<style scoped>
.tip { color: var(--el-text-color-secondary); font-size: 13px; margin: 0 0 20px; line-height: 1.7; }
.unit { margin-left: 8px; color: var(--el-text-color-regular); }
.tip-inline { width: 100%; margin: 8px 0 0; color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; }
.level-name-cell { display: inline-flex; align-items: center; gap: 7px; font-weight: 500; }
.level-icon-svg { width: 18px; height: 18px; flex: none; background: transparent; }
.level-icon-img { width: 18px; height: 18px; object-fit: contain; flex: none; background: transparent; }
.icon-picker-grid {
  display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; width: 100%;
}
.icon-pick-btn {
  display: inline-flex; align-items: center; gap: 6px; padding: 7px 10px;
  border-radius: 10px; border: 1px solid var(--app-border);
  background: var(--app-surface); color: var(--app-text); font-size: 12px; cursor: pointer;
  transition: border-color .16s ease, box-shadow .16s ease, transform .14s ease;
}
.icon-pick-btn:hover { border-color: var(--app-primary); }
.icon-pick-btn.active {
  border-color: var(--app-primary);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--app-primary) 14%, transparent);
  font-weight: 600;
}
.custom-icon-box { display: grid; gap: 8px; width: 100%; }
.level-preview-chip {
  display: inline-flex; align-items: center; gap: 6px; padding: 5px 12px;
  border-radius: 999px; border: 1px solid var(--app-border);
  background: var(--app-surface); color: var(--app-text); font-size: 13px; font-weight: 600;
}
</style>
