<template>
  <el-form class="search-form player-filters" role="search" tabindex="-1" aria-label="打手筛选"
    label-position="top" @submit.prevent="emit('search')">
    <el-form-item label="关键词">
      <el-input v-model="keyword" placeholder="搜索打手" clearable />
    </el-form-item>
    <el-form-item label="状态">
      <el-select v-model="status" placeholder="状态" clearable>
        <el-option v-for="(label, value) in statuses" :key="value" :label="label" :value="value" />
      </el-select>
    </el-form-item>
    <div class="filter-actions">
      <el-button ref="searchButton" type="primary" native-type="submit" :loading="busy">查询</el-button>
      <el-button native-type="button" @click="reset">重置</el-button>
    </div>
  </el-form>
</template>

<script setup>
import { ref } from 'vue'

const keyword = defineModel('keyword', { type: String })
const status = defineModel('status', { type: String })
defineProps({ statuses: { type: Object, required: true }, busy: Boolean })
const emit = defineEmits(['search'])
const searchButton = ref(null)

function reset() {
  keyword.value = ''
  status.value = ''
  emit('search')
}
function focusSearch() {
  const button = searchButton.value?.$el
  if (button) (button.disabled ? button.form : button)?.focus()
}
defineExpose({ focusSearch })
</script>

<style scoped>
.player-filters.search-form {
  display: grid;
  grid-template-columns: minmax(8rem, 16rem) minmax(7rem, 12rem) max-content;
  align-items: end;
  gap: 12px;
  margin-bottom: 16px;
}
.player-filters .el-form-item { min-width: 0; margin: 0; }
.filter-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.filter-actions .el-button + .el-button { margin-left: 0; }
@media (max-width: 700px) {
  .player-filters.search-form { grid-template-columns: minmax(0, 1fr); }
  .filter-actions .el-button { flex: 1; min-height: 44px; }
  .player-filters :deep(.el-input__wrapper),
  .player-filters :deep(.el-select__wrapper) { min-height: 44px; }
}
</style>
