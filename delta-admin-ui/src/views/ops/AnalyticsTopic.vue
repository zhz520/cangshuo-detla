<template>
  <main class="page-container ops-topic">
    <header class="topic-block">
      <h1>{{ config.title }}</h1>
      <p class="scope-note">{{ config.basis }}</p>
      <TopicFilters :initial="range" :max-days="366" @apply="apply" @reset="resetOptions">
        <label v-if="topic === 'customers'">趋势粒度<select v-model="draft.granularity"><option value="day">按日</option><option value="week">按周（周一开始）</option></select></label>
        <label v-if="topic === 'coupons'">模板 ID<input v-model.trim="draft.templateId" pattern="[1-9][0-9]*" maxlength="19" inputmode="numeric" placeholder="全部模板"></label>
        <label v-if="topic === 'refunds'">商品排序<select v-model="draft.sort"><option value="count">退款笔数</option><option value="rate">退款率</option></select></label>
      </TopicFilters>
    </header>
    <AsyncState shape="stat" :loading="loading" :error="error" @retry="reload">
      <div v-if="data" class="topic-results">
        <p class="scope-note">统计区间：{{ range.startDate }} 至 {{ range.endDate }}（北京时间，含首尾）</p>
        <TopicMetrics :metrics="config.metrics" :values="data.summary" />
        <TopicChart v-for="chart in data.charts" :key="topic + chart.source" :rows="chart.rows" :title="chart.title" :metrics="chart.metrics" :label-key="chart.labelKey" />
        <TopicRows v-if="data.breakdown" :title="data.breakdown.title" :columns="data.breakdown.columns" :rows="data.breakdown.rows.slice((rankPage - 1) * size, rankPage * size)"
          :total="data.breakdown.rows.length" :page="rankPage" :size="size" empty="所选时段暂无分组数据" @page="rankPage = $event" />
        <TopicRows :title="config.titleRows" :columns="config.columns" :rows="data.rows" :total="data.total" :page="page" :size="size"
          empty="所选时段暂无明细" @page="setPage" />
      </div>
    </AsyncState>
  </main>
</template>
<script setup>
import { computed, ref, watch } from 'vue'
import AsyncState from '@/components/AsyncState.vue'
import { getAnalyticsTopic } from '@/api/ops-analytics'
import { defaultRange } from './topic-model'
import { topics, toReport } from './report-model'
import { useTopicRead } from './useTopicRead'
import TopicFilters from './TopicFilters.vue'
import TopicMetrics from './TopicMetrics.vue'
import TopicChart from './TopicChart.vue'
import TopicRows from './TopicRows.vue'
import './topics.css'

const props = defineProps({ topic: { type: String, required: true } })
const config = computed(() => topics[props.topic])
const defaults = () => ({ granularity: 'day', sort: 'count', templateId: '' })
const draft = ref(defaults()), applied = ref({})
function resetOptions() { draft.value = defaults() }
function options() {
  if (props.topic === 'customers') return { granularity: draft.value.granularity }
  if (props.topic === 'refunds') return { sort: draft.value.sort }
  return draft.value.templateId ? { templateId: draft.value.templateId } : {}
}
const range = ref(defaultRange()), page = ref(1), rankPage = ref(1), size = 20
const { data, loading, error, run } = useTopicRead(async (topic, params) => {
  const response = await getAnalyticsTopic(topic, params)
  return toReport(topic, response.data)
})
function reload() { return run(props.topic, { ...range.value, ...applied.value, page: page.value, pageSize: size }) }
function setPage(next) { page.value = next; reload() }
function apply(value) { rankPage.value = 1; range.value = value; applied.value = options(); setPage(1) }
watch(() => props.topic, () => { resetOptions(); apply(range.value) }, { immediate: true })
</script>
