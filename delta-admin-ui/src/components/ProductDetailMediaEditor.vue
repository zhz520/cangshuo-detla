<template>
  <div class="detail-media-editor" :class="{ 'card-media-editor': card }">
    <label class="media-control">
      展示方式
      <select :value="current?.mode ?? ''" :disabled="disabled" @change="setMode($event.target.value)">
        <option v-if="inherit" value="">{{ card ? '跟随全站统一' : '使用全站默认' }}</option>
        <option v-for="[value, label] in detailMediaModes" :key="value" :value="value">{{ label }}</option>
      </select>
    </label>
    <div v-if="current?.mode === 'custom'" class="media-controls">
      <label class="media-control">尺寸依据
        <select :value="current.ratio ? 'ratio' : 'height'" :disabled="disabled" @change="setSizing($event.target.value)">
          <option value="ratio">宽高比</option>
          <option value="height">固定高度</option>
        </select>
      </label>
      <label v-if="current.ratio" class="media-control">宽高比
        <select :value="current.ratio" :disabled="disabled" @change="update({ ratio: $event.target.value })">
          <option v-for="(_, ratio) in detailMediaRatios" :key="ratio" :value="ratio">{{ ratio }}</option>
        </select>
      </label>
      <label v-else class="media-control">高度（px）
        <el-input-number :model-value="current.height" :min="96" :max="720" :precision="0" :value-on-clear="240"
          :controls="false" :disabled="disabled" aria-label="高度（px）"
          @update:model-value="height => height != null && update({ height, maxHeight: undefined })" />
      </label>
      <label v-if="current.ratio" class="media-control">最大高度（px）
        <el-input-number :model-value="current.maxHeight" :min="96" :max="720" :precision="0"
          :controls="false" :disabled="disabled" placeholder="不限制" aria-label="最大高度（px）"
          @update:model-value="maxHeight => update({ maxHeight: maxHeight ?? undefined })" />
      </label>
      <label class="media-control">图片适配
        <select :value="current.fit" :disabled="disabled" @change="update({ fit: $event.target.value })">
          <option v-for="[value, label] in detailMediaFits" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <label class="media-control">图片对齐
        <select :value="current.align" :disabled="disabled || current.fit === 'fill'" @change="update({ align: $event.target.value })">
          <option v-for="(label, value) in detailMediaAlignments" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <label class="media-control">圆角（px）
        <el-input-number :model-value="current.radius" :min="0" :max="32" :precision="0" :value-on-clear="0"
          :controls="false" :disabled="disabled" aria-label="圆角（px）" @update:model-value="radius => radius != null && update({ radius })" />
      </label>
    </div>
    <figure class="media-example">
      <div :style="frameStyle"><img :key="image || sample" :src="image || sample" alt="" :style="imageStyle" @error="useSample" /></div>
      <figcaption>{{ image ? (card ? '预览卡片图' : '详情图预览') : '示意预览' }}</figcaption>
    </figure>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { detailMediaModes, detailMediaRatios, detailMediaAlignments, detailMediaFits, detailMediaCustom, parseDetailMedia } from '@/utils/product-detail-media'

const props = defineProps({ modelValue: String, defaultValue: String, image: String, inherit: Boolean, disabled: Boolean, card: Boolean })
const emit = defineEmits(['update:modelValue'])
const cover = { mode: 'cover' }
const current = computed(() => parseDetailMedia(props.modelValue) ?? (props.inherit ? null : cover))
const effective = computed(() => current.value ?? parseDetailMedia(props.defaultValue) ?? cover)
const frameStyle = computed(() => {
  const v = effective.value
  if (v.mode !== 'custom') return { aspectRatio: v.mode === 'original' && !props.card ? 'auto' : '16 / 9' }
  return {
    aspectRatio: v.ratio ? detailMediaRatios[v.ratio] : undefined,
    height: v.height ? (props.card ? v.height : v.height / 2) + 'px' : undefined,
    maxHeight: v.maxHeight ? (props.card ? v.maxHeight : v.maxHeight / 2) + 'px' : undefined,
    borderRadius: v.radius + 'px'
  }
})
const imageStyle = computed(() => {
  const v = effective.value
  return {
    height: v.mode === 'original' && !props.card ? 'auto' : '100%',
    objectFit: v.mode === 'custom' ? v.fit : v.mode === 'original' ? (props.card ? 'scale-down' : 'contain') : v.mode,
    objectPosition: v.align ?? 'center'
  }
})
// A portrait example makes the difference between cropping, retaining and stretching visible.
const sample = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 266"><path fill="#6d88ac" d="M0 0h200v266H0z"/><circle fill="#ffcf83" cx="138" cy="61" r="31"/><path fill="#354d65" d="M0 212l62-131 51 106 34-48 53 75v52H0z"/><path fill="#263a53" d="M0 221q115 42 200-10v55H0z"/></svg>')
function useSample(event) {
  if (event.currentTarget.src !== sample) event.currentTarget.src = sample
}
function setMode(mode) {
  emit('update:modelValue', mode ? JSON.stringify(mode === 'custom' ? detailMediaCustom : { mode }) : '')
}
function update(patch) {
  emit('update:modelValue', JSON.stringify({ ...current.value, ...patch }))
}
function setSizing(sizing) {
  update(sizing === 'ratio' ? { ratio: '16:9', height: undefined, maxHeight: undefined } :
    { ratio: undefined, height: 240, maxHeight: undefined })
}
</script>

<style scoped>
.detail-media-editor { display: grid; gap: 12px; width: 100%; min-width: 0; }
.media-controls { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 140px), 1fr)); gap: 8px 12px; }
.media-control { display: grid; gap: 4px; font-size: 13px; min-width: 0; }
.media-control select { width: 100%; min-height: 36px; padding-inline: 8px; border: 1px solid var(--el-border-color); border-radius: var(--el-border-radius-base); background: var(--el-bg-color); color: var(--el-text-color-primary); font: inherit; }
.media-control :deep(.el-input-number) { width: 100%; }
.media-example { width: min(100%, 220px); margin: 0; }
.media-example div { overflow: hidden; border-radius: 8px; background: var(--el-fill-color-light); }
.media-example img { display: block; width: 100%; }
.card-media-editor .media-example { width: min(100%, 172px); }
.card-media-editor .media-example div { position: relative; border-radius: 0; }
.card-media-editor .media-example img { position: absolute; inset: 0; }
.media-example figcaption { font-size: 12px; color: var(--el-text-color-secondary); }
</style>
