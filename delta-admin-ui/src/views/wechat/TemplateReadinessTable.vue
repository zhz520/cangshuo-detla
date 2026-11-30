<template>
  <DataTable :loading="loading" :data="rows" row-key="key" :empty-text="filtered ? '没有此状态的场景' : '请先点击上方“一键自动配置模板”或“同步模板库”'">
    <el-table-column label="角色" width="96">
      <template #default="{ row }">{{ row.roleLabel }}</template>
    </el-table-column>
    <el-table-column label="场景" min-width="150">
      <template #default="{ row }">{{ row.scenarioLabel }} <small class="muted">{{ row.scenario }}</small></template>
    </el-table-column>
    <el-table-column label="状态" width="130">
      <template #default="{ row }">
        <el-tag :type="row.status === 'READY' ? 'success' : ['OPTIONAL','DISABLED'].includes(row.status) ? 'info' : 'warning'" size="small">
          {{ row.statusLabel }}
        </el-tag>
      </template>
    </el-table-column>
    <el-table-column label="场景开关" width="90">
      <template #default="{ row }">
        <el-switch
          :model-value="row.configured && row.enabled !== false"
          :disabled="!row.configured || togglingKey === row.key || !current || loading"
          @change="emit('toggle', row, $event)"
        />
      </template>
    </el-table-column>
    <el-table-column label="中心方案" min-width="145">
      <template #default="{ row }">{{ row.progress }}</template>
    </el-table-column>
    <el-table-column label="自定义通知文案" min-width="200" show-overflow-tooltip>
      <template #default="{ row }">
        <template v-if="row.customCopy">
          <el-tag size="small" type="success" class="copy-tag">已自定义</el-tag>
          <span>{{ row.customCopy }}</span>
        </template>
        <span v-else class="muted">使用系统默认文案</span>
      </template>
    </el-table-column>
    <el-table-column prop="templateId" label="模板 ID" min-width="190" show-overflow-tooltip />
    <el-table-column label="操作" min-width="230" fixed="right">
      <template #default="{ row }">
        <el-button link type="primary" :disabled="!current || loadingCatalog" @click="emit('edit-mapping', row)">{{ row.status === 'CATALOG_MISSING' ? '换模板' : row.configured ? '编辑映射' : '配置映射' }}</el-button>
        <el-button link type="primary" @click="emit('edit-copy', row)">编辑文案</el-button>
        <el-button v-if="row.canRepair" link type="primary" :disabled="syncing || loadingCatalog || !current" @click="emit('repair', row)">补建模板</el-button>
        <el-button v-if="row.configured" link type="danger" @click="emit('remove', row)">删除</el-button>
      </template>
    </el-table-column>
  </DataTable>
</template>

<script setup>
import DataTable from '@/components/DataTable.vue'

defineProps({
  rows: { type: Array, required: true },
  filtered: Boolean,
  loading: Boolean,
  current: Boolean,
  loadingCatalog: Boolean,
  syncing: Boolean,
  togglingKey: String
})
const emit = defineEmits(['toggle', 'edit-mapping', 'edit-copy', 'repair', 'remove'])
</script>

<style scoped>
.copy-tag { margin-right:6px; }
.muted { margin-left:4px; color:var(--el-text-color-placeholder); font-size:11px; }
</style>
