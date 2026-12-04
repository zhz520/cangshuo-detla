<template>
  <div class="page-container service-reviews" :class="{ 'service-reviews--compact': isCompact }">
    <el-card shadow="never">
      <template #header>
        <div class="reviews-header">
          <h1>服务评价</h1>
          <el-button v-if="canWrite" type="primary" :disabled="deleting" @click="openEditor(null)">新增评价</el-button>
        </div>
      </template>

      <el-form class="review-filters" :model="filters" label-position="top" @submit.prevent="search">
        <el-form-item label="商品"><ReviewReferenceSelect v-model="filters.productId" kind="product" /></el-form-item>
        <el-form-item label="打手"><ReviewReferenceSelect v-model="filters.playerId" kind="player" /></el-form-item>
        <el-form-item label="评分">
          <el-select v-model="filters.rating" clearable placeholder="全部评分">
            <el-option v-for="score in reviewScores" :key="score" :value="score" :label="`${score} 星`" />
          </el-select>
        </el-form-item>
        <el-form-item label="匿名状态">
          <el-select v-model="filters.anonymous" clearable placeholder="全部状态">
            <el-option label="公开" :value="false" /><el-option label="匿名" :value="true" />
          </el-select>
        </el-form-item>
        <el-form-item label="关键词"><el-input v-model="filters.keyword" clearable maxlength="100" placeholder="搜索昵称或评价内容" /></el-form-item>
        <el-form-item label="开始时间"><el-input v-model="filters.startTime" type="datetime-local" /></el-form-item>
        <el-form-item label="结束时间" :error="filterError"><el-input v-model="filters.endTime" type="datetime-local" /></el-form-item>
        <div class="filter-actions">
          <el-button type="primary" native-type="submit" :disabled="deleting" :loading="loading">查询</el-button>
          <el-button :disabled="deleting" @click="reset">重置</el-button>
        </div>
      </el-form>

      <LoadFeedback :error="loadError"  :shape="rows.length ? undefined : 'list'" :loading="loading" label="服务评价" @retry="load" />
      <div v-if="canWrite && selected.length" class="selection-actions">
        <span aria-live="polite">已选 {{ selected.length }} 条</span>
        <el-button type="danger" plain :disabled="loading || deleting" @click="remove(selected, true)">删除所选</el-button>
      </div>
      <p v-if="deleteError" class="delete-error" role="alert">{{ deleteError }}</p>

      <template v-if="!loadError">
        <el-table v-if="!isCompact" :data="rows" row-key="id" stripe :empty-text="loading ? '正在加载…' : '暂无评价'"
          @selection-change="items => selected = items.map(item => item.id)">
          <el-table-column v-if="canWrite" type="selection" width="48" />
          <el-table-column label="客户 / 昵称" min-width="140">
            <template #default="{ row }">
              <div class="review-author"><strong>{{ authorName(row) }}</strong><MembershipBadge :tier="row.customerMembership" show-name /></div>
            </template>
          </el-table-column>
          <el-table-column label="商品" min-width="112"><template #default="{ row }">{{ referenceName(row.productName, row.productId) }}</template></el-table-column>
          <el-table-column label="打手" min-width="105"><template #default="{ row }">{{ referenceName(row.playerName, row.playerId) }}</template></el-table-column>
          <el-table-column label="评分" width="76"><template #default="{ row }">{{ row.rating }} ★</template></el-table-column>
          <el-table-column label="评价内容" min-width="180">
            <template #default="{ row }"><p class="review-content">{{ row.content || '—' }}</p><ReviewImages :images="row.imageUrls" compact /></template>
          </el-table-column>
          <el-table-column label="匿名状态" width="90">
            <template #default="{ row }"><el-tag :type="row.isAnonymous ? 'info' : 'success'" effect="plain">{{ row.isAnonymous ? '匿名' : '公开' }}</el-tag></template>
          </el-table-column>
          <el-table-column label="展示时间" min-width="155"><template #default="{ row }">{{ displayTime(row.createdAt) }}</template></el-table-column>
          <el-table-column v-if="canWrite" label="操作" width="130">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="loading || deleting" @click="openEditor(row)">编辑</el-button>
              <el-button link type="danger" :disabled="loading || deleting" @click="remove([row.id])">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <template v-else>
          <el-checkbox v-if="canWrite && rows.length" :model-value="selected.length === rows.length" :indeterminate="selected.length > 0 && selected.length < rows.length"
            :disabled="loading || deleting" @change="checked => selected = checked ? rows.map(row => row.id) : []">选择本页</el-checkbox>
          <div v-if="rows.length" class="review-cards">
            <article v-for="row in rows" :key="row.id" class="review-card">
              <header>
                <el-checkbox v-if="canWrite" :model-value="selected.includes(row.id)" :aria-label="`选择 ${authorName(row)} 的评价`"
                  :disabled="loading || deleting" @change="checked => selectRow(row.id, checked)" />
                <div class="review-author"><strong>{{ authorName(row) }}</strong><MembershipBadge :tier="row.customerMembership" show-name /></div>
                <el-tag :type="row.isAnonymous ? 'info' : 'success'" effect="plain">{{ row.isAnonymous ? '匿名' : '公开' }}</el-tag>
              </header>
              <dl>
                <div><dt>商品</dt><dd>{{ referenceName(row.productName, row.productId) }}</dd></div>
                <div><dt>打手</dt><dd>{{ referenceName(row.playerName, row.playerId) }}</dd></div>
                <div><dt>评分</dt><dd>{{ row.rating }} ★</dd></div>
                <div><dt>展示时间</dt><dd>{{ displayTime(row.createdAt) }}</dd></div>
              </dl>
              <p class="review-content">{{ row.content || '—' }}</p>
              <ReviewImages :images="row.imageUrls" compact />
              <footer v-if="canWrite">
                <el-button :disabled="loading || deleting" @click="openEditor(row)">编辑</el-button>
                <el-button plain type="danger" :disabled="loading || deleting" @click="remove([row.id])">删除</el-button>
              </footer>
            </article>
          </div>
          <el-empty v-else-if="!loading" description="暂无评价" :image-size="72" />
        </template>

        <el-pagination v-if="total > 0" class="review-pagination" :current-page="pageNum" :page-size="pageSize" :total="total"
          :disabled="loading || deleting" :pager-count="5" :layout="isCompact ? 'prev, pager, next' : 'total, prev, pager, next'"
          @current-change="goToPage" />
      </template>
    </el-card>

    <ServiceReviewEditor v-if="editorMounted" v-model="editorOpen" :row="editing" @saved="afterSave" />
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { adminReviewBatchDelete, adminReviewDelete, adminReviewList } from '@/api/reviews'
import LoadFeedback from '@/components/LoadFeedback.vue'
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import { useResponsive } from '@/utils/responsive'
import { isDemoSession } from '@/utils/staff-permissions'
import ReviewImages from './ReviewImages.vue'
import ReviewReferenceSelect from './ReviewReferenceSelect.vue'
import ServiceReviewEditor from './ServiceReviewEditor.vue'
import { isAnonymousReview, newReviewFilters, reviewImages, reviewScores, reviewSearchParams } from './service-review-model.js'

