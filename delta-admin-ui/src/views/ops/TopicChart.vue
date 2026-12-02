<template>
  <section class="topic-block" :aria-label="title">
    <header class="section-head"><h2>{{ title }}</h2><label v-if="metrics.length > 1">指标
      <select v-model="selection"><option v-for="m in metrics" :key="m.key" :value="m.key">{{ m.label }}</option></select></label></header>
    <p v-if="!points.length" class="topic-empty">所选时段暂无图表数据</p>
    <div v-else-if="labelKey !== 'date'" class="category-chart">
      <div v-for="p in points" :key="p.label" class="category-row">
        <span>{{ p.label }}</span><strong>{{ formatMetric(p.value, metric.kind) }}</strong>
        <div aria-hidden="true" class="category-track" :class="{ signed: hasNegative }">
          <i :class="{ negative: p.value < 0 }" :style="{ width: (peak > 0 ? (hasNegative ? 50 : 100) * Math.abs(p.value) / peak : 0) + '%' }" />
        </div>
      </div>
    </div>
    <template v-else>
      <p class="chart-caption">{{ metric.label }} · 范围 {{ formatMetric(Math.min(0, ...points.map(p => p.value)), metric.kind) }} 至 {{ formatMetric(Math.max(0, ...points.map(p => p.value)), metric.kind) }}</p>
      <div class="chart-bars" :class="{ 'has-negative': hasNegative }" role="img" :aria-label="title + '：' + metric.label + '，详细数值见下方数据'">
        <div v-for="p in points" :key="p.label" class="chart-track" :title="p.label + '：' + formatMetric(p.value, metric.kind)">
          <i :class="{ negative: p.value < 0 }" :style="{ height: (peak > 0 ? (hasNegative ? 50 : 100) * Math.abs(p.value) / peak : 0) + '%' }" />
        </div>
      </div>
      <div class="chart-axis"><span>{{ points[0].label }}</span><span v-if="points.length > 1">{{ points[points.length - 1].label }}</span></div>
      <details><summary>查看图表数据</summary><dl class="chart-values"><div v-for="p in points" :key="p.label"><dt>{{ p.label }}</dt><dd>{{ formatMetric(p.value, metric.kind) }}</dd></div></dl></details>
    </template>
  </section>
</template>
<script setup>
import { computed, ref } from 'vue'
import { formatMetric } from './topic-model'
const props = defineProps({ title: { type: String, default: '每日趋势' }, rows: Array, metrics: Array, labelKey: { type: String, default: 'date' } })
const selection = ref(props.metrics[0].key)
const metric = computed(() => props.metrics.find(m => m.key === selection.value) || props.metrics[0])
const points = computed(() => props.rows.filter(row => row[props.labelKey] != null && row[metric.value.key] != null && Number.isFinite(Number(row[metric.value.key])))
  .map(row => ({ label: row[props.labelKey], value: Number(row[metric.value.key]) })))
const hasNegative = computed(() => points.value.some(p => p.value < 0))
const peak = computed(() => Math.max(0, ...points.value.map(p => Math.abs(p.value))))
</script>
