<template>
  <div class="reference-field">
    <el-select v-model="selection" clearable filterable remote :remote-method="search" :loading="loading" :disabled="disabled"
      :placeholder="`搜索${kindLabel}或输入 ID`" @visible-change="open => open && search('')">
      <el-option v-for="item in options" :key="item.id" :label="item.label" :value="item.id" />
      <template #empty><div class="reference-empty">{{ error ? '读取失败，可输入 ID' : '暂无匹配结果' }}</div></template>
    </el-select>
    <span v-if="error" class="reference-error" role="status">未能搜索{{ kindLabel }}，可输入 ID。</span>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { searchReviewReference } from '@/api/reviews'
import { reviewId } from './service-review-model.js'

const selection = defineModel()
const props = defineProps({ kind: { type: String, required: true }, selectedLabel: String, disabled: Boolean })
const kindLabel = computed(() => ({ product: '商品', player: '打手', user: '客户' })[props.kind])
const rows = ref([]), term = ref(''), loading = ref(false), error = ref(false)
const currentOption = ref(null)
let sequence = 0

function format(id, name) { return name ? `${name} · #${id}` : `#${id}` }
const options = computed(() => {
  const list = [...rows.value]
  const known = currentOption.value
  if (selection.value && !list.some(item => item.id === selection.value)) {
    list.unshift(known?.id === selection.value ? known : { id: selection.value, label: format(selection.value, props.selectedLabel) })
  }
  const typedId = reviewId(term.value)
  if (typedId && !list.some(item => item.id === typedId)) list.unshift({ id: typedId, label: `使用 ID #${typedId}` })
  return list
})
watch(selection, id => { currentOption.value = options.value.find(item => item.id === id) ?? null })

async function search(keyword) {
  const job = ++sequence
  term.value = keyword.trim()
  rows.value = []
  loading.value = true
  error.value = false
  try {
    const { data } = await searchReviewReference(props.kind, term.value)
    if (job !== sequence) return
    rows.value = (data?.records ?? []).flatMap(row => {
      const id = reviewId(row.id)
      return id ? [{ id, label: format(id, props.kind === 'product' ? row.name : row.nickname) }] : []
    })
  } catch {
    if (job === sequence) error.value = true
  } finally {
    if (job === sequence) loading.value = false
  }
}
</script>

<style scoped>
.reference-field { width: 100%; min-width: 0; }
.reference-field :deep(.el-select) { width: 100%; }
.reference-error { display: block; margin-top: 4px; line-height: 1.4; color: var(--el-text-color-secondary); }
.reference-empty { padding: 10px 12px; color: var(--el-text-color-secondary); }
</style>
