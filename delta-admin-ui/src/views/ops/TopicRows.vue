<template>
  <section class="topic-block" :aria-label="title">
    <header class="section-head"><h2>{{ title }}</h2><span>共 {{ total }} 条</span><slot name="extra" /></header>
    <div v-if="rows.length" class="topic-scroll" tabindex="0" role="region" :aria-label="isH5 ? title : title + '，可横向滚动'">
      <div v-if="isH5" class="biz-report-list">
        <dl v-for="(row, index) in rows" :key="row.id ?? index" class="biz-report-row">
          <div v-for="col in columns" :key="col.key"><dt>{{ col.label }}</dt><dd>{{ col.format ? col.format(row[col.key], row) : formatMetric(row[col.key], col.kind) }}</dd></div>
          <div v-if="$slots.action"><dt>操作</dt><dd><slot name="action" :row="row" /></dd></div>
        </dl>
      </div>
      <table v-else><thead><tr><th v-for="col in columns" :key="col.key" scope="col">{{ col.label }}</th><th v-if="$slots.action" scope="col">操作</th></tr></thead>
        <tbody><tr v-for="(row, index) in rows" :key="row.id ?? index">
          <td v-for="col in columns" :key="col.key">{{ col.format ? col.format(row[col.key], row) : formatMetric(row[col.key], col.kind) }}</td>
          <td v-if="$slots.action"><slot name="action" :row="row" /></td>
        </tr></tbody>
      </table>
    </div>
    <p v-else class="topic-empty">{{ empty }}</p>
    <nav v-if="total > size || page > 1" class="topic-pager" :aria-label="title + '分页'">
      <el-button :disabled="page <= 1" @click="$emit('page', page - 1)">上一页</el-button>
      <span>第 {{ page }} / {{ Math.max(page, Math.ceil(total / size)) }} 页</span>
      <el-button :disabled="page * size >= total" @click="$emit('page', page + 1)">下一页</el-button>
    </nav>
  </section>
</template>
<script setup>
import { useRoute } from 'vue-router'
import { computed } from 'vue'
import { isH5Path } from '@/utils/h5-route'
import { formatMetric } from './topic-model'
const route = useRoute()
const isH5 = computed(() => isH5Path(route.path))
defineProps({ title: String, empty: String, columns: Array, rows: Array, total: Number, page: Number, size: Number })
defineEmits(['page'])
</script>
