<template>
  <div class="banner-editor">
    <div class="controls">
      <template v-for="field in bannerFields" :key="field.key">
        <label v-if="field.choices" class="choice">
          {{ field.label }}
          <select :value="values[field.key]" :disabled="locked(field) || (field.key === 'banner_aspect_ratio' && values.banner_image_fit === 'auto')"
            @change="change(field, $event.target.value)">
            <option v-for="[value,name] in field.choices" :key="value" :value="value">{{ name }}</option>
          </select>
        </label>
        <label v-else-if="field.toggle" class="toggle">
          {{ field.label }}
          <el-switch :model-value="values[field.key]" active-value="true" inactive-value="false" :aria-label="field.label"
            :disabled="locked(field)" @update:model-value="change(field, $event)" />
        </label>
        <label v-else class="choice">
          {{ field.label }}
          <el-input-number :model-value="+values[field.key] / 1000" :min="2" :max="15" :step="0.5" :precision="3"
            :value-on-clear="4.5" :aria-label="field.label" :disabled="locked(field) || values.banner_autoplay !== 'true'"
            @update:model-value="change(field, intervalFromSeconds($event))" />
        </label>
      </template>
      <small v-if="missing" role="status">部分配置尚未由服务端提供，按默认值预览。</small>
    </div>
    <BannerPlaybackPreview :settings="values" :images="images" :active="active" />
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { bannerFields, bannerValue, intervalFromSeconds } from '@/utils/banner-settings'
import BannerPlaybackPreview from './BannerPlaybackPreview.vue'
const props = defineProps({ rows:{type:Array,required:true}, images:Array, disabled:Boolean, active:{type:Boolean,default:true} })
const emit = defineEmits(['change'])
const rowsByKey = computed(() => new Map(props.rows.map(row => [row.configKey,row])))
const values = computed(() => Object.fromEntries(bannerFields.map(field =>
  [field.key,bannerValue(field, rowsByKey.value.get(field.key)?.configValue)])))
const missing = computed(() => bannerFields.some(field => !rowsByKey.value.get(field.key)?.id))
const locked = field => props.disabled || !rowsByKey.value.get(field.key)?.id
function change(field, value) {
  if (!locked(field) && value != null) emit('change', rowsByKey.value.get(field.key), value)
}
</script>

<style scoped>
.banner-editor { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,280px),1fr)); align-items:start; gap:20px; min-width:0 }
.controls { display:grid; gap:10px 14px; grid-template-columns:repeat(auto-fit,minmax(min(100%,146px),1fr)); align-items:end }
.controls label { min-width:0; color:var(--el-text-color-regular); font-size:14px }
.choice { display:grid; gap:5px }
.choice select,.choice :deep(.el-input-number) { width:100% }
.choice select { min-height:36px; padding:5px 8px; border:1px solid var(--el-border-color); border-radius:var(--el-border-radius-base); color:var(--el-text-color-primary); background:var(--el-bg-color); font:inherit }
.choice select:disabled { color:var(--el-text-color-disabled); background:var(--el-disabled-bg-color) }
.toggle { display:flex; align-items:center; justify-content:space-between; min-height:44px; gap:6px }
.controls small { grid-column:1/-1; color:var(--el-text-color-secondary) }
@media(max-width:600px) { .choice select { min-height:44px } }
</style>
