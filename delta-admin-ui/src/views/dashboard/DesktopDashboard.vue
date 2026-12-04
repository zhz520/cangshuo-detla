<template>
  <div class="dashboard-desktop" :aria-busy="loading || userLoading || playerLoading">
    <div class="dashboard-heading">
      <h2 class="dashboard-title">{{ isAdmin ? '管理员仪表盘' : '客服工作台' }}</h2>
      <el-button :loading="loading" @click="$emit('refresh')">刷新概览</el-button>
    </div>
    <LoadFeedback :shape="firstRead ? 'dashboard' : undefined" :loading="loading" :error="dashboardError" label="概览" @retry="$emit('retry')" />
    <!-- ==================== 管理员仪表盘 ==================== -->
    <template v-if="!firstRead && isAdmin">

      <!-- 今日核心数据 -->
      <div class="section-label">今日概览</div>
      <div class="overview-grid">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon bg-blue"><el-icon :size="28"><List /></el-icon></div>
          <div class="stat-info">
            <div class="stat-value">{{ stats.todayOrders ?? '-' }}</div>
            <div class="stat-label">今日订单</div>
            <div class="stat-compare" v-if="stats.yesterdayOrders != null">
              昨日 {{ stats.yesterdayOrders }}
              <span :class="diffClass(stats.todayOrders, stats.yesterdayOrders)">{{ diffText(stats.todayOrders, stats.yesterdayOrders) }}</span>
            </div>
          </div>
        </el-card>
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon bg-green"><el-icon :size="28"><Money /></el-icon></div>
          <div class="stat-info">
            <div class="stat-value">¥{{ formatAmount(stats.todayAmount) }}</div>
            <div class="stat-label">今日成交额</div>
            <div class="stat-compare" v-if="stats.yesterdayAmount != null">
              昨日 ¥{{ formatAmount(stats.yesterdayAmount) }}
            </div>
          </div>
        </el-card>
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon bg-purple"><el-icon :size="28"><User /></el-icon></div>
          <div class="stat-info">
            <div class="stat-value">{{ stats.todayNewUsers ?? '-' }}</div>
            <div class="stat-label">今日新增用户</div>
            <div class="stat-compare" v-if="stats.yesterdayNewUsers != null">
              昨日 {{ stats.yesterdayNewUsers }}
            </div>
          </div>
        </el-card>
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon bg-cyan"><el-icon :size="28"><Avatar /></el-icon></div>
          <div class="stat-info">
            <div class="stat-value">{{ stats.todayNewPlayers ?? '-' }}</div>
            <div class="stat-label">今日新增打手</div>
          </div>
        </el-card>
      </div>

      <AnalyticsPanel v-if="analyticsAllowed" class="dashboard-analytics" />

      <!-- 用户统计 + 打手统计 -->
      <div v-if="statisticsAllowed" class="statistics-grid">
        <el-card shadow="hover" :aria-busy="userLoading">
          <template #header><span>用户统计</span></template>
          <LoadFeedback :loading="userLoading" :error="userError" label="用户统计" @retry="loadUserStats" />
          <div class="stat-extra" v-if="paidUserRate != null">付费用户占比：<strong>{{ paidUserRate.toFixed(1) }}%</strong></div>
          <ReadOnlyReport label="新增用户趋势" :columns="userColumns" :rows="newUserTrend" row-key="dt" max-height="300px">
            <template #trend="{ row }">
              <div class="bar-wrapper"><div class="bar bar-purple" :style="{ width: (row.cnt / maxUserCnt * 100) + '%' }" /></div>
            </template>
          </ReadOnlyReport>
        </el-card>
        <el-card shadow="hover" :aria-busy="playerLoading">
          <template #header><span>打手统计</span></template>
          <LoadFeedback :loading="playerLoading" :error="playerError" label="打手统计" @retry="loadPlayerStats" />
          <div style="font-weight:600;font-size:13px">评分分布</div>
          <ReadOnlyReport label="评分分布" :columns="ratingColumns" :rows="playerStats.ratingDistribution || []" row-key="rating_level" style="margin-top:8px">
            <template #rating_level="{ row }">{{ row.rating_level }}★</template>
          </ReadOnlyReport>
          <div style="margin-top:12px;font-weight:600;font-size:13px">收入排行 TOP10</div>
          <ReadOnlyReport label="收入排行 TOP10" :columns="incomeColumns" :rows="playerStats.incomeRank || []" style="margin-top:8px">
            <template #rank="{ index }">{{ index + 1 }}</template>
            <template #total_income="{ row }">¥{{ formatAmount(row.total_income) }}</template>
          </ReadOnlyReport>
        </el-card>
      </div>
    </template>

    <!-- ==================== 客服工作台 ==================== -->
    <template v-else-if="!firstRead">

      <!-- 今日统计 -->
      <div class="section-label">今日统计</div>
      <div class="overview-grid">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon bg-blue"><el-icon :size="28"><List /></el-icon></div>
          <div class="stat-info">
            <div class="stat-value">{{ stats.todayOrders ?? '-' }}</div>
            <div class="stat-label">今日新增订单</div>
          </div>
        </el-card>
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon bg-green"><el-icon :size="28"><CircleCheck /></el-icon></div>
          <div class="stat-info">
            <div class="stat-value">{{ stats.todayCompleted ?? '-' }}</div>
            <div class="stat-label">今日完成订单</div>
          </div>
        </el-card>
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon bg-red"><el-icon :size="28"><Warning /></el-icon></div>
          <div class="stat-info">
            <div class="stat-value">{{ stats.todayComplaints ?? '-' }}</div>
            <div class="stat-label">今日投诉</div>
          </div>
        </el-card>
        <el-card shadow="hover" class="stat-card">
          <div class="stat-icon bg-cyan"><el-icon :size="28"><Avatar /></el-icon></div>
          <div class="stat-info">
            <div class="stat-value">{{ stats.activePlayers ?? '-' }}</div>
            <div class="stat-label">在线打手</div>
          </div>
        </el-card>
      </div>

      <!-- 待指派订单列表 -->
      <el-card shadow="hover" style="margin-top: 16px" v-if="stats.pendingOrders && stats.pendingOrders.length">
        <template #header><span>待指派订单 <el-tag type="danger" size="small">{{ stats.pendingAssign }}</el-tag></span></template>
        <ReadOnlyReport label="待指派订单" :columns="pendingColumns" :rows="stats.pendingOrders" row-key="orderNo" min-width="560px">
          <template #productName="{ row }">
            <el-tooltip :content="row.productName" :disabled="!row.productName" placement="top">
              <span class="product-name" tabindex="0">{{ row.productName }}</span>
            </el-tooltip>
          </template>
          <template #amount="{ row }">¥{{ row.amount }}</template>
        </ReadOnlyReport>
      </el-card>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted } from 'vue'
