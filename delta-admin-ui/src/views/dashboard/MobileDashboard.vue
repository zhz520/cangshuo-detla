<template>
  <section class="mobile-dashboard" :aria-busy="loading || analyticsLoading">
    <header class="dash-header">
      <h1>工作台</h1>
      <div class="head-meta">
        <time>{{ dateLabel }}</time>
        <button v-if="shiftError" class="shift-toggle" type="button" :disabled="shiftLoading" @click="loadShift">排班重试</button>
        <span v-else-if="isAdmin" class="duty-state"><i :class="{ online: shift.onDutyCs > 0 }" />当班 {{ shift.onDutyCs ?? '—' }} 人</span>
        <button v-else class="shift-toggle" type="button" :aria-pressed="shiftReady ? shift.online : undefined" :disabled="!shiftReady || shiftLoading" @click="changeShift"><i :class="{ online: shift.online }" />{{ !shiftReady ? '排班同步中' : shift.online ? '下班打卡' : '上班打卡' }}</button>
      </div>
      <RouterLink to="/h5/modules" class="icon-link" aria-label="全部功能"><H5Icon name="grid" /></RouterLink>
      <RouterLink to="/h5/profile" class="icon-link" :aria-label="roleLabel + '账号'"><StaffAvatar :size="34" :thumbnail-width="120" /></RouterLink>
    </header>

    <section class="dash-card">
      <div class="dash-heading"><h2>今日待办</h2><span v-if="summary?.urgent" class="urgent-count">{{ summary.urgent }} 项紧急</span>
        <RouterLink class="text-link" to="/h5/tasks">全部<H5Icon name="chevron" /></RouterLink>
      </div>
      <H5EmptyState v-if="error" type="error" :label="error" @retry="refreshAll" />
      <H5EmptyState v-if="workbench.error" type="error" :label="workbench.error" @retry="workbench.refresh" />
      <H5PageSkeleton v-if="(loading || workbench.loading) && !summary && !Object.keys(stats).length" type="dashboard" />
      <div v-else class="status-grid" :style="{ '--columns': statusTiles.length || 1 }">
        <button v-for="item in statusTiles" :key="item.key" type="button" @click="item.kind !== undefined ? openTasks(item.kind) : go(item.route)">
          <strong :class="{ urgent: item.alert }">{{ item.count }}</strong><span>{{ item.label }}</span>
        </button>
      </div>
      <div class="dash-foot">
        <RouterLink to="/h5/tasks?tab=handled">今日已处理 {{ summary?.handledToday ?? '—' }} 项 <H5Icon name="chevron" /></RouterLink>
        <button type="button" :disabled="loading || analyticsLoading || shiftLoading || workbench.loading" @click="refreshAll" aria-label="刷新工作台"><H5Icon name="refresh" /></button>
      </div>
    </section>

    <section v-if="analyticsAllowed" class="dash-card dash-revenue-card">
      <div class="dash-heading"><h2>今日数据</h2><small>北京时间</small></div>
      <H5EmptyState v-if="analyticsError" type="error" :label="analyticsError" @retry="loadAnalytics" />
      <H5PageSkeleton v-if="analyticsLoading && !analytics" type="dashboard" />
      <template v-if="analytics">
        <div class="daily-revenue"><span>今日已收款</span><strong>{{ formatMoney(today.revenue) }}</strong></div>
        <div class="today-grid"><div v-for="metric in todayMetrics" :key="metric.key"><strong>{{ metric.value }}</strong><span>{{ metric.label }}</span></div></div>
      </template>
      <H5EmptyState v-else-if="!analyticsLoading && !analyticsError" label="暂无运营数据" />
    </section>

    <section v-if="shortcuts.length" class="dash-card">
      <div class="dash-heading"><h2>常用功能</h2></div>
      <div class="icon-grid">
        <RouterLink v-for="entry in shortcuts" :key="entry.route" :to="h5Path(entry.route)">
          <span class="tool-icon"><H5Icon :name="entry.glyph" animated /><i v-if="entry.badge" class="tool-badge">{{ entry.badge > 99 ? '99+' : entry.badge }}</i></span>
          <span>{{ entry.label }}</span>
        </RouterLink>
      </div>
    </section>

    <section v-if="analyticsAllowed && analytics" class="dash-card">
      <div class="dash-heading"><h2>人员状态</h2></div>
      <div class="presence-line">
        <button type="button" @click="openPlayers('ONLINE')"><strong>{{ presence.onlinePlayers ?? '—' }}</strong><span>在线打手</span></button>
        <button type="button" @click="openPlayers('OFFLINE')"><strong>{{ presence.offlinePlayers ?? '—' }}</strong><span>离线打手</span></button>
        <button type="button" @click="openPlayers('FROZEN')"><strong>{{ presence.frozenPlayers ?? '—' }}</strong><span>冻结打手</span></button>
        <div><strong>{{ presence.onDutyCs ?? '—' }}</strong><span>当班客服</span></div>
      </div>
    </section>

    <DeferredDrawer v-model="playersOpen" size="100%" :title="scopeTitle + '打手'" append-to-body>
      <div class="player-search">
        <el-input v-model="playerKeyword" clearable placeholder="搜索昵称或打手 ID" @keyup.enter="searchPlayers" @clear="searchPlayers" />
        <el-button type="primary" @click="searchPlayers">查询</el-button>
      </div>
      <H5EmptyState v-if="playersError" type="error" :label="playersError" @retry="loadPlayers" />
      <H5PageSkeleton v-if="playersLoading && !playerRows.length" />
      <div v-if="playerRows.length" class="player-list">
        <article v-for="row in playerRows" :key="row.id">
          <el-avatar :size="42" :src="row.avatar">{{ String(row.nickname || '打').slice(0, 1) }}</el-avatar>
          <div><strong>{{ row.nickname || ('打手 ' + row.id) }}</strong><span>{{ row.levelName || '未分等级' }} · 进行中 {{ row.activeOrderCount || 0 }}</span></div>
        </article>
      </div>
      <H5EmptyState v-else-if="!playersLoading && !playersError" label="没有符合条件的打手" />
      <div v-if="playerTotal > playerPageSize" class="player-pager">
        <el-button :disabled="playerPage <= 1 || playersLoading" @click="changePlayerPage(playerPage - 1)">上一页</el-button>
        <span>{{ playerPage }} / {{ Math.ceil(playerTotal / playerPageSize) }}</span>
        <el-button :disabled="playerPage * playerPageSize >= playerTotal || playersLoading" @click="changePlayerPage(playerPage + 1)">下一页</el-button>
      </div>
    </DeferredDrawer>
  </section>
