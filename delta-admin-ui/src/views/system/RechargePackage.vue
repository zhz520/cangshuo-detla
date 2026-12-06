<template>
  <div class="page-container">
    <el-card>
      <template #header>
        <div class="card-header">
          <div>
            <span>余额充值套餐</span>
            <span class="header-tip">支持 10 档内置尊享视觉特效与安全自定义样式代码，实时同步前端 3D 卡片与档位展示</span>
          </div>
          <div class="header-actions">
            <el-button @click="addPackage">新增套餐</el-button>
            <el-button type="primary" :loading="saving" @click="save">保存配置</el-button>
          </div>
        </div>
      </template>

      <div v-if="packages.length" class="preview-strip">
        <div
          v-for="(row, idx) in packages"
          :key="row.id || idx"
          class="rc-card preview-card"
          :class="{ 'is-disabled': !row.enabled }"
          :data-effect="row.effectPreset || 'pearl-mist'"
          :data-rc-scope="`adm-${idx}`"
          @click="openEffectEditor(row, idx)"
        >
          <div class="rc-sheen" aria-hidden="true" />
          <div class="rc-top">
            <span class="rc-name">{{ row.name || '充值套餐' }}</span>
            <span v-if="row.badgeText" class="rc-badge">{{ row.badgeText }}</span>
          </div>
          <strong class="rc-amount">¥{{ Number(row.amount || 0).toFixed(2) }}</strong>
          <small class="rc-bonus">
            {{ Number(row.bonus || 0) > 0 ? `到账 ¥${total(row)} · 赠 ¥${Number(row.bonus).toFixed(2)}` : `到账 ¥${total(row)}` }}
          </small>
          <span v-if="row.subtitle" class="rc-sub">{{ row.subtitle }}</span>
          <span class="rc-preset-tag">{{ presetLabel(row.effectPreset) }}</span>
        </div>
      </div>

      <el-table v-loading="loading" :data="packages" border>
        <el-table-column label="套餐名称" min-width="150">
          <template #default="{ row }"><el-input v-model="row.name" placeholder="如：畅玩套餐" /></template>
        </el-table-column>
        <el-table-column label="充值金额（元）" width="145">
          <template #default="{ row }"><el-input-number v-model="row.amount" :min="0.01" :precision="2" :controls="false" /></template>
        </el-table-column>
        <el-table-column label="赠送金额（元）" width="145">
          <template #default="{ row }"><el-input-number v-model="row.bonus" :min="0" :precision="2" :controls="false" /></template>
        </el-table-column>
        <el-table-column label="到账" width="110">
          <template #default="{ row }"><span class="total">¥{{ total(row) }}</span></template>
        </el-table-column>
        <el-table-column label="档位视觉特效" min-width="210">
          <template #default="{ row }">
            <el-select v-model="row.effectPreset" placeholder="选择档位特效" style="width: 100%">
              <el-option v-for="preset in RECHARGE_EFFECT_PRESETS" :key="preset.id" :label="preset.name" :value="preset.id">
                <div class="preset-opt">
                  <span class="preset-dot" :style="{ background: preset.swatch }" />
                  <span>{{ preset.name }}</span>
                </div>
              </el-option>
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="角标 / 卖点" min-width="170">
          <template #default="{ row }">
            <div class="meta-inputs">
              <el-input v-model="row.badgeText" maxlength="16" placeholder="角标如：热销 / 尊享" />
              <el-input v-model="row.subtitle" maxlength="40" placeholder="副标题卖点（选填）" />
            </div>
          </template>
        </el-table-column>
        <el-table-column label="排序" width="95">
          <template #default="{ row }"><el-input-number v-model="row.sort" :min="1" :precision="0" :controls="false" /></template>
        </el-table-column>
        <el-table-column label="状态" width="84">
          <template #default="{ row }"><el-switch v-model="row.enabled" /></template>
        </el-table-column>
        <el-table-column label="操作" width="140" :fixed="isCompact ? false : 'right'">
          <template #default="{ row, $index }">
            <el-button link type="primary" @click="openEffectEditor(row, $index)">特效/代码</el-button>
            <el-button link type="danger" @click="removePackage($index)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!loading && packages.length === 0" description="暂无充值套餐，请新增" />
    </el-card>

    <el-dialog v-model="editorOpen" title="档位视觉特效与自定义代码" width="min(760px, 94vw)">
      <div v-if="editingRow" class="effect-editor">
        <div class="editor-preview-box">
          <div
            class="rc-card preview-card large"
            :data-effect="editingRow.effectPreset || 'pearl-mist'"
            data-rc-scope="adm-editor"
          >
            <div class="rc-sheen" aria-hidden="true" />
            <div class="rc-top">
              <span class="rc-name">{{ editingRow.name || '充值套餐' }}</span>
              <span v-if="editingRow.badgeText" class="rc-badge">{{ editingRow.badgeText }}</span>
            </div>
            <strong class="rc-amount">¥{{ Number(editingRow.amount || 0).toFixed(2) }}</strong>
            <small class="rc-bonus">
              {{ Number(editingRow.bonus || 0) > 0 ? `到账 ¥${total(editingRow)} · 赠 ¥${Number(editingRow.bonus).toFixed(2)}` : `到账 ¥${total(editingRow)}` }}
            </small>
            <span v-if="editingRow.subtitle" class="rc-sub">{{ editingRow.subtitle }}</span>
          </div>
        </div>

        <div class="preset-grid">
          <button
            v-for="preset in RECHARGE_EFFECT_PRESETS"
            :key="preset.id"
            type="button"
            class="preset-tile"
            :class="{ active: editingRow.effectPreset === preset.id }"
            @click="editingRow.effectPreset = preset.id"
          >
            <span class="preset-swatch" :style="{ background: preset.swatch }" />
            <div>
              <strong>{{ preset.name }}</strong>
              <small>{{ preset.desc }}</small>
            </div>
          </button>
        </div>

        <div class="editor-fields">
          <el-input v-model="editingRow.badgeText" maxlength="16" placeholder="角标文字（如：主推 / 旗舰尊享）" />
          <el-input v-model="editingRow.subtitle" maxlength="40" placeholder="档位卖点说明（如：解锁高阶充赠礼遇）" />
        </div>

        <div class="custom-css-box">
          <div class="custom-css-head">
            <strong>自定义特效 CSS 代码（选填，安全沙箱隔离）</strong>
            <el-button link type="primary" @click="insertTemplate">填入示例模板</el-button>
          </div>
          <el-input
            v-model="editingRow.customCss"
            type="textarea"
            :rows="6"
            maxlength="2000"
            show-word-limit
            placeholder="支持 CSS 变量（--rc-bg, --rc-border, --rc-text, --rc-accent, --rc-glow）或 .rc-card 样式规则；禁止 HTML、url()、@import 与脚本"
          />
          <p v-if="editorCssError" class="css-error">{{ editorCssError }}</p>
        </div>
      </div>
      <template #footer>
        <el-button @click="editorOpen = false">完成</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { useResponsive } from '@/utils/responsive'
