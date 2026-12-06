<template>
  <section class="flash-sale-page">
    <PageHeader title="秒杀活动">
      <template #actions><el-button type="primary" @click="open()">新增活动</el-button></template>
    </PageHeader>

    <DataTable :loading="busy" :data="pagedRows" row-key="id" empty-text="还没有秒杀活动">
      <el-table-column prop="name" label="活动名称" min-width="160" />
      <el-table-column prop="productName" label="关联商品" min-width="160" />
      <el-table-column label="秒杀价" width="105"><template #default="{ row }">¥{{ formatPrice(row.price) }}</template></el-table-column>
      <el-table-column label="库存" width="100"><template #default="{ row }">{{ row.remainingStock }} / {{ row.totalStock }}</template></el-table-column>
      <el-table-column label="活动时段（北京时间）" min-width="207">
        <template #default="{ row }">{{ formatTime(row.startsAt) }}<br>{{ formatTime(row.endsAt) }}</template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="statusOf(row).type" size="small">{{ statusOf(row).label }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="商品同步" width="100">
        <template #default="{ row }">{{ row.syncProductStatus ? '开启' : '关闭' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="124" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="open(row)">编辑</el-button>
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </DataTable>
    <Pagination v-if="rowTotal > 0" :total="rowTotal" v-model:page="rowPage" v-model:limit="rowLimit" />

    <el-dialog v-model="dialog" :title="form.id ? '编辑秒杀活动' : '新增秒杀活动'" width="min(620px, 94vw)"
      :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving">
      <el-form label-position="top" :disabled="saving" @submit.prevent="save">
        <el-form-item label="活动名称" required><el-input v-model.trim="form.name" maxlength="80" /></el-form-item>
        <el-form-item label="关联商品" required>
          <el-select v-model="form.productId" filterable remote :remote-method="loadProducts" :loading="productsBusy" placeholder="搜索商品名称">
            <el-option v-for="item in products" :key="item.id" :label="productLabel(item)" :value="item.id" />
            <template #empty>
              <el-button v-if="productsError" link type="primary" @click="loadProducts(lastSearch)">读取失败，重试</el-button>
              <span v-else class="product-empty">没有匹配的商品</span>
            </template>
          </el-select>
        </el-form-item>
        <div class="form-grid">
          <el-form-item label="秒杀价（元）" required><el-input-number v-model="form.price" :min="0.01" :max="1000000" :precision="2" /></el-form-item>
          <el-form-item label="独立库存" required><el-input-number v-elastic-count v-model="form.stock" :min="1" :max="1000000" :precision="0" /></el-form-item>
          <el-form-item label="开始时间（北京时间）" required>
            <el-date-picker v-model="form.startsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" format="YYYY-MM-DD HH:mm:ss" />
          </el-form-item>
          <el-form-item label="结束时间（北京时间）" required>
            <el-date-picker v-model="form.endsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" format="YYYY-MM-DD HH:mm:ss" />
          </el-form-item>
        </div>
        <div class="switches">
          <el-checkbox v-model="form.enabled">启用活动</el-checkbox>
          <el-checkbox v-model="form.syncProductStatus">活动时段同步上下架关联商品</el-checkbox>
        </div>
        <p v-if="form.syncProductStatus" class="field-hint">仅用于限时商品。活动开始时上架，结束时下架。</p>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { vElasticCount } from '@/utils/elastic-count.js'
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import PageHeader from '@/components/PageHeader.vue'
import DataTable from '@/components/DataTable.vue'
import Pagination from '@/components/Pagination.vue'
import { useLocalPagination } from '@/utils/local-pagination'
import { getProductList } from '@/api/product'
import { deleteFlashSale, getFlashSales, saveFlashSale } from '@/api/flash-sale'

const rows = ref([]), busy = ref(false), saving = ref(false), dialog = ref(false)
const { page: rowPage, limit: rowLimit, total: rowTotal, pagedRows } = useLocalPagination(rows, 10)
const products = ref([]), productsBusy = ref(false), productsError = ref(false)
const blank = () => ({ id: null, name: '', productId: null, price: 1, stock: 10, startsAt: '', endsAt: '', enabled: false, syncProductStatus: false })
const form = reactive(blank())
const now = ref(0)
let serverNow = 0, anchor = 0, timer, pendingSearch = 0, lastSearch = ''
const states = {
  DISABLED: { label: '已停用', type: 'info' },
  UPCOMING: { label: '待上架', type: 'warning' },
  LIVE: { label: '进行中', type: 'success' },
  SOLD_OUT: { label: '已售罄', type: 'warning' },
  ENDED: { label: '已下架', type: 'info' }
}

