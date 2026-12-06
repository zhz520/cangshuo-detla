<template>
  <div class="page-container">
    <el-card>
      <template #header>
        <div class="toolbar">
          <strong>实名审核</strong>
          <div class="filters">
            <el-button v-if="route.query.taskId" @click="router.replace({ query: {} })">返回审核列表</el-button>
            <el-select v-else v-model="status" aria-label="审核状态" @change="load()">
              <el-option label="待审核" value="PENDING" />
              <el-option label="已通过" value="APPROVED" />
              <el-option label="已驳回" value="REJECTED" />
              <el-option label="全部状态" value="" />
            </el-select>
            <el-button :loading="loading" @click="load()">刷新</el-button>
          </div>
        </div>
      </template>
      <el-table v-loading="loading" :data="pagedRows" row-key="user_id" stripe empty-text="暂无实名认证申请">
        <el-table-column prop="user_id" label="用户ID" width="90" />
        <el-table-column prop="nickname" label="用户昵称" min-width="130" />
        <el-table-column prop="real_name" label="姓名" min-width="120" />
        <el-table-column prop="id_number_masked" label="证件号码" min-width="160" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">{{ labels[row.status] || row.status }}</template>
        </el-table-column>
        <el-table-column prop="submitted_at" label="提交时间" min-width="180" />
        <el-table-column prop="reviewed_at" label="审核时间" min-width="180" />
        <el-table-column label="操作" width="90" :fixed="isCompact ? false : 'right'">
          <template #default="{ row }"><el-button link type="primary" @click="open(row)">{{ row.status === 'PENDING' ? '审核' : '查看' }}</el-button></template>
        </el-table-column>
      </el-table>
      <Pagination v-if="rowTotal > 0" :total="rowTotal" v-model:page="rowPage" v-model:limit="rowLimit" />
    </el-card>
    <el-dialog v-model="visible" class="biz-review-dialog" :title="'实名审核 · 用户 ' + selectedId" width="min(760px, 96vw)" destroy-on-close>
      <IdentityReviewPanel v-if="visible && selectedId" :key="selectedId" :user-id="selectedId" @reviewed="load()" />
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getIdentityApplications } from '@/api/identity'
import IdentityReviewPanel from '@/components/IdentityReviewPanel.vue'
import Pagination from '@/components/Pagination.vue'
import { useLocalPagination } from '@/utils/local-pagination'
import { useResponsive } from '@/utils/responsive'

const route = useRoute()
const router = useRouter()
const { isCompact } = useResponsive()
const loading = ref(false), rows = ref([]), status = ref('PENDING')
const { page: rowPage, limit: rowLimit, total: rowTotal, pagedRows } = useLocalPagination(rows, 10)
const selectedId = ref(null), visible = ref(false)
const labels = { PENDING: '待审核', APPROVED: '已通过', REJECTED: '已驳回' }
let revision = 0

function open(row) {
  selectedId.value = row.user_id
  visible.value = true
}

// 工作台待办按目标用户精确读取，不受列表状态筛选影响；旧请求不能打开新的审核弹层。
async function load(openTask = false) {
  const request = ++revision
  const taskId = route.query.taskId
  loading.value = true
  try {
    const { data } = await getIdentityApplications({ status: taskId ? '' : status.value, taskId })
    if (request !== revision) return
    rows.value = data || []
    const task = openTask && taskId && rows.value.find(row => String(row.user_id) === String(taskId))
    if (task) open(task)
  } finally {
    if (request === revision) loading.value = false
  }
}

watch(() => route.query.taskId, () => {
  visible.value = false
  rows.value = []
  return load(true)
}, { immediate: true })
</script>

<style scoped>
.toolbar, .filters { display:flex; align-items:center; flex-wrap:wrap; gap:10px; }
.toolbar { justify-content:space-between; }
.filters .el-select { width:130px; }
</style>
