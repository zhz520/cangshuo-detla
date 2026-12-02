<template>
  <el-dialog :model-value="true" :title="`设置等级 · ${user.nickname || ('用户 ' + user.id)}`"
    width="min(420px, calc(100vw - 24px))" :close-on-click-modal="false"
    :close-on-press-escape="!saving" :show-close="!saving" @close="!saving && emit('close')">
    <el-form label-position="top">
      <el-form-item label="会员等级">
        <el-select v-model="selected" :loading="loading" :disabled="!ready || saving" aria-label="会员等级">
          <el-option label="按消费自动计算" :value="AUTO" />
          <el-option v-for="tier in tiers" :key="tier.id" :value="tier.id" :label="tier.name">
            <span class="tier-option"><MembershipBadge :tier="tier" show-name /><span>{{ rateText(tier.discountRate) }}</span></span>
          </el-option>
        </el-select>
      </el-form-item>
    </el-form>
    <div v-if="loadError" role="alert">{{ loadError }} <el-button link type="primary" @click="load">重试</el-button></div>
    <p v-if="saveError" role="alert" class="save-error">{{ saveError }}</p>
    <template #footer>
      <el-button :disabled="saving" @click="emit('close')">取消</el-button>
      <el-button type="primary" :disabled="!canSave" :loading="saving" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import { adminUserMembershipLevels, adminUserSetMembershipLevel } from '@/api/users'

const props = defineProps({ user: { type: Object, required: true }, canWrite: Boolean })
const emit = defineEmits(['close', 'saved'])
// Element Plus reserves null for an empty selection; translate only at the API boundary.
const AUTO = 'automatic'
const selected = ref(AUTO), tiers = ref([])
const loading = ref(false), ready = ref(false), saving = ref(false)
const loadError = ref(''), saveError = ref('')
const canSave = computed(() => props.canWrite && ready.value && !saving.value &&
  (selected.value === AUTO || tiers.value.some(t => t.id === selected.value)) &&
  (selected.value === AUTO ? null : selected.value) !== (props.user.manualLevelId ?? null))

function rateText(rate) {
  return Number(rate) === 1 ? '无折扣' : Number((Number(rate) * 10).toFixed(3)) + ' 折'
}
async function load() {
  if (!props.canWrite || loading.value) return
  ready.value = false
  loading.value = true
  loadError.value = ''
  try {
    const { data: active } = await adminUserMembershipLevels()
    // Never substitute the display rank or the array index for a persisted level ID.
    if (!Array.isArray(active) || active.some(t => !Number.isSafeInteger(t.id) || t.id <= 0)) throw new Error('Invalid levels')
    tiers.value = active
    selected.value = active.some(t => t.id === props.user.manualLevelId) ? props.user.manualLevelId : AUTO
    ready.value = true
  } catch {
    loadError.value = '未能读取可用等级。'
  } finally { loading.value = false }
}
async function save() {
  if (!canSave.value) return
  saving.value = true
  saveError.value = ''
  try {
    await adminUserSetMembershipLevel(props.user.id, selected.value === AUTO ? null : selected.value)
    emit('saved')
  } catch (error) {
    const status = error?.response?.status ?? error?.code
    saveError.value = status === 403 ? '没有权限修改会员等级。' :
      error?.response?.data?.msg || (typeof error?.code === 'number' ? error.message : '未能确认保存结果，请重新查询用户等级。')
  } finally { saving.value = false }
}
onMounted(load)
</script>

<style scoped>
.tier-option { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.tier-option > :last-child { color: var(--el-text-color-regular); font-variant-numeric: tabular-nums; }
.save-error { margin: 8px 0 0; color: var(--el-color-danger); }
</style>
