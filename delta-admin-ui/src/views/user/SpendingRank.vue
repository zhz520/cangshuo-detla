<template>
  <div class="page-container">
    <el-card>
      <template #header>
        <div class="card-header">
          <span>用户消费榜单</span>
          <el-select v-model="limit" style="width:120px" @change="fetchData">
            <el-option :value="20" label="TOP 20" />
            <el-option :value="50" label="TOP 50" />
            <el-option :value="100" label="TOP 100" />
          </el-select>
        </div>
      </template>
      <el-table :data="pagedList" v-loading="loading" stripe>
        <el-table-column label="排名" width="70">
          <template #default="{ $index }">
            <span :class="['rank', (rankPage - 1) * rankLimit + $index < 3 ? 'rank-top' : '']">{{ (rankPage - 1) * rankLimit + $index + 1 }}</span>
          </template>
        </el-table-column>
        <el-table-column label="用户" min-width="180">
          <template #default="{ row }">
            <div class="user-cell">
              <el-avatar :src="thumbnailUrl(row.avatar,160)" :size="32" />
              <span class="nickname">{{ row.nickname || ('ID: ' + row.id) }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="order_count" label="订单数" width="100" />
        <el-table-column label="消费总额" width="140">
          <template #default="{ row }"><span class="amount">¥{{ Number(row.total_amount || 0).toFixed(2) }}</span></template>
        </el-table-column>
      </el-table>
      <Pagination v-if="rankTotal > 0" :total="rankTotal" v-model:page="rankPage" v-model:limit="rankLimit" />
    </el-card>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { getSpendingRank } from '@/api/dashboard'
import { useUserStore } from '@/stores/user'
import {thumbnailUrl} from '@/utils/image'
import Pagination from '@/components/Pagination.vue'
import { useLocalPagination } from '@/utils/local-pagination'

const userStore = useUserStore()
const loading = ref(false)
const list = ref([])
const { page: rankPage, limit: rankLimit, total: rankTotal, pagedRows: pagedList } = useLocalPagination(list, 10)
const limit = ref(50)

async function fetchData() {
  loading.value = true
  try {
    const res = await getSpendingRank({ limit: limit.value }, userStore.role)
    list.value = Array.isArray(res.data) ? res.data : []
  } catch {
    // The shared request layer displays the actionable error. Keep the previous result on refresh.
  } finally { loading.value = false }
}

onMounted(fetchData)
</script>

<style scoped>
.card-header { display: flex; justify-content: space-between; align-items: center; }
.user-cell { display: flex; align-items: center; gap: 10px; }
.nickname { font-weight: 500; }
.amount { color: #17191c; font-weight: 600; }
.rank { display: inline-block; width: 28px; height: 28px; line-height: 28px; text-align: center; border-radius: 50%; font-size: 13px; font-weight: bold; background: #f0f2f5; color: #555b63; }
.rank-top { background: linear-gradient(135deg, #51565e, #17191c); color: #fff; }
</style>