</template>

<script setup>
import { DeferredDrawer } from '@/utils/deferred-overlay'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { getDashboardAnalytics, getDashboardPlayers } from '@/api/dashboard'
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
import H5PageSkeleton from '@/components/h5/H5PageSkeleton.vue'
import H5Icon from '@/components/h5/H5Icon.vue'
import StaffAvatar from '@/components/StaffAvatar.vue'
import { can } from '@/utils/staff-permissions'
import { platformFeatureAllowed } from '@/utils/platform-feature-visibility'
import { h5Path } from '@/utils/h5-route'
import { buildNavigation } from '@/utils/navigation'
import { buildMobileNavigationSections } from '@/utils/mobile-navigation'
import { useWorkbenchStore } from '@/stores/workbench'
import { getShiftStatus, toggleShift } from '@/api/shift'

const props = defineProps({
  stats: { type: Object, default: () => ({}) },
  isAdmin: Boolean,
  loading: Boolean,
  error: String
})
const emit = defineEmits(['refresh'])
const router = useRouter()
const workbench = useWorkbenchStore()
const summary = computed(() => workbench.summary)
const dateLabel = new Intl.DateTimeFormat('zh-CN', { timeZone:'Asia/Shanghai', month:'long', day:'numeric' }).format(new Date())
const roleLabel = computed(() => props.isAdmin ? '管理员' : '客服')
const shift = ref({ online:null, onDutyCs:null })
const shiftReady = ref(false)
const shiftLoading = ref(false)
const shiftError = ref('')
async function loadShift() {
  shiftLoading.value = true
  shiftError.value = ''
  try {
    const { data } = await getShiftStatus()
    shift.value = { ...shift.value, ...(data || {}) }
    shiftReady.value = props.isAdmin ? data?.onDutyCs != null : typeof data?.online === 'boolean'
  } catch (loadError) {
    shiftError.value = loadError?.message || '排班状态暂不可用'
  } finally {
    shiftLoading.value = false
  }
}