const { isCompact } = useResponsive()
const canWrite = computed(() => !isDemoSession())
const filters = ref(newReviewFilters()), applied = ref(newReviewFilters()), filterError = ref('')
const rows = ref([]), selected = ref([]), pageNum = ref(1), total = ref(0), loading = ref(false), loadError = ref('')
const editorOpen = ref(false), editorMounted = ref(false), editing = ref(null)
const deleting = ref(false), deleteError = ref('')
const pageSize = 10
let requestId = 0

const referenceName = (name, id) => name || (id ? `#${id}` : '—')
const authorName = row => row.userNickname || row.displayNickname || referenceName(null, row.userId)
const displayTime = value => value ? value.replace('T', ' ').slice(0, 19) : '—'

watch(isCompact, () => { selected.value = [] })
onMounted(load)

async function load() {
  const id = ++requestId
  loading.value = true
  loadError.value = ''
  selected.value = []
  try {
    const { data } = await adminReviewList(reviewSearchParams(applied.value, pageNum.value, pageSize), { silent: true })
    if (id !== requestId) return
    total.value = Number(data?.total ?? 0)
    const lastPage = Math.max(1, Math.ceil(total.value / pageSize))
    if (pageNum.value > lastPage) {
      pageNum.value = lastPage
      return load()
    }
    rows.value = (data?.records ?? []).map(row => ({ ...row, isAnonymous: isAnonymousReview(row.anonymous), imageUrls: reviewImages(row.images) }))
  } catch (error) {
    if (id === requestId) loadError.value = error.response?.data?.msg || error.message || '请稍后重试'
  } finally { if (id === requestId) loading.value = false }
}