import { List, Money, User, Avatar, Warning, CircleCheck } from '@element-plus/icons-vue'
import ReadOnlyReport from '@/components/ReadOnlyReport.vue'
import AnalyticsPanel from './AnalyticsPanel.vue'
import LoadFeedback from '@/components/LoadFeedback.vue'
import { useLoadTask } from '@/composables/useLoadTask'
import { can } from '@/utils/staff-permissions'
import { getStatisticsUser, getStatisticsPlayer } from '@/api/dashboard'

const props = defineProps({ stats: Object, isAdmin: Boolean, loading: Boolean, dashboardError: String })
defineEmits(['refresh', 'retry'])
const firstRead = computed(() => props.loading && !Object.keys(props.stats || {}).length)
const analyticsAllowed = computed(() => can('order.read'))
const statisticsAllowed = computed(() => props.isAdmin && can('finance.read'))

const userColumns = [
  { key: 'dt', label: '日期', width: '120px' }, { key: 'cnt', label: '新增用户' }, { key: 'trend', label: '趋势' }
]
const ratingColumns = [{ key: 'rating_level', label: '评分', width: '80px' }, { key: 'cnt', label: '人数' }]
const incomeColumns = [
  { key: 'rank', label: '#', width: '50px' }, { key: 'nickname', label: '昵称', wide: true }, { key: 'total_income', label: '总收入' }
]
const pendingColumns = [
  { key: 'orderNo', label: '订单号', wide: true }, { key: 'productName', label: '商品', wide: true },
  { key: 'amount', label: '金额', width: '100px' }, { key: 'createdAt', label: '下单时间', width: '170px' }
]

// 用户统计 & 打手统计（admin 独有）
const { data: userStats, loading: userLoading, error: userError, run: loadUserStats } = useLoadTask(async () => (await getStatisticsUser({ silent: true })).data || {}, {})
const newUserTrend = computed(() => userStats.value.newUserTrend || [])
const paidUserRate = computed(() => userStats.value.paidUserRate ?? null)
const maxUserCnt = computed(() => Math.max(...newUserTrend.value.map(r => r.cnt), 1))

const { data: playerStats, loading: playerLoading, error: playerError, run: loadPlayerStats } = useLoadTask(async () => (await getStatisticsPlayer({ silent: true })).data || {}, {})

// 格式化金额
function formatAmount(val) {
  if (val == null || val === '-') return '—'
  return Number(val).toFixed(2)
}

// 对比差值
function diffText(cur, prev) {
  const d = Number(cur || 0) - Number(prev || 0)
  if (d > 0) return `↑${d}`
  if (d < 0) return `↓${Math.abs(d)}`
  return '-'
}
function diffClass(cur, prev) {
  const d = Number(cur || 0) - Number(prev || 0)
  if (d > 0) return 'diff-up'
  if (d < 0) return 'diff-down'
  return ''
}

onMounted(() => {
  if (statisticsAllowed.value) {
    loadUserStats()
    loadPlayerStats()
  }
})
</script>