async function changeShift() {
  if (props.isAdmin || shiftLoading.value || !shiftReady.value) return
  shiftLoading.value = true
  shiftError.value = ''
  try {
    const { data } = await toggleShift(!shift.value.online)
    shift.value = { ...shift.value, ...(data || {}) }
    emit('refresh')
  } catch (loadError) {
    shiftError.value = loadError?.message || '无法切换上班状态'
  } finally {
    shiftLoading.value = false
  }
}

function firstNumber(...values) {
  for (const value of values) {
    if (value == null) continue
    const number = Number(value)
    if (Number.isFinite(number)) return number
  }
  return '—'
}

function category(kind) {
  return (summary.value?.categories || []).find(item => item.kind === kind) || {}
}

const statusTiles = computed(() => {
  const definitions = [
    { key: 'assign', label: '待指派', count: firstNumber(props.stats.pendingAssign, category('ASSIGN').pending), route: '/order/list?status=PAID', alert: firstNumber(category('ASSIGN').urgent) > 0, allowed: can('order.read') },
    { key: 'progress', label: '服务中', count: firstNumber(props.stats.inProgress), route: '/order/list?status=IN_PROGRESS', allowed: can('order.read') },
    { key: 'refund', label: '退款审批', count: firstNumber(category('REFUND').pending), kind: 'REFUND', alert: firstNumber(category('REFUND').pending) > 0, allowed: can('order.refund') },
    { key: 'complaint', label: '投诉处理', count: firstNumber(category('COMPLAINT').pending), route: '/complaint', alert: firstNumber(category('COMPLAINT').pending) > 0, allowed: can('order.manage') },
    { key: 'withdraw', label: '提现审核', count: firstNumber(category('WITHDRAW').pending), route: '/withdraw', alert: firstNumber(category('WITHDRAW').pending) > 0, allowed: props.isAdmin && can('withdraw.review') },
    { key: 'audit', label: '待审核', count: !summary.value ? '—' : ['ENROLLMENT', 'MATERIAL', 'IDENTITY', 'PRIVACY', 'RELAY', 'REPLACE'].reduce((sum, kind) => sum + Number(category(kind).pending || 0), 0), kind: '', allowed: can('player.manage') || can('media.review') || can('user.manage') }
  ]
  return definitions.filter(item => item.allowed).slice(0, 4)
})

const analyticsAllowed = computed(() => can('order.read'))
const analytics = ref(null)
const analyticsLoading = ref(false)
const analyticsError = ref('')
let analyticsRequest = 0
const today = computed(() => analytics.value?.today || {})
const presence = computed(() => analytics.value?.presence || {})
const todayMetrics = computed(() => [
  { key: 'visitors', label: '访客数', value: formatNumber(today.value.uniqueVisitors) },
  { key: 'orders', label: '有效订单', value: formatNumber(today.value.effectiveOrders) },
  { key: 'active', label: '登录日活', value: formatNumber(today.value.activeUsers) },
  { key: 'new', label: '新增用户', value: formatNumber(today.value.newUsers) }
])

async function loadAnalytics() {
  if (!analyticsAllowed.value) return
  const requestId = ++analyticsRequest
  analyticsLoading.value = true
  analyticsError.value = ''
  try {
    const response = await getDashboardAnalytics({ silent: true, loading: false })
    if (requestId === analyticsRequest) analytics.value = response.data || null
  } catch (loadError) {
    if (requestId === analyticsRequest) analyticsError.value = loadError?.message || '运营数据暂不可用'
  } finally {
    if (requestId === analyticsRequest) analyticsLoading.value = false
  }
}