import { computed, onBeforeUnmount, onMounted, ref, watchEffect } from 'vue'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import { getRechargePackages, updateRechargePackages } from '@/api/system'
import {
  CUSTOM_CSS_TEMPLATE,
  RECHARGE_EFFECT_PRESETS,
  buildScopedPreviewCss,
  validateCustomCss
} from '@/utils/recharge-effects'

const { isCompact } = useResponsive()

const loading = ref(false)
const saving = ref(false)
const packages = ref([])
const editorOpen = ref(false)
const editingIndex = ref(-1)
const editingRow = computed(() => (editingIndex.value >= 0 ? packages.value[editingIndex.value] : null))
const editorCssError = computed(() => validateCustomCss(editingRow.value?.customCss || ''))

let styleEl = null
watchEffect(() => {
  if (typeof document === 'undefined') return
  const rules = []
  packages.value.forEach((row, idx) => {
    const css = buildScopedPreviewCss(`adm-${idx}`, row.customCss)
    if (css) rules.push(css)
  })
  if (editingRow.value) {
    const css = buildScopedPreviewCss('adm-editor', editingRow.value.customCss)
    if (css) rules.push(css)
  }
  if (!styleEl) {
    styleEl = document.createElement('style')
    styleEl.setAttribute('data-recharge-preview', '1')
    document.head.appendChild(styleEl)
  }
  styleEl.textContent = rules.join('\n')
})
onBeforeUnmount(() => {
  styleEl?.remove()
  styleEl = null
})