<style lang="scss" scoped>
.dashboard-heading { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 18px; }
.dashboard-heading .dashboard-title { margin-bottom: 0; }
.dashboard-title {
  position: relative;
  margin: 0 0 18px;
  padding-left: 12px;
  font-size: 22px;
  line-height: 1.25;
  color: #17191c;
  font-weight: 800;
  &::before {
    content: "";
    position: absolute;
    left: 0;
    top: 3px;
    width: 4px;
    height: 22px;
    border-radius: 999px;
    background: #17191c;
  }
}
.section-label {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #666b73;
  margin: 20px 0 10px;
  font-weight: 700;
  letter-spacing: 0;
  &::after {
    content: "";
    flex: 1;
    height: 1px;
    background: #e6e7e9;
  }
  &:first-of-type { margin-top: 0; }
}

// 统计卡片
.stat-card {
  display: flex;
  align-items: center;
  margin-bottom: 0;
  border: 1px solid #e6e7e9;
  border-radius: 8px;
  overflow: hidden;
  transition: transform 0.18s ease, box-shadow 0.18s ease, border-color 0.18s ease;
  :deep(.el-card__body) {
    display: flex;
    align-items: center;
    gap: 16px;
    padding: 18px;
    width: 100%;
    min-height: 104px;
    background: linear-gradient(180deg, #ffffff, #fafafb);
  }
  &:hover {
    transform: translateY(-2px);
    border-color: #d8dadd;
  }
  &.mini :deep(.el-card__body) {
    justify-content: center;
    text-align: center;
    min-height: 92px;
  }
}
.alert-card.has-alert {
  border-left: 4px solid #c94f59;
}
.stat-icon {
  width: 52px;
  height: 52px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  flex-shrink: 0;
}
.bg-blue { background: #f3f4f5; color: #17191c; }
.bg-green { background: #f3f4f5; color: #17191c; }
.bg-purple { background: #f3f4f5; color: #17191c; }
.bg-cyan { background: #f3f4f5; color: #17191c; }
.bg-red { background: #f3f4f5; color: #17191c; }
.bg-orange { background: #f3f4f5; color: #17191c; }
.bg-yellow { background: #f3f4f5; color: #17191c; }

.stat-info {
  flex: 1;
  min-width: 0;
}
.stat-value {
  font-size: 27px;
  font-weight: 800;
  line-height: 1.2;
  color: #17191c;
}
.stat-label {
  font-size: 13px;
  color: #666b73;
  margin-top: 4px;
  font-weight: 600;
}
.stat-compare {
  font-size: 12px;
  color: #73777e;
  margin-top: 2px;
}
.diff-up { color: #c94f59; margin-left: 4px; }
.diff-down { color: #347a5b; margin-left: 4px; }

.text-danger { color: #c94f59 !important; }
.text-warning { color: #996b30 !important; }
.text-primary { color: #17191c !important; }

.stat-value.text-danger,
.stat-value.text-warning {
  color: #17191c !important;
}
.has-alert .stat-value.text-danger { color: #c94f59 !important; }
.has-alert .stat-value.text-warning { color: #996b30 !important; }

// 趋势条
.bar-wrapper {
  background: #eeeff1;
  border-radius: 999px;
  height: 14px;
  overflow: hidden;
}
.bar {
  height: 100%;
  background: linear-gradient(90deg, #555b63, #17191c);
  border-radius: 999px;
  min-width: 4px;
  transition: width 0.3s;
  &.bar-purple {
    background: linear-gradient(90deg, #7b8087, #41464e);
  }
}
.stat-extra {
  padding: 8px 0 12px;
  color: #555b63;
  font-size: 13px;
}

:deep(.el-card:not(.stat-card)) {
  border-radius: 8px;
}

:deep(.el-card__header) {
  font-weight: 700;
}

.overview-grid, .statistics-grid { display: grid; gap: 12px 16px; grid-template-columns: repeat(4, minmax(0, 1fr)); }
.statistics-grid { margin-top: 16px; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.product-name { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
@media (max-width: 1200px) {
  .overview-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 1024px) {
  .statistics-grid { grid-template-columns: minmax(0, 1fr); }
  .stat-value { overflow-wrap: anywhere; word-break: break-word; }
}
@media (max-width: 600px) {
  .dashboard-title { font-size: 20px; }
  .stat-card :deep(.el-card__body) { flex-direction: column; align-items: flex-start; gap: 10px; padding: 12px; }
  .stat-card.mini :deep(.el-card__body) { align-items: center; }
  .stat-icon { width: 40px; height: 40px; }
  .stat-info { width: 100%; }
  .stat-value { font-size: 22px; }
  .stat-compare { overflow-wrap: anywhere; word-break: break-word; }
}
@media (max-width: 360px) {
  .overview-grid { grid-template-columns: minmax(0, 1fr); }
  .stat-card :deep(.el-card__body) { flex-direction: row; align-items: center; }
}
</style>