// Only promote routes that survived the same role, permission and entitlement checks as the directory.
const preferred = [
  ['/product/list','box'], ['/product/category','category'], ['/user/list','user'], ['/chat/service','headset'],
  ['/settlements','wallet'], ['/statistics/income-daily','analytics'], ['/system/config','settings'],
  ['/player','users'], ['/order/list','orders'], ['/complaint','alert'], ['/deposit-refunds','refund']
]
const shortcuts = computed(() => {
  const role = props.isAdmin ? 'admin' : 'cs'
  const groups = buildNavigation(router.options.routes, role, can, platformFeatureAllowed)
  const entries = buildMobileNavigationSections(groups, [], workbench.badges.menu).flatMap(group => group.items)
  const byPath = new Map(entries.map(item => [item.route, item]))
  return preferred.filter(([path]) => byPath.has(path)).slice(0, 8)
    .map(([path, glyph]) => ({ ...byPath.get(path), glyph }))
})

function formatNumber(value) {
  const number = Number(value)
  return value != null && Number.isFinite(number) ? number.toLocaleString('zh-CN', { maximumFractionDigits: 0 }) : '—'
}

function formatMoney(value) {
  const number = Number(value)
  return value != null && Number.isFinite(number) ? '¥' + number.toLocaleString('zh-CN', { minimumFractionDigits:2, maximumFractionDigits:2 }) : '—'
}

function go(route) {
  router.push(h5Path(route))
}

function openTasks(kind) {
  router.push({ path:'/h5/tasks', query:kind ? { kind } : {} })
}

function refreshAll() {
  emit('refresh')
  loadAnalytics()
  loadShift()
}

const playersOpen = ref(false)
const playerScope = ref('ONLINE')
const scopeTitle = computed(() => ({ ONLINE: '在线', OFFLINE: '离线', FROZEN: '冻结' }[playerScope.value] || '全部'))
const playerKeyword = ref('')
const playerRows = ref([])
const playerTotal = ref(0)
const playerPage = ref(1)
const playerPageSize = 20
const playersLoading = ref(false)
const playersError = ref('')
let playerRequest = 0

function openPlayers(scope) {
  playerScope.value = scope
  playerKeyword.value = ''
  playerPage.value = 1
  playerRows.value = []
  playerTotal.value = 0
  playersOpen.value = true
  loadPlayers()
}

async function loadPlayers() {
  const requestId = ++playerRequest
  playersLoading.value = true
  playersError.value = ''
  try {
    const response = await getDashboardPlayers({ scope: playerScope.value, page: playerPage.value, pageSize: playerPageSize, keyword: playerKeyword.value.trim() }, { silent: true, loading: false })
    if (requestId !== playerRequest) return
    playerRows.value = response.data?.rows || []
    playerTotal.value = Number(response.data?.total || 0)
  } catch (loadError) {
    if (requestId === playerRequest) playersError.value = loadError?.message || '打手列表暂不可用'
  } finally {
    if (requestId === playerRequest) playersLoading.value = false
  }
}

function searchPlayers() {
  playerPage.value = 1
  loadPlayers()
}

function changePlayerPage(page) {
  playerPage.value = page
  loadPlayers()
}

onMounted(() => { loadAnalytics(); loadShift() })
</script>

