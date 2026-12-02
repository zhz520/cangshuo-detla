<template>
  <div class="site-fonts" role="radiogroup" aria-label="全站字体">
    <label v-for="[id,title,family] in options" :key="id" class="sample" :data-font="id" :class="{ selected: modelValue === id }">
      <input type="radio" name="site-font" :value="id" :checked="modelValue === id" :disabled="disabled"
        :aria-label="title" @change="$emit('update:modelValue', id)">
      <span class="specimen" :style="{ '--preview-family': family }">
        <strong :class="{ 'system-description': id === heavyId }">{{ title }}</strong><span>服务订单</span><b>¥128.50</b>
      </span>
    </label>
  </div>
</template>

<script setup>
defineProps({modelValue: String, disabled: Boolean})
defineEmits(['update:modelValue'])
const heavyId = 'source-han-sans-heavy'
const options = [
  ['system','系统默认','var(--system-stack)'],
  ['lxgw-wenkai','霞鹜文楷','DeltaScript'],
  ['smiley-sans','得意黑','DeltaDisplay'],
  ['source-han-sans','思源黑体','DeltaSans'],
  [heavyId,'思源黑体 Heavy（特粗）','DeltaHeavy'],
  ['source-han-serif','思源宋体','DeltaSerif'],
  ['resource-han-rounded','资源圆体','DeltaRound'],
]
</script>

<style scoped>
@font-face {font-family:DeltaScript;src:url('/static/site-fonts/DeltaScript-preview.woff2') format('woff2');font-display:swap}
@font-face {font-family:DeltaDisplay;src:url('/static/site-fonts/DeltaDisplay-preview.woff2') format('woff2');font-display:swap}
@font-face {font-family:DeltaSans;src:url('/static/site-fonts/DeltaSans-preview.woff2') format('woff2');font-display:swap}
@font-face {font-family:DeltaHeavy;src:url('/static/site-fonts/DeltaHeavy-preview.woff2') format('woff2');font-weight:900;font-display:swap}
@font-face {font-family:DeltaSerif;src:url('/static/site-fonts/DeltaSerif-preview.woff2') format('woff2');font-display:swap}
@font-face {font-family:DeltaRound;src:url('/static/site-fonts/DeltaRound-preview.woff2') format('woff2');font-display:swap}
.site-fonts {--system-stack:"PingFang SC","HarmonyOS Sans SC","Microsoft YaHei",system-ui,sans-serif;
  width:100%;display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,10rem),1fr));gap:10px}
.sample {position:relative;min-width:0;padding:12px;border:1px solid var(--el-border-color);
  border-radius:10px;background:var(--el-bg-color);color:var(--el-text-color-primary);cursor:pointer}
.sample.selected {border-color:var(--el-color-primary);box-shadow:inset 0 0 0 1px var(--el-color-primary)}
.sample:has(input:focus-visible) {outline:2px solid var(--el-color-primary);outline-offset:2px}
.sample:has(input:disabled) {cursor:not-allowed;opacity:.65}
.sample input {position:absolute;right:10px;top:12px;accent-color:var(--el-color-primary)}
.specimen {display:grid;gap:3px;font-family:var(--preview-family),var(--system-stack);line-height:1.45}
.specimen strong {font-size:18px;padding-right:18px}
.specimen span {font-size:14px;color:var(--el-text-color-regular)}
.sample[data-font="source-han-sans-heavy"] .specimen > :not(.system-description) {font-weight:900}
.specimen .system-description {font-family:var(--system-stack);overflow-wrap:anywhere}
.specimen b {font-size:16px;font-variant-numeric:tabular-nums}
</style>
