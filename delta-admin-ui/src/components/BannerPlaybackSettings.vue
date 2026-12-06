<template>
  <el-card v-if="allowed" class="banner-settings">
    <template #header><h2>轮播播放与展示设置</h2></template>
    <LoadFeedback :loading="loading" :error="error" label="轮播设置" @retry="load" />
    <template v-if="!loading && !error">
      <BannerPlaybackFields :rows="rows" :images="images" :disabled="saving" @change="edit" />
      <div class="actions">
        <el-button :disabled="!changes.length || saving" @click="reset">取消修改</el-button>
        <el-button type="primary" :disabled="!changes.length" :loading="saving" @click="save">保存轮播设置</el-button>
      </div>
    </template>
  </el-card>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { batchUpdateSysConfig, getSysConfigList } from '@/api/system'
import { can, isDemoSession } from '@/utils/staff-permissions'
import { bannerKeys } from '@/utils/banner-settings'
import BannerPlaybackFields from './BannerPlaybackFields.vue'
import LoadFeedback from './LoadFeedback.vue'

defineProps({ images:Array })
const emit = defineEmits(['config-change'])
const allowed = computed(() => can('system.manage') && !isDemoSession())
const rows = ref([]), saved = ref({}), loading = ref(false), saving = ref(false), error = ref('')
const changes = computed(() => rows.value.filter(row => row.configValue !== saved.value[row.configKey]))
function notifyConfig() {
  const map = Object.fromEntries(rows.value.map(row => [row.configKey, row.configValue]))
  emit('config-change', {
    aspectRatio: map['site.banner_aspect_ratio'] || '2.35/1',
    imageFit: map['site.banner_image_fit'] || 'cover'
  })
}
function edit(row, value) { if (allowed.value && !saving.value) { row.configValue = value; notifyConfig() } }
function reset() { rows.value.forEach(row => { row.configValue = saved.value[row.configKey] }); notifyConfig() }
async function load() {
  if (!allowed.value || loading.value) return false
  loading.value = true
  try {
    const { data } = await getSysConfigList({silent:true})
    rows.value = data.filter(row => bannerKeys.has(row.configKey)).map(({id,configKey,configValue}) => ({id,configKey,configValue}))
    saved.value = Object.fromEntries(rows.value.map(row => [row.configKey,row.configValue]))
    notifyConfig()
    error.value = ''
    return true
  } catch { error.value = '无法确认当前设置，请重新读取。'; return false }
  finally { loading.value = false }
}
async function save() {
  if (!allowed.value || loading.value || error.value || saving.value || !changes.value.length) return
  saving.value = true
  try {
    const submitted = changes.value.map(row => ({...row}))
    await batchUpdateSysConfig(submitted)
    if (await load()) {
      if (submitted.every(row => saved.value[row.configKey] === row.configValue)) ElMessage.success('轮播设置已保存')
      else ElMessage.warning('服务端配置与提交值不同，已显示实际配置。')
    }
  } catch { /* Request layer reports failed writes; preserve the draft. */ }
  finally { saving.value = false }
}
watch(allowed, ok => { if (ok) load(); else { rows.value = []; saved.value = {} } }, {immediate:true})
</script>

<style scoped>
h2 { margin:0; font-size:16px }
.actions { display:flex; flex-wrap:wrap; justify-content:flex-end; gap:8px; margin-top:14px }
.actions .el-button { margin:0 }
</style>