<style scoped>
.mobile-dashboard { display:grid; gap:12px; min-width:0; color:var(--h5-text); }
.mobile-dashboard :is(h1,h2,p) { margin:0; }
.mobile-dashboard :is(button,a) { font:inherit; color:inherit; text-decoration:none; cursor:pointer; touch-action:manipulation; }
.mobile-dashboard button { border:0; background:transparent; }
.mobile-dashboard :is(button,a):focus-visible { outline:2px solid var(--h5-accent); outline-offset:2px; }
.mobile-dashboard :is(button:not(:disabled),a):active { opacity:.7; }
.mobile-dashboard button:disabled { opacity:.55; cursor:default; }
.dash-header,.dash-heading,.dash-foot { display:flex; min-width:0; align-items:center; gap:8px; }
.dash-header h1 { flex:none; font-size:24px; letter-spacing:-.04em; }
.dash-header .icon-link,.dash-foot button { display:grid; place-items:center; min-width:44px; min-height:44px; }
.head-meta { flex:1; min-width:0; display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
.head-meta time,.dash-heading small,.duty-state { color:var(--h5-muted); font-size:12px; }
.duty-state,.dash-header .shift-toggle { display:inline-flex; align-items:center; gap:5px; white-space:nowrap; }
.dash-header .shift-toggle { min-height:44px; padding:0; color:var(--h5-accent); font-size:12px; }
.head-meta i { width:6px; height:6px; border-radius:50%; background:var(--h5-muted); }
.head-meta .online { background:var(--h5-success); }
@media(max-width:360px) { .dash-header,.head-meta { gap:4px; } .dash-header h1 { font-size:21px; } }
.dash-card { min-width:0; padding:14px 16px; border-radius:var(--h5-radius,18px); background:var(--h5-surface); }
.dash-heading { min-height:32px; margin-bottom:8px; }
.dash-heading h2 { font-size:17px; line-height:1.4; }
.dash-heading small,.dash-heading .text-link { margin-left:auto; }
.dash-heading .text-link { min-width:var(--h5-target,44px); }
.urgent-count { color:var(--h5-danger); font-size:12px; }
.mobile-dashboard .text-link,.dash-foot a { display:inline-flex; align-items:center; justify-content:center; min-height:44px; color:var(--h5-accent); font-size:13px; }
.text-link :deep(svg),.dash-foot :deep(svg) { width:16px; height:16px; }
.dash-foot { justify-content:space-between; border-top:1px solid var(--h5-border); margin-top:8px; }
.dash-foot a,.dash-foot button { color:var(--h5-muted); }
.status-grid,.presence-line,.today-grid,.icon-grid { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:8px; }
.status-grid { grid-template-columns:repeat(var(--columns),minmax(0,1fr)); }
.status-grid button,.presence-line > *,.today-grid > div { display:grid; align-content:center; justify-items:center; gap:5px; padding:4px 0; min-width:0; min-height:48px; }
.status-grid strong,.presence-line strong,.today-grid strong,.daily-revenue strong { font-variant-numeric:tabular-nums; overflow-wrap:anywhere; line-height:1.15; }
.status-grid strong { font-size:25px; }.status-grid strong.urgent { color:var(--h5-danger); }
.status-grid span,.presence-line span,.today-grid span { color:var(--h5-muted); font-size:12px; }
.dash-card.dash-revenue-card,.dash-revenue-card .daily-revenue { background:var(--h5-hero); color:var(--h5-hero-text); }
.dash-revenue-card :is(h2,strong) { color:var(--h5-hero-text); }
.dash-revenue-card :is(.dash-heading small,.daily-revenue span,.today-grid span) { color:var(--h5-hero-muted); }
.dash-revenue-card .today-grid { border-color:color-mix(in srgb,var(--h5-hero-muted) 30%,transparent); }
.daily-revenue { display:grid; gap:5px; padding:4px 0 14px; }
.daily-revenue span { font-size:13px; color:var(--h5-muted); }.daily-revenue strong { font-size:clamp(27px,7vw,36px); letter-spacing:-.04em; }
.today-grid { border-top:1px solid var(--h5-border); padding-top:8px; }
.icon-grid { row-gap:8px; }
.icon-grid a > span:last-child { text-wrap:balance; line-height:1.45; }
.icon-grid a { display:grid; justify-items:center; align-content:start; min-width:0; min-height:54px; gap:7px; padding:5px 0; font-size:13px; text-align:center; overflow-wrap:anywhere; }
.tool-icon { position:relative; display:grid; place-items:center; width:36px; height:36px; background:transparent; }
.tool-badge { position:absolute; left:65%; top:-4px; padding:0 4px; border-radius:99px; color:var(--h5-on-badge); background:var(--h5-badge); font:600 11px/16px sans-serif; }
.player-search,.player-pager,.player-list article { display:flex; align-items:center; gap:10px; }
.player-search { margin-bottom:12px; }
.player-list article { padding:12px 0; border-bottom:1px solid var(--app-border-soft); }.player-list article > div { min-width:0; display:grid; gap:4px; }
.player-list strong { overflow-wrap:anywhere; }.player-list span,.empty-copy,.player-pager { color:var(--app-text-muted); font-size:13px; }
.player-pager { justify-content:center; margin-top:16px; }
@media(max-width:360px) { .dash-card { padding:12px; } .status-grid,.presence-line,.today-grid,.icon-grid { gap:4px; } }
</style>