function search() {
  const { startTime, endTime } = filters.value
  filterError.value = startTime && endTime && startTime > endTime ? '结束时间不能早于开始时间' : ''
  if (filterError.value) return
  applied.value = { ...filters.value }
  deleteError.value = ''
  pageNum.value = 1
  load()
}
function reset() { filters.value = newReviewFilters(); search() }
function goToPage(page) { pageNum.value = page; load() }
function selectRow(id, checked) { selected.value = checked ? [...selected.value, id] : selected.value.filter(item => item !== id) }

async function openEditor(row) {
  if (!canWrite.value || deleting.value) return
  editorMounted.value = false
  await nextTick()
  editing.value = row
  editorOpen.value = true
  editorMounted.value = true
}
function afterSave() { deleteError.value = ''; load() }

async function remove(ids, batch = false) {
  if (!ids.length || !canWrite.value || loading.value || deleting.value) return
  const keys = [...ids]
  deleting.value = true
  deleteError.value = ''
  try {
    await ElMessageBox.confirm(`删除 ${keys.length} 条评价后将不再公开展示，关联评分会重新计算。`, '删除评价', {
      type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消', autofocus: false
    })
    if (batch) await adminReviewBatchDelete(keys)
    else await adminReviewDelete(keys[0])
    ElMessage.success(`已删除 ${keys.length} 条评价`)
    await load()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') {
      deleteError.value = error.response?.data?.msg || '未能确认删除结果，已重新读取列表，请核对后重试。'
      await load()
    }
  } finally { deleting.value = false }
}
</script>

<style scoped>
.reviews-header, .selection-actions, .filter-actions { display: flex; align-items: center; gap: 8px; }
.reviews-header { justify-content: space-between; }
.reviews-header h1 { margin: 0; font-size: 20px; }
.review-filters { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(172px, 100%), 1fr)); gap: 8px 12px; align-items: end; margin-bottom: 16px; }
.review-filters :deep(.el-form-item) { margin-bottom: 14px; min-width: 0; }
.review-filters :deep(.el-select) { width: 100%; }
.filter-actions { margin-bottom: 14px; }
.filter-actions :deep(.el-button + .el-button), .review-card footer :deep(.el-button + .el-button) { margin-left: 0; }
.selection-actions { margin-bottom: 12px; }
.review-author { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; min-width: 0; overflow-wrap: anywhere; }
.review-content { margin: 0 0 6px; white-space: pre-wrap; overflow-wrap: anywhere; }
.delete-error { margin: 0 0 12px; color: var(--el-color-danger); }
.review-pagination { justify-content: flex-end; margin-top: 16px; }
.review-cards { display: grid; gap: 10px; }
.review-card { display: grid; gap: 8px; min-width: 0; padding: 12px; border: 1px solid var(--app-border); border-radius: 10px; color: var(--app-text); }
.review-card header, .review-card footer { display: flex; align-items: center; gap: 8px; }
.review-card header .review-author { flex: 1; }
.review-card footer { justify-content: flex-end; }
.review-card dl { display: grid; grid-template-columns: 1fr 1fr; gap: 6px 10px; margin: 0; font-size: 13px; }
.review-card dt { color: var(--app-text-regular); }
.review-card dd { margin: 0; overflow-wrap: anywhere; }
.service-reviews--compact :is(.reviews-header, .selection-actions, .filter-actions, .review-card footer) :deep(.el-button),
.service-reviews--compact :deep(.el-checkbox) { min-height: 44px; }
@media (max-width: 540px) {
  .review-filters { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .review-filters :deep(.el-form-item:nth-child(n + 5)), .filter-actions { grid-column: 1 / -1; }
  .review-pagination { justify-content: center; }
}
</style>
