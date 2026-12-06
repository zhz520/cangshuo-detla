<template>
  <section aria-label="本实例授权中心短信回执">
    <div class="head"><p>本实例最近 50 条授权中心流水，含验证码；不含客户自有阿里云直发。网关受理不等于运营商已送达。</p>
      <el-button size="small" :loading="loading" @click="load">刷新回执</el-button>
    </div>
    <el-alert v-if="error" type="warning" :closable="false" :title="error" />
    <DataTable v-else :loading="loading" :data="pagedRecords" empty-text="暂无本实例的授权中心短信流水">
      <el-table-column label="提交时间" min-width="165"><template #default="{row}">{{ localTime(row.createdAt) }}</template></el-table-column>
      <el-table-column label="用途" min-width="120"><template #default="{row}">{{ smsScenes[row.scene] || '其他短信' }}</template></el-table-column>
      <el-table-column prop="phoneMasked" label="接收号码" min-width="135" />
      <el-table-column label="投递状态" min-width="185"><template #default="{row}">{{ receiptStates[row.status] || '结果未知' }}</template></el-table-column>
      <el-table-column label="完成时间" min-width="165"><template #default="{row}">{{ localTime(row.completedAt) }}</template></el-table-column>
    </DataTable>
    <Pagination v-if="!error && recordTotal > 0" :total="recordTotal" v-model:page="recordPage" v-model:limit="recordLimit" />
  </section>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import DataTable from '@/components/DataTable.vue'
import Pagination from '@/components/Pagination.vue'
import { useLocalPagination } from '@/utils/local-pagination'
import { getSmsGatewayRecords } from '@/api/system'
import { smsScenes, receiptStates } from '@/utils/sms-delivery.mjs'

const records = ref([]), loading = ref(false), error = ref('')
const { page: recordPage, limit: recordLimit, total: recordTotal, pagedRows: pagedRecords } = useLocalPagination(records, 10)
const format = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'short', timeStyle: 'medium' })
function localTime(value) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '—' : format.format(date)
}
async function load() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    const { data } = await getSmsGatewayRecords()
    if (!Array.isArray(data?.records)) throw new Error('invalid records')
    records.value = data.records
  } catch {
    records.value = []
    error.value = '未能读取本实例回执。请确认已接入授权中心并拥有查看权限，然后刷新。'
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>

<style scoped>
.head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.head p{color:var(--el-text-color-secondary);font-size:13px}
</style>
