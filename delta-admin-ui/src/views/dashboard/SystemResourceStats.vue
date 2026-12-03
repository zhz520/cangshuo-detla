<template>
  <section class="system-resources" aria-label="系统资源">
    <h2>系统资源</h2>
    <AsyncState :loading="loading" :error="error" :rows="4" min-height="94px" loading-text="正在读取系统资源" @retry="load">
      <dl v-if="metrics.length" class="metrics">
        <div v-for="metric in metrics" :key="metric.label" class="metric">
          <dt>{{ metric.label }}</dt>
          <dd>{{ metric.value }} <small>{{ metric.unit }}</small></dd>
          <dd v-if="metric.size" class="usage">{{ metric.size }}</dd>
        </div>
      </dl>
    </AsyncState>
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import AsyncState from '@/components/AsyncState.vue'
import { getSystemResourceStats } from '@/api/dashboard'
import { resourceMetrics } from './resource-metrics.mjs'

const data = ref(null), loading = ref(true), error = ref('')
const metrics = computed(() => data.value ? resourceMetrics(data.value) : [])
async function load() {
  loading.value = true
  error.value = ''
  try {
    const response = await getSystemResourceStats()
    resourceMetrics(response.data) // Fail closed rather than displaying fabricated zero counts.
    data.value = response.data
  } catch (cause) {
    error.value = cause.message || '无法读取系统资源'
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>

<style scoped>
.system-resources { margin-block: 16px 0; min-width: 0; color: var(--h5-text, var(--el-text-color-primary)); }
h2 { margin: 0 0 10px; font-size: 16px; font-weight: 650; }
.metrics { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin: 0; }
.metric { min-width: 0; padding: 14px; border: 1px solid var(--h5-line, var(--el-border-color-lighter)); border-radius: var(--h5-radius, 12px); background: var(--h5-surface, var(--el-bg-color-overlay)); overflow-wrap: anywhere; }
dt, small, dd.usage { color: var(--h5-muted, var(--el-text-color-secondary)); font-size: 13px; }
dd { margin: 4px 0 0; font-size: 23px; font-weight: 650; font-variant-numeric: tabular-nums; }
dd.usage { font-weight: 400; }
html[data-admin-shell="h5"] .metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
@media (max-width: 768px) { .metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