function formatPrice(value) { return Number(value).toFixed(2) }
function formatTime(value) { return value?.replace('T', ' ') || '—' }
function statusOf(row) {
  if (!row.enabled) return states.DISABLED
  if (!now.value) return states[row.state] || states.DISABLED
  if (now.value < row.startsAtMs) return states.UPCOMING
  if (now.value >= row.endsAtMs) return states.ENDED
  return row.remainingStock > 0 ? states.LIVE : states.SOLD_OUT
}
// 用服务端时间样本和本机单调时钟估算活动状态，在下一个开始或结束时间重新计算。
function scheduleStatus() {
  clearTimeout(timer)
  if (!serverNow) return
  now.value = serverNow + (performance.now() - anchor)
  const next = rows.value.reduce((time, row) => {
    if (row.enabled && row.startsAtMs > now.value) time = Math.min(time, row.startsAtMs)
    if (row.enabled && row.endsAtMs > now.value) time = Math.min(time, row.endsAtMs)
    return time
  }, Infinity)
  if (Number.isFinite(next)) timer = setTimeout(scheduleStatus, Math.min(2_147_483_647, Math.max(1, next - now.value)))
}
function productLabel(item) {
  return item.status === undefined ? item.name : item.name + (item.status === 1 ? '' : '（已下架）')
}
async function loadProducts(keyword = '') {
  const search = ++pendingSearch
  lastSearch = keyword
  productsBusy.value = true
  productsError.value = false
  try {
    const { data } = await getProductList({ pageNum: 1, pageSize: 30, keyword: keyword.trim() || undefined })
    if (search !== pendingSearch) return
    const selected = products.value.find(item => item.id === form.productId)
    const options = (data?.records || []).map(item => ({ ...item, id: String(item.id) }))
    products.value = selected && !options.some(item => item.id === selected.id) ? [selected, ...options] : options
  } catch {
    if (search === pendingSearch) productsError.value = true
  } finally {
    if (search === pendingSearch) productsBusy.value = false
  }
}
async function load() {
  busy.value = true
  try {
    rows.value = (await getFlashSales()).data || []
    serverNow = rows.value[0]?.serverNow || 0
    anchor = performance.now()
    scheduleStatus()
  } catch (error) {
    ElMessage.error(error?.message || '秒杀活动读取失败')
  } finally {
    busy.value = false
  }
}
function open(row = null) {
  Object.assign(form, blank(), row ? {
    id: row.id, name: row.name, productId: String(row.productId), price: Number(row.price), stock: row.totalStock,
    startsAt: row.startsAt, endsAt: row.endsAt, enabled: row.enabled, syncProductStatus: row.syncProductStatus === true
  } : {})
  products.value = row ? [{ id: form.productId, name: row.productName || '商品 #' + row.productId }] : []
  dialog.value = true
  void loadProducts()
}
async function save() {
  if (saving.value) return
  if (!form.name || !form.productId || !form.price || !form.stock || !form.startsAt || !form.endsAt)
    return ElMessage.warning('请完整填写活动信息')
  if (form.startsAt >= form.endsAt) return ElMessage.warning('结束时间必须晚于开始时间')
  saving.value = true
  try {
    const { id, ...body } = form
    await saveFlashSale(id, body)
    dialog.value = false
    ElMessage.success('秒杀活动已保存')
    await load()
  } catch (error) {
    ElMessage.error(error?.message || '保存失败')
  } finally {
    saving.value = false
  }
}
async function remove(row) {
  try {
    await ElMessageBox.confirm('确认删除“' + row.name + '”？已有参与记录的活动只能停用。', '删除秒杀活动', { type: 'warning' })
  } catch { return }
  try {
    await deleteFlashSale(row.id)
    ElMessage.success('活动已删除')
    await load()
  } catch (error) {
    ElMessage.error(error?.message || '删除失败')
  }
}
onMounted(load)
onUnmounted(() => { clearTimeout(timer); serverNow = 0; pendingSearch++ })
</script>

<style scoped>
.flash-sale-page { display: grid; gap: 16px; }
.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); column-gap: 16px; }
.form-grid :deep(.el-date-editor), .form-grid :deep(.el-input-number) { width: 100%; }
.switches { display: flex; flex-wrap: wrap; gap: 0 16px; }
.switches :deep(.el-checkbox) { margin-right: 0; }
.field-hint, .product-empty { color: var(--el-text-color-secondary); font-size: var(--el-font-size-small); }
.field-hint { margin: 4px 0 0; }
.product-empty { display: block; padding: 10px 12px; }
@media (max-width: 560px) { .form-grid { grid-template-columns: minmax(0, 1fr); } }
</style>
