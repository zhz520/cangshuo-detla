<template>
  <div class="page-container cs-routing-page">
    <el-card>
      <template #header>
        <div class="card-header">
          <span>客服分配</span>
          <el-button ref="addRuleButton" type="primary" @click="openRule(null, $event)">新增分配规则</el-button>
        </div>
      </template>

      <el-tabs v-model="activeTab">
        <el-tab-pane label="分配规则" name="rules">
          <el-alert
            class="rule-note"
            type="info"
            :closable="false"
            show-icon
            title="商品规则优先于分类规则，分类从最末级向上匹配；没有命中规则的订单进入公共池。"
            description="规则目标可以是单个客服，也可以是客服组。客服组只从当前上班成员中选人，并优先分配给进行中订单较少的成员；组内无人上班时订单进入公共池。"
          />
          <el-table row-key="id" :data="rules" v-loading="loading" stripe>
            <el-table-column label="匹配方式" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="row.matchType === 'DEFAULT' ? 'info' : 'primary'">
                  {{ matchTypeLabel(row.matchType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="targetName" label="匹配对象" min-width="180" show-overflow-tooltip>
              <template #default="{ row }">{{ row.targetName || (row.matchType === 'DEFAULT' ? '未匹配商品/分类' : '-') }}</template>
            </el-table-column>
            <el-table-column label="归属" min-width="190">
              <template #default="{ row }">
                <el-tag size="small" :type="row.assigneeType === 'GROUP' ? 'success' : 'info'" style="margin-right:6px">
                  {{ row.assigneeType === 'GROUP' ? '客服组' : '客服' }}
                </el-tag>
                <span>{{ row.assigneeName || '-' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="启用" width="90">
              <template #default="{ row }">
                <el-switch :aria-label="'启用规则：' + (row.targetName || matchTypeLabel(row.matchType))" :model-value="row.enabled === 1" @change="toggleRule(row)" />
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="备注" min-width="160" show-overflow-tooltip />
            <el-table-column prop="updatedAt" label="更新时间" width="165" />
            <el-table-column label="操作" width="130" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openRule(row, $event)">编辑</el-button>
                <el-button link type="danger" @click="removeRule(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!loading && !rules.length" description="还没有分配规则，当前所有新订单都会进入公共池" :image-size="80" />
        </el-tab-pane>

        <el-tab-pane label="客服组" name="groups">
          <div class="group-toolbar">
            <span>客服组用于排班场景：组内只从上班中的客服里分配，避免把订单压给已下班的人。</span>
            <el-button type="primary" plain @click="openGroup()">新建客服组</el-button>
          </div>
          <el-table :data="groups" v-loading="loading" stripe>
            <el-table-column prop="name" label="客服组" min-width="150" />
            <el-table-column label="组长" width="120">
              <template #default="{ row }">{{ row.leaderName || '-' }}</template>
            </el-table-column>
            <el-table-column label="成员" min-width="220" show-overflow-tooltip>
              <template #default="{ row }">{{ memberNames(row) }}</template>
            </el-table-column>
            <el-table-column label="上班中" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="onlineCount(row) > 0 ? 'success' : 'info'">
                  {{ onlineCount(row) }}/{{ row.memberCount || 0 }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.enabled === 1 ? 'success' : 'info'">{{ row.enabled === 1 ? '启用' : '停用' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="remark" label="备注" min-width="150" show-overflow-tooltip />
            <el-table-column label="操作" width="130" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openGroup(row)">编辑</el-button>
                <el-button link type="danger" @click="removeGroup(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="交接班次" name="shifts" lazy><CsShiftWindows :staff="staff" /></el-tab-pane>
        <el-tab-pane label="评分统计" name="ratings">
          <div class="rating-summary" v-loading="ratingLoading">
            <div class="rating-summary-card">
              <span>平均评分</span>
              <strong>{{ Number(ratingSummary.average || 0).toFixed(2) }}</strong>
              <small>共 {{ ratingSummary.total || 0 }} 次评价</small>
            </div>
            <div class="rating-summary-card">
              <span>好评率</span>
              <strong>{{ Number(ratingSummary.positiveRate || 0).toFixed(1) }}%</strong>
              <small>4 星及以上</small>
            </div>
            <div class="rating-summary-card">
              <span>五星评价</span>
              <strong>{{ Number(ratingSummary.fiveStarRate || 0).toFixed(1) }}%</strong>
              <small>用户主动评分</small>
            </div>
            <div class="rating-summary-card">
              <span>低分评价</span>
              <strong>{{ ratingSummary.lowScoreCount || 0 }}</strong>
              <small>1–2 星，建议跟进</small>
            </div>
          </div>
          <el-table :data="ratingStaff" stripe>
            <el-table-column label="客服" min-width="170">
              <template #default="{ row }">{{ row.name || ('客服 ' + row.id) }}</template>
            </el-table-column>
            <el-table-column label="平均分" width="120">
              <template #default="{ row }">{{ Number(row.avgRating || 0).toFixed(2) }}</template>
            </el-table-column>
            <el-table-column prop="ratingCount" label="评价数" width="100" />
            <el-table-column prop="fiveStarCount" label="五星" width="90" />
            <el-table-column prop="positiveCount" label="好评" width="90" />
            <el-table-column prop="lowScoreCount" label="低分" width="90" />
            <el-table-column label="满意度" min-width="150">
              <template #default="{ row }">
                <el-progress
                  :percentage="Number(row.ratingCount) ? Math.round(Number(row.positiveCount || 0) / Number(row.ratingCount) * 100) : 0"
                  :stroke-width="7"
                  :show-text="false"
                />
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-if="!ratingLoading && !ratingStaff.length" description="还没有用户评价，结束客服会话后可邀请用户评分" :image-size="80" />

          <div class="rating-recent-title">最近评价</div>
          <el-table :data="ratingRecent" stripe>
            <el-table-column prop="ratedAt" label="评价时间" width="180" />
            <el-table-column prop="csName" label="客服" width="130" />
            <el-table-column label="评分" width="120">
              <template #default="{ row }">
                <span class="rating-stars">{{ '★'.repeat(Number(row.rating || 0)) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="comment" label="评价内容" min-width="260" show-overflow-tooltip>
              <template #default="{ row }">{{ row.comment || '未填写文字评价' }}</template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <CsRoutingRuleDialog v-model="ruleVisible" :rule="editingRule" :saving="saving"
      :category-tree="categoryTree" :products="productOptions" :product-loading="productLoading"
      :staff-options="staffOptions" :group-options="groupOptions"
      @search-products="searchProducts" @save="saveRule" @closed="restoreRuleFocus" />

    <CsRoutingGroupDialog v-model="groupVisible" :seed="groupSeed" :staff-options="staffOptions"
      :saving="saving" @save="saveGroup" />
  </div>
</template>
<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import CsShiftWindows from './CsShiftWindows.vue'
import CsRoutingGroupDialog from './CsRoutingGroupDialog.vue'
import CsRoutingRuleDialog from './CsRoutingRuleDialog.vue'
import { getProductList, getCategoryTree } from '@/api/product'
import {
  csRoutingStaff, csRoutingRules, saveCsRoutingRule, saveCsRoutingRules, deleteCsRoutingRule,
  csRoutingGroups, saveCsRoutingGroup, deleteCsRoutingGroup, csRatingStats
} from '@/api/cs-routing'

const activeTab = ref('rules')
const loading = ref(false)
const saving = ref(false)
const staff = ref([])
const rules = ref([])
const groups = ref([])
const categoryTree = ref([])
const productOptions = ref([])
const productLoading = ref(false)
const ruleVisible = ref(false)
const groupVisible = ref(false)
const ratingLoading = ref(false)
const ratingStats = ref({})
const ratingSummary = computed(() => ratingStats.value.summary || {})
const ratingStaff = computed(() => ratingStats.value.staff || [])
const ratingRecent = computed(() => ratingStats.value.recent || [])

const editingRule = ref(null), addRuleButton = ref(null)
let ruleTrigger = null
const groupSeed = ref(null)

const staffMap = computed(() => Object.fromEntries(staff.value.map(item => [item.id, item])))
const staffOptions = computed(() => staff.value.map(item => ({ value: item.id, label: staffLabel(item) })))
const groupOptions = computed(() => groups.value.filter(item => item.enabled === 1).map(item => ({
  value: item.id, label: item.name + '（上班 ' + onlineCount(item) + '/' + (item.memberCount || 0) + '）'
})))

function matchTypeLabel(value) {
  return ({ PRODUCT: '指定商品', CATEGORY: '商品分类', DEFAULT: '默认规则' })[value] || value
}
function staffLabel(item) {
  const name = item.nickname || item.username || ('客服 ' + item.id)
  return name + (Number(item.online) === 1 ? ' · 上班中' : ' · 已下班')
}
function memberIds(row) {
  return String(row.memberIds || '').split(',').map(value => Number(value)).filter(Boolean)
}
function memberNames(row) {
  const names = memberIds(row).map(id => staffMap.value[id]).filter(Boolean).map(item => item.nickname || item.username)
  if (!names.length) return '-'
  return names.length > 3 ? names.slice(0, 3).join('、') + ' 等' + names.length + '人' : names.join('、')
}
function onlineCount(row) {
  return memberIds(row).filter(id => Number(staffMap.value[id]?.online) === 1).length
}

async function loadAll() {
  loading.value = true
  try {
    const [staffRes, ruleRes, groupRes, categoryRes] = await Promise.all([
      csRoutingStaff(), csRoutingRules(), csRoutingGroups(), getCategoryTree()
    ])
    staff.value = staffRes.data || []
    rules.value = ruleRes.data || []
    groups.value = groupRes.data || []
    categoryTree.value = categoryRes.data || []
    if (!productOptions.value.length) await searchProducts('')
  } catch (error) {
    ElMessage.error('客服分配配置加载失败，请重试')
  } finally {
    loading.value = false
  }
}

async function loadRatings() {
  ratingLoading.value = true
  try {
    ratingStats.value = (await csRatingStats()).data || {}
  } catch (_) {
    ratingStats.value = {}
  } finally {
    ratingLoading.value = false
  }
}

async function searchProducts(keyword) {
  productLoading.value = true
  try {
    const res = await getProductList({ pageNum: 1, pageSize: 30, keyword: keyword || '' })
    productOptions.value = res.data?.records || []
  } catch (_) {
    productOptions.value = []
  } finally {
    productLoading.value = false
  }
}

function openRule(row, event) {
  editingRule.value = row
  ruleTrigger = event.currentTarget
  ruleVisible.value = true
}
function restoreRuleFocus() {
  const trigger = ruleTrigger?.isConnected ? ruleTrigger : addRuleButton.value?.$el
  trigger?.focus()
  ruleTrigger = null
}
async function saveRule(payload) {
  if (saving.value) return
  saving.value = true
  try {
    if (payload.targetIds) await saveCsRoutingRules(payload)
    else await saveCsRoutingRule(payload)
    ElMessage.success('分配规则已保存')
    ruleVisible.value = false
    rules.value = (await csRoutingRules()).data || []
  } catch (_) {
    // request interceptor shows the server message
  } finally {
    saving.value = false
  }
}

async function toggleRule(row) {
  try {
    await saveCsRoutingRule({
      id: row.id,
      matchType: row.matchType,
      targetId: row.targetId,
      assigneeType: row.assigneeType,
      assigneeId: row.assigneeId,
      enabled: row.enabled === 1 ? 0 : 1,
      remark: row.remark
    })
    rules.value = (await csRoutingRules()).data || []
  } catch (_) {}
}

async function removeRule(row) {
  try {
    await ElMessageBox.confirm('确定删除这条分配规则？删除后相关商品会进入公共池或命中下一条规则。', '删除规则', { type: 'warning' })
    await deleteCsRoutingRule(row.id)
    ElMessage.success('规则已删除')
    rules.value = (await csRoutingRules()).data || []
  } catch (_) {}
}

function openGroup(row = null) {
  groupSeed.value = {
    id: row?.id || null,
    name: row?.name || '',
    leaderId: row?.leaderId || null,
    memberIds: row ? memberIds(row) : [],
    enabled: row?.enabled ?? 1,
    remark: row?.remark || ''
  }
  groupVisible.value = true
}

async function saveGroup(payload) {
  if (saving.value || !groupVisible.value) return
  const target = groupSeed.value
  saving.value = true
  try {
    await saveCsRoutingGroup(payload)
    ElMessage.success('客服组已保存')
    if (groupSeed.value === target) groupVisible.value = false
    const [groupRes, staffRes] = await Promise.all([csRoutingGroups(), csRoutingStaff()])
    groups.value = groupRes.data || []
    staff.value = staffRes.data || []
  } catch (_) {
  } finally {
    saving.value = false
  }
}

async function removeGroup(row) {
  try {
    await ElMessageBox.confirm('确定删除客服组“' + row.name + '”？仍被规则使用的客服组不能删除。', '删除客服组', { type: 'warning' })
    await deleteCsRoutingGroup(row.id)
    ElMessage.success('客服组已删除')
    groups.value = (await csRoutingGroups()).data || []
  } catch (_) {}
}

onMounted(() => { loadAll(); loadRatings() })
</script>
<style scoped>
.cs-routing-page .card-header { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.cs-routing-page .card-header > span { color: var(--el-text-color-primary); font-size: 16px; font-weight: 700; }
.rule-note { margin-bottom: 16px; }
.group-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 14px; color: var(--el-text-color-regular); font-size: 12px; }
.rating-summary { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 16px; }
.rating-summary-card { padding: 16px; border-radius: 12px; background: var(--el-fill-color-light); }
.rating-summary-card span { display: block; color: var(--el-text-color-regular); font-size: 12px; }
.rating-summary-card strong { display: block; margin: 7px 0 3px; color: var(--el-text-color-primary); font-size: 26px; line-height: 1.1; }
.rating-summary-card small { color: var(--el-text-color-secondary); font-size: 11px; }
.rating-recent-title { margin: 22px 0 10px; color: var(--el-text-color-primary); font-size: 14px; font-weight: 700; }
.rating-stars { color: var(--el-color-warning); letter-spacing: 2px; }
@media (max-width: 768px) {
  .cs-routing-page .card-header { align-items: flex-start; flex-wrap: wrap; }
  .group-toolbar { align-items: flex-start; flex-direction: column; }
  .rating-summary { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
