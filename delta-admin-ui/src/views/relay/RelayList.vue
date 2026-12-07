<template>
  <div class="page-container">
    <el-card>
      <template #header><span>接力申请审核</span></template>
      <p class="tip">打手在服务中因故无法继续时可申请接力，审核通过后需指定一名打手接手完成订单。</p>
      <div v-if="query.taskId" style="margin-bottom:10px">已定位待办 #{{ query.taskId }}
        <el-button link @click="router.replace({ query: {} })">查看全部记录</el-button></div>
      <el-form :inline="true" :model="query" class="search-form">
        <el-form-item>
          <el-select v-model="query.status" placeholder="状态" clearable>
            <el-option label="待处理" value="PENDING" />
            <el-option label="已通过" value="APPROVED" />
            <el-option label="已拒绝" value="REJECTED" />
          </el-select>
        </el-form-item>
        <el-form-item><el-button type="primary" @click="fetchData">查询</el-button></el-form-item>
      </el-form>
      <el-table :data="list" v-loading="loading" stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="orderNo" label="订单号" width="170" />
        <el-table-column prop="productName" label="商品" min-width="120" show-overflow-tooltip />
        <el-table-column prop="orderAmount" label="订单金额" width="100">
          <template #default="{ row }">¥{{ row.orderAmount ?? '-' }}</template>
        </el-table-column>
        <el-table-column prop="originalPlayerName" label="申请打手" width="110">
          <template #default="{ row }">{{ row.originalPlayerName || ('ID:' + row.originalPlayerId) }}</template>
        </el-table-column>
        <el-table-column label="分成方式" width="120">
          <template #default="{ row }">{{ splitDisplay(row) }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="申请原因" min-width="140" show-overflow-tooltip />
        <el-table-column prop="status" label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="statusTagType[row.status]" size="small">{{ statusText[row.status] || row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="newPlayerName" label="接力打手" width="110">
          <template #default="{ row }">{{ row.newPlayerName || (row.newPlayerId ? 'ID:' + row.newPlayerId : '-') }}</template>
        </el-table-column>
        <el-table-column prop="createdAt" label="申请时间" width="165" />
        <el-table-column label="操作" width="160" :fixed="isCompact ? false : 'right'">
          <template #default="{ row }">
            <template v-if="row.status === 'PENDING' && mayReview()">
              <el-button v-if="row.approvalAvailable === true" link type="success" @click="openApproveDialog(row)">通过</el-button>
              <span v-else class="processed">当前不可通过</span>
              <el-button link type="danger" @click="openRejectDialog(row)">拒绝</el-button>
            </template>
            <span v-else class="processed">{{ row.reviewedAt ? '已处理' : '-' }}</span>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="total" v-model:page="query.pageNum" v-model:limit="query.pageSize" @pagination="fetchData" />
    </el-card>

    <!-- 通过：选择接力打手 -->
    <el-dialog v-model="approveVisible" title="通过接力 — 指定接力打手" :width="isCompact ? '94%' : '620px'">
      <p class="dialog-tip">选择一名打手接手该订单，原打手将按申请的分成方式结算已完成部分。</p>
      <el-form :inline="true" class="player-search">
        <el-form-item><el-input v-model="playerKeyword" placeholder="搜索在线打手昵称" clearable @keyup.enter="fetchPlayers" /></el-form-item>
        <el-form-item><el-button type="primary" @click="fetchPlayers">搜索</el-button></el-form-item>
      </el-form>
      <el-table :data="playerList" v-loading="playerLoading" stripe size="small" max-height="320">
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column prop="nickname" label="昵称" min-width="100" />
        <el-table-column prop="levelName" label="打手等级" width="120" />
        <el-table-column prop="activeOrders" label="进行中" width="80" />
        <el-table-column label="操作" width="80">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="approving || playerLoading || row.activeOrders >= maxConcurrent" @click="confirmApprove(row.id)">
              选择
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="approveVisible = false">取消</el-button>
      </template>
    </el-dialog>

    <!-- 拒绝 -->
    <el-dialog v-model="rejectVisible" title="拒绝接力申请" :width="isCompact ? '94%' : '420px'">
      <el-input v-model="rejectReason" type="textarea" :rows="3" placeholder="请输入拒绝原因（可选，将通知申请打手）" />
      <template #footer>
        <el-button @click="rejectVisible = false">取消</el-button>
        <el-button type="primary" @click="handleReject">确认拒绝</el-button>
      </template>
    </el-dialog>
  </div>
</template>
<script setup>
import { useRoute, useRouter } from 'vue-router'
import { watch } from 'vue'
import { useResponsive } from '@/utils/responsive'
import { ref, reactive, onMounted } from 'vue'
import { csRelayList, csRelayApprove, csRelayReject } from '@/api/business'
import { orderPrimaryCandidates } from '@/api/order-team'
import { useUserStore } from '@/stores/user'
import { can, isDemoSession } from '@/utils/staff-permissions'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import Pagination from '@/components/Pagination.vue'

const { isCompact } = useResponsive()
const mayReview = () => can('order.manage') && !isDemoSession()

const statusText = { PENDING: '待处理', APPROVED: '已通过', REJECTED: '已拒绝' }
const statusTagType = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger' }

function splitDisplay(row) {
  const t = { FIFTY_FIFTY: '五五开', FORTY_SIXTY: '四六开', THIRTY_SEVENTY: '三七开', CUSTOM: '自定义' }[row.splitType] || row.splitType
  if (row.splitType === 'CUSTOM' && row.splitAmount != null) return t + ' ¥' + row.splitAmount
  return t
}

const loading = ref(false)
const list = ref([])
const total = ref(0)
const route = useRoute()
const router = useRouter()
const query = reactive({ pageNum: 1, pageSize: 10, status: '', taskId: '' })

async function fetchData() {
  loading.value = true
  try {
    const res = await csRelayList(query)
    list.value = res.data?.records ?? []
    total.value = Number(res.data?.total ?? 0)
  } finally {
    loading.value = false
  }
}

// 通过：选择接力打手
const approveVisible = ref(false)
const approveRow = ref(null)
const playerList = ref([])
const playerLoading = ref(false)
const playerKeyword = ref('')
const admin = useUserStore().role === 'admin'
const maxConcurrent = ref(0)
const approving = ref(false)

function openApproveDialog(row) {
  approveRow.value = row
  playerList.value = []
  playerKeyword.value = ''
  approveVisible.value = true
  fetchPlayers()
}

async function fetchPlayers() {
  const current = approveRow.value
  if (!current || playerLoading.value) return
  playerLoading.value = true
  playerList.value = []
  try {
    const res = await orderPrimaryCandidates(admin, current.orderId, { pageNum: 1, pageSize: 50, keyword: playerKeyword.value })
    if (approveRow.value !== current) return
    maxConcurrent.value = res.data?.maxConcurrent ?? 0
    playerList.value = res.data?.players?.records ?? []
  } catch (e) {
    ElMessage.error(e?.message || '加载候选打手失败')
  } finally {
    playerLoading.value = false
  }
}

async function confirmApprove(newPlayerId) {
  if (!approveRow.value || approving.value || playerLoading.value) return
  approving.value = true
  try {
    try { await ElMessageBox.confirm('通过后将把订单转给所选打手并按约定分成履约，确认继续？', '确认通过接力', { type: 'warning' }) }
    catch { return }
    await csRelayApprove(approveRow.value.id, newPlayerId)
    ElMessage.success('已通过，已指定接力打手')
    approveVisible.value = false
    approveRow.value = null
    fetchData()
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally { approving.value = false }
}

// 拒绝
const rejectVisible = ref(false)
const rejectId = ref(null)
const rejectReason = ref('')

function openRejectDialog(row) {
  rejectId.value = row.id
  rejectReason.value = ''
  rejectVisible.value = true
}

async function handleReject() {
  try {
    await csRelayReject(rejectId.value, rejectReason.value)
    ElMessage.success('已拒绝')
    rejectVisible.value = false
    fetchData()
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  }
}

watch(() => route.query.taskId, id => {
  query.taskId = typeof id === 'string' && /^\d{1,19}$/.test(id) ? id : ''
  query.pageNum = 1
  if (query.taskId) query.status = ''
  fetchData()
}, { immediate: true })
</script>
<style scoped>
.tip { color: #666; font-size: 13px; margin: -8px 0 12px 0; }
.search-form { margin-bottom: 16px; }
.processed { font-size: 12px; color: #999; }
.dialog-tip { color: #666; font-size: 13px; margin-bottom: 12px; }
.player-search { margin-bottom: 8px; }
</style>
