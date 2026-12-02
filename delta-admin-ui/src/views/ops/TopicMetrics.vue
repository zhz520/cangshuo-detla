<template>
  <dl class="topic-metrics">
    <div v-for="metric in metrics" :key="metric.key"><dt>{{ metric.label }}</dt><dd>{{ formatMetric(values[metric.key], metric.kind) }}</dd></div>
  </dl>
</template>
<script setup>
import { formatMetric } from './topic-model'
defineProps({ metrics: Array, values: Object })
</script>