function presetLabel(id) {
  return RECHARGE_EFFECT_PRESETS.find(item => item.id === id)?.name || '1档 · 珠光白瓷'
}

function newPackage() {
  const idx = Math.min(packages.value.length, 9)
  return {
    id: `new-${Date.now()}-${Math.random().toString(16).slice(2)}`,
    name: '余额充值套餐',
    amount: 100,
    bonus: 0,
    enabled: true,
    sort: packages.value.length + 1,
    effectPreset: RECHARGE_EFFECT_PRESETS[idx]?.id || 'pearl-mist',
    badgeText: '',
    subtitle: '',
    customCss: ''
  }
}

function addPackage() { packages.value.push(newPackage()) }
function total(row) { return (Number(row.amount || 0) + Number(row.bonus || 0)).toFixed(2) }
function openEffectEditor(row, index) {
  editingIndex.value = index
  editorOpen.value = true
}
function insertTemplate() {
  if (!editingRow.value) return
  editingRow.value.effectPreset = 'custom'
  editingRow.value.customCss = CUSTOM_CSS_TEMPLATE
}

async function removePackage(index) {
  try {
    await ElMessageBox.confirm('删除后用户将无法购买该套餐，确定继续吗？', '提示', { type: 'warning' })
    packages.value.splice(index, 1)
    if (editingIndex.value === index) editorOpen.value = false
  } catch (e) { /* 用户取消 */ }
}

async function fetchData() {
  loading.value = true
  try {
    const res = await getRechargePackages()
    packages.value = (res.data || []).map((item, idx) => ({
      ...item,
      enabled: item.enabled !== false,
      effectPreset: item.effectPreset || RECHARGE_EFFECT_PRESETS[Math.min(idx, 9)].id,
      badgeText: item.badgeText || '',
      subtitle: item.subtitle || '',
      customCss: item.customCss || ''
    }))
  } finally { loading.value = false }
}

async function save() {
  if (packages.value.some(item => !Number(item.amount) || Number(item.amount) <= 0 || Number(item.bonus) < 0)) {
    return ElMessage.warning('请检查充值金额和赠送金额')
  }
  for (const item of packages.value) {
    const err = validateCustomCss(item.customCss)
    if (err) return ElMessage.warning(`套餐「${item.name || item.id}」自定义代码无效：${err}`)
  }
  saving.value = true
  try {
    await updateRechargePackages(packages.value)
    ElMessage.success('充值套餐与视觉特效已保存')
    await fetchData()
  } finally { saving.value = false }
}

onMounted(fetchData)
</script>

