<template>
  <div class="profile-review-panel">
    <div class="filter-bar">
      <el-select v-model="filter.status" placeholder="审核状态" clearable style="width:130px" @change="search">
        <el-option label="待审核" value="PENDING" />
        <el-option label="已通过" value="APPROVED" />
        <el-option label="已驳回" value="REJECTED" />
        <el-option label="已撤回" value="CANCELLED" />
      </el-select>
      <el-input v-model="filter.keyword" placeholder="搜索用户ID / 昵称 / 手机号" clearable style="width:230px" @keyup.enter="search" @clear="search" />
      <el-button type="primary" :loading="loading" @click="search">查询</el-button>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>

    <LoadFeedback :shape="records.length ? undefined : 'list'" :loading="loading" label="用户资料审核记录" />

    <el-table v-if="!loading || records.length" :data="records" stripe>
      <el-table-column prop="userId" label="用户ID" width="88" />
      <el-table-column label="用户" min-width="150">
        <template #default="{ row }">
          <div class="stack-cell">
            <strong>{{ row.currentNickname || ('用户 ' + row.userId) }}</strong>
            <small v-if="row.phone">{{ row.phone }}</small>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="头像变更" min-width="175">
        <template #default="{ row }">
          <div v-if="row.requestedAvatar !== null" class="diff-avatar">
            <el-avatar :size="36" :src="row.currentAvatar || '/static/images/delta-default-avatar.png'" />
            <span class="arrow">→</span>
            <el-image
              v-if="row.requestedAvatar"
              :src="row.requestedAvatar"
              :preview-src-list="[row.requestedAvatar]"
              preview-teleported
              fit="cover"
              class="new-avatar"
            />
            <el-tag v-else size="small" type="info">恢复默认</el-tag>
          </div>
          <span v-else class="muted">未修改</span>
        </template>
      </el-table-column>
      <el-table-column label="昵称变更" min-width="180">
        <template #default="{ row }">
          <div v-if="row.requestedNickname" class="stack-cell">
            <small>原：{{ row.currentNickname || '—' }}</small>
            <strong>新：{{ row.requestedNickname }}</strong>
          </div>
          <span v-else class="muted">未修改</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="96">
        <template #default="{ row }">
          <el-tag size="small" :type="statusType[row.status] || 'info'">
            {{ statusLabel[row.status] || row.status }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="审核信息" min-width="170">
        <template #default="{ row }">
          <div class="stack-cell">
            <span v-if="row.reviewerName || row.reviewerRole">
              {{ row.reviewerName || ('员工 ' + row.reviewerId) }}
              <small v-if="row.reviewerRole">({{ row.reviewerRole === 'CS' ? '客服' : '管理员' }})</small>
            </span>
            <small v-if="row.reviewNote">{{ row.reviewNote }}</small>
            <small>{{ formatTime(row.reviewedAt || row.createdAt) }}</small>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <template v-if="row.status === 'PENDING'">
            <el-button link type="success" :disabled="submittingId === row.id" @click="approve(row)">通过</el-button>
            <el-button link type="danger" :disabled="submittingId === row.id" @click="openReject(row)">驳回</el-button>
          </template>
          <span v-else class="muted">已处理</span>
        </template>
      </el-table-column>
    </el-table>

    <Pagination v-if="total > 0" :total="total" v-model:page="pageNum" v-model:limit="pageSize" @pagination="load" />

    <el-dialog v-model="rejectOpen" title="驳回头像/昵称修改" width="min(460px, 94vw)">
      <div class="quick-reasons">
        <el-button
          v-for="reason in quickReasons"
          :key="reason"
          size="small"
          @click="rejectNote = reason"
        >{{ reason }}</el-button>
      </div>
      <el-input
        v-model="rejectNote"
        type="textarea"
        :rows="3"
        maxlength="255"
        show-word-limit
        placeholder="请填写驳回原因（将展示给用户）"
      />
      <template #footer>
        <el-button @click="rejectOpen = false">取消</el-button>
        <el-button type="danger" :loading="submittingId !== null" @click="confirmReject">确认驳回</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import LoadFeedback from '@/components/LoadFeedback.vue'
import Pagination from '@/components/Pagination.vue'
import { csReviewUserProfile, csUserProfileReviews } from '@/api/users'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'

const emit = defineEmits(['pending-change'])

const loading = ref(false)
const submittingId = ref(null)
const records = ref([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(20)
const filter = reactive({ status: 'PENDING', keyword: '' })

const rejectOpen = ref(false)
const rejectTarget = ref(null)
const rejectNote = ref('')
const quickReasons = ['头像含违规或广告内容', '昵称含违规或敏感信息', '图片模糊或不符合规范']

const statusLabel = { PENDING: '待审核', APPROVED: '已通过', REJECTED: '已驳回', CANCELLED: '已撤回' }
const statusType = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', CANCELLED: 'info' }

function formatTime(value) {
  return value ? String(value).replace('T', ' ').slice(0, 16) : '—'
}

let loadSequence = 0
async function load() {
  const sequence = ++loadSequence
  loading.value = true
  try {
    const { data } = await csUserProfileReviews({
      status: filter.status || undefined,
      keyword: filter.keyword.trim() || undefined,
      pageNum: pageNum.value,
      pageSize: pageSize.value
    })
    if (sequence !== loadSequence) return
    records.value = data?.records || []
    total.value = Number(data?.total || 0)
    emit('pending-change', Number(data?.pendingCount || 0))
  } catch { /* Handled by request interceptor */ }
  finally {
    if (sequence === loadSequence) loading.value = false
  }
}

function search() {
  pageNum.value = 1
  load()
}

async function approve(row) {
  try {
    await ElMessageBox.confirm('确认通过该用户的头像/昵称修改并立即生效？', '通过审核', {
      confirmButtonText: '确认通过',
      cancelButtonText: '取消',
      type: 'success'
    })
  } catch {
    return
  }
  submittingId.value = row.id
  try {
    await csReviewUserProfile(row.id, { approved: true, note: '' })
    ElMessage.success('已审核通过，用户资料已更新')
    await load()
  } finally {
    submittingId.value = null
  }
}

function openReject(row) {
  rejectTarget.value = row
  rejectNote.value = ''
  rejectOpen.value = true
}

async function confirmReject() {
  if (!rejectTarget.value) return
  submittingId.value = rejectTarget.value.id
  try {
    await csReviewUserProfile(rejectTarget.value.id, {
      approved: false,
      note: rejectNote.value.trim()
    })
    ElMessage.success('已驳回该资料修改申请')
    rejectOpen.value = false
    await load()
  } finally {
    submittingId.value = null
  }
}

defineExpose({ load })
onMounted(load)
</script>

<style scoped>
.filter-bar { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; align-items: center; }
.stack-cell { display: grid; gap: 2px; }
.stack-cell small, .muted { color: var(--app-text-muted); font-size: 12px; }
.diff-avatar { display: inline-flex; align-items: center; gap: 8px; }
.arrow { color: var(--app-text-muted); font-weight: 600; }
.new-avatar { width: 40px; height: 40px; border-radius: 50%; cursor: zoom-in; }
.quick-reasons { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
</style>
