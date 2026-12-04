<template>
  <div class="page-container">
    <el-card>
      <template #header>
        <span>聊天记录</span>
        <span class="header-tip">只读，用于投诉核查与合规审计，不可修改或删除</span>
      </template>
      <LoadFeedback shape="list" :loading="loading && !list.length" label="客服记录" />
      <el-table v-show="!loading || list.length > 0" :data="list" v-loading="loading" stripe @row-click="goDetail">
        <el-table-column prop="id" label="会话ID" width="100" />
        <el-table-column prop="targetName" label="参与者" min-width="220" show-overflow-tooltip />
        <el-table-column prop="lastMessage" label="最后消息" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">{{ row.lastMessage || '暂无' }}</template>
        </el-table-column>
        <el-table-column prop="lastMessageAt" label="最后消息时间" width="170" />
        <el-table-column prop="status" label="状态" width="90">
          <template #default="{ row }"><el-tag size="small">{{ row.status === 'ACTIVE' ? '进行中' : (row.status || '-') }}</el-tag></template>
        </el-table-column>
        <el-table-column label="操作" width="180" :fixed="isCompact ? false : 'right'" @click.stop>
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="goDetail(row)">查看记录</el-button>
            <el-button v-if="isAdmin && row.status==='ACTIVE' && row.id1<3000000000 && row.id2>=3000000000 && row.id2<4000000000"
              link type="primary" @click.stop="transferId=row.id">转接聊天</el-button>
          </template>
        </el-table-column>
      </el-table>
      <ChatTransferDialog v-if="transferId" :key="transferId" :session-id="transferId" @close="transferId=null" @transferred="transferred" />
      <Pagination :total="total" v-model:page="query.pageNum" v-model:limit="query.pageSize" @pagination="fetchData" />
    </el-card>
  </div>
</template>

<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import { useResponsive } from '@/utils/responsive'
import { ref, reactive, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminChatSessionList, csChatSessionAllList } from '@/api/business'
import { useUserStore } from '@/stores/user'
import ChatTransferDialog from './ChatTransferDialog.vue'
import { ElMessage } from '@/utils/confirmation-service'
const transferId=ref(null)
function transferred(){ transferId.value=null; ElMessage.success('会话已转接'); fetchData() }
import Pagination from '@/components/Pagination.vue'
import { h5Path, isH5Path } from '@/utils/h5-route'

const { isCompact } = useResponsive()

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const isAdmin = userStore.role === 'admin'
const loading = ref(false)
const list = ref([])
const total = ref(0)
const query = reactive({ pageNum: 1, pageSize: 10 })

async function fetchData() {
  loading.value = true
  try {
    const fn = isAdmin ? adminChatSessionList : csChatSessionAllList
    const res = await fn({
      pageNum: query.pageNum,
      pageSize: query.pageSize
    })
    const data = res.data || {}
    list.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

function goDetail(row) {
  router.push(isH5Path(route.path)
    ? h5Path(`/chat/record/${row.id}`)
    : { name: 'ChatRecordDetail', params: { id: row.id } })
}

onMounted(fetchData)
</script>

<style scoped>
.header-tip { margin-left: 12px; font-size: 12px; color: #73777e; }
</style>