<style scoped>
.card-header { display: flex; align-items: center; justify-content: space-between; gap: 16px; flex-wrap: wrap; }
.header-tip { margin-left: 14px; color: #73777e; font-size: 12px; }
.header-actions { display: flex; gap: 10px; }
.total { color: #996b30; font-weight: 700; }
.meta-inputs { display: grid; gap: 6px; }
.preset-opt { display: flex; align-items: center; gap: 8px; }
.preset-dot { width: 14px; height: 14px; border-radius: 999px; border: 1px solid rgba(16,24,40,.14); flex-shrink: 0; }

.preview-strip { display: grid; grid-template-columns: repeat(auto-fill, minmax(210px, 1fr)); gap: 12px; margin-bottom: 18px; }
.rc-card {
  --rc-bg: linear-gradient(155deg, #ffffff 0%, #f7f8fb 100%);
  --rc-border: #e4e7ee;
  --rc-text: #17181c;
  --rc-muted: #686d76;
  --rc-accent: #17181c;
  --rc-glow: 0 6px 18px rgba(17, 24, 39, 0.05);
  position: relative;
  overflow: hidden;
  display: grid;
  gap: 5px;
  padding: 16px;
  border-radius: 16px;
  background: var(--rc-bg);
  border: 1px solid var(--rc-border);
  color: var(--rc-text);
  box-shadow: var(--rc-glow);
  cursor: pointer;
  transition: transform .22s cubic-bezier(.22,1,.36,1), box-shadow .22s ease;
}
.rc-card:hover { transform: translateY(-2px); }
.rc-card.is-disabled { opacity: .48; filter: grayscale(.35); }
.rc-card.large { max-width: 340px; width: 100%; padding: 20px; border-radius: 18px; cursor: default; }
.rc-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.rc-name { font-size: 13px; font-weight: 700; }
.rc-badge { font-size: 11px; font-weight: 700; padding: 2px 8px; border-radius: 999px; background: color-mix(in srgb, var(--rc-accent) 18%, transparent); color: var(--rc-accent); border: 1px solid color-mix(in srgb, var(--rc-accent) 34%, transparent); }
.rc-amount { font-size: 24px; line-height: 1.1; font-variant-numeric: tabular-nums; letter-spacing: -.02em; }
.rc-bonus { font-size: 12px; color: var(--rc-muted); }
.rc-sub { font-size: 11px; color: var(--rc-accent); opacity: .92; }
.rc-preset-tag { font-size: 11px; color: var(--rc-muted); opacity: .78; margin-top: 4px; }
.rc-sheen { position: absolute; inset: 0; pointer-events: none; background: linear-gradient(118deg, transparent 22%, rgba(255,255,255,.22) 48%, transparent 72%); transform: translateX(-120%); transition: transform .7s ease; }
.rc-card:hover .rc-sheen { transform: translateX(120%); }

/* 10 Built-in Luxury Tiers */
.rc-card[data-effect="pearl-mist"] { --rc-bg: linear-gradient(155deg,#ffffff 0%,#f5f7fb 100%); --rc-border: #e5e8f0; --rc-text: #17181c; --rc-muted: #6c727d; --rc-accent: #374151; }
.rc-card[data-effect="slate-silk"] { --rc-bg: linear-gradient(145deg,#f8fafc 0%,#e9eef6 52%,#f4f6fa 100%); --rc-border: #d5dce8; --rc-text: #161b26; --rc-muted: #5a6475; --rc-accent: #334155; --rc-glow: 0 8px 20px rgba(51,65,85,.09); }
.rc-card[data-effect="frost-glass"] { --rc-bg: linear-gradient(145deg,#f0f9ff 0%,#dff2fe 52%,#f8fdff 100%); --rc-border: #bae6fd; --rc-text: #0c2d48; --rc-muted: #3b6b8c; --rc-accent: #0284c7; --rc-glow: 0 10px 24px rgba(2,132,199,.12); }
.rc-card[data-effect="azure-metal"] { --rc-bg: linear-gradient(145deg,#172554 0%,#1e3a8a 48%,#0f172a 100%); --rc-border: rgba(147,197,253,.42); --rc-text: #f8fbff; --rc-muted: rgba(219,234,254,.78); --rc-accent: #93c5fd; --rc-glow: 0 12px 26px rgba(30,58,138,.26); }
.rc-card[data-effect="emerald-jade"] { --rc-bg: linear-gradient(145deg,#063b2d 0%,#0b5c47 50%,#04221a 100%); --rc-border: rgba(110,231,183,.38); --rc-text: #f2fdf8; --rc-muted: rgba(209,250,229,.78); --rc-accent: #6ee7b7; --rc-glow: 0 12px 26px rgba(4,120,87,.24); }
.rc-card[data-effect="amethyst-aura"] { --rc-bg: linear-gradient(145deg,#2e1065 0%,#4c1d95 50%,#1b0b3b 100%); --rc-border: rgba(216,180,254,.44); --rc-text: #faf5ff; --rc-muted: rgba(233,213,255,.78); --rc-accent: #d8b4fe; --rc-glow: 0 12px 28px rgba(109,40,217,.28); }
.rc-card[data-effect="rose-champagne"] { --rc-bg: linear-gradient(145deg,#4c1d24 0%,#7c3a44 48%,#2b1216 100%); --rc-border: rgba(253,213,196,.48); --rc-text: #fff7f3; --rc-muted: rgba(255,228,217,.8); --rc-accent: #fcd4b8; --rc-glow: 0 12px 28px rgba(159,68,78,.28); }
.rc-card[data-effect="obsidian-gold"] { --rc-bg: linear-gradient(145deg,#18171c 0%,#2d271c 50%,#121216 100%); --rc-border: rgba(235,198,118,.56); --rc-text: #fff9eb; --rc-muted: rgba(247,227,181,.78); --rc-accent: #f3cc73; --rc-glow: 0 14px 32px rgba(212,169,78,.28); }
.rc-card[data-effect="crimson-carbon"] { --rc-bg: repeating-linear-gradient(45deg,rgba(255,255,255,.025) 0 4px,transparent 4px 8px),linear-gradient(145deg,#26090d 0%,#5c111b 50%,#140608 100%); --rc-border: rgba(248,113,113,.56); --rc-text: #fff5f5; --rc-muted: rgba(254,202,202,.8); --rc-accent: #fca5a5; --rc-glow: 0 14px 32px rgba(185,28,28,.32); }
.rc-card[data-effect="celestial-prism"] { --rc-bg: linear-gradient(135deg,#0f172a 0%,#312e81 36%,#4a1d6e 68%,#171324 100%); --rc-border: rgba(196,181,253,.65); --rc-text: #ffffff; --rc-muted: rgba(226,232,240,.84); --rc-accent: #fde68a; --rc-glow: 0 16px 36px rgba(124,58,237,.34), 0 0 0 1px rgba(56,189,248,.32) inset; }

.effect-editor { display: grid; gap: 16px; }
.editor-preview-box { display: grid; place-items: center; padding: 18px; border-radius: 16px; background: #f8f9fb; border: 1px solid #eef0f4; }
.preset-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: 8px; }
.preset-tile { display: flex; align-items: center; gap: 10px; padding: 10px 12px; border: 1px solid #e6e8ee; border-radius: 12px; background: #ffffff; text-align: left; cursor: pointer; transition: border-color .18s ease, box-shadow .18s ease, transform .18s ease; }
.preset-tile:hover { border-color: #c5cbd6; transform: translateY(-1px); }
.preset-tile.active { border-color: #171717; box-shadow: 0 0 0 2px rgba(23,23,23,.1); }
.preset-tile strong { display: block; font-size: 12px; color: #17181c; }
.preset-tile small { display: block; font-size: 11px; color: #73777e; }
.preset-swatch { width: 26px; height: 26px; border-radius: 8px; border: 1px solid rgba(16,24,40,.12); flex-shrink: 0; }
.editor-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.custom-css-box { display: grid; gap: 8px; }
.custom-css-head { display: flex; align-items: center; justify-content: space-between; font-size: 13px; color: #17181c; }
.css-error { margin: 0; font-size: 12px; color: #d92d20; }
</style>
