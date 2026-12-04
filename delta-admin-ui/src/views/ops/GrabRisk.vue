<template>
  <main class="page-container ops-topic">
    <header class="topic-block">
      <h1>抢单风控</h1><p class="scope-note">仅记录和复核观察事件。白名单不跳过抢单验证，也不改变资金或账号状态。</p>
      <div class="topic-tabs" role="group" aria-label="风控视图">
        <el-button v-for="item in tabs" :key="item.key" :aria-pressed="tab === item.key" :type="tab === item.key ? 'primary' : 'default'" @click="selectTab(item.key)">{{ item.label }}</el-button>
      </div>
    </header>
    <template v-if="tab === 'events'">
      <section class="topic-block"><h2>事件概览</h2><p class="scope-note">{{ overviewBasis }}</p>
        <AsyncState shape="stat" :loading="overview.loading.value" :error="overview.error.value" @retry="loadOverview">
          <div v-if="overview.data.value" class="topic-results">
            <TopicMetrics :metrics="riskMetrics" :values="overview.data.value" />
            <TopicChart title="按原因统计事件" :rows="overview.data.value.byReason" label-key="label" :metrics="reasonMetrics" />
          </div>
        </AsyncState>
      </section>
    </template>
    <section class="topic-block">
      <div class="section-head"><h2>{{ tab === 'events' ? '筛选事件' : '筛选白名单' }}</h2>
        <el-button v-if="canWrite && tab === 'whitelist'" type="primary" @click="openEditor('add')">添加限时白名单</el-button>
      </div>
      <form class="topic-filters" @submit.prevent="query">
        <label>打手 ID<input v-model.trim="draft.playerId" inputmode="numeric" pattern="[1-9][0-9]*" maxlength="19" placeholder="全部打手"></label>
        <label v-if="tab === 'events'">事件原因<select v-model="draft.reason"><option value="">全部原因</option>
          <option v-for="r in reasonChoices" :key="r.value" :value="r.value">{{ r.label }}</option>
        </select></label>
        <label v-if="tab === 'events'">复核状态<select v-model="draft.status"><option value="">全部状态</option><option v-for="s in statusChoices" :value="s.value" :key="s.value">{{ s.label }}</option></select></label>
        <label v-if="tab === 'whitelist'">显示范围<select v-model="draft.includeRevoked"><option :value="false">不含已移除</option><option :value="true">含历史记录</option></select></label>
        <el-button type="primary" native-type="submit">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </form>
    </section>
    <AsyncState shape="table" :loading="list.loading.value" :error="list.error.value" @retry="loadList">
      <TopicRows v-if="list.data.value" :title="tab === 'events' ? '风险事件' : '限时白名单'"
        :empty="tab === 'events' ? '没有符合条件的风险事件' : '没有符合条件的白名单记录'"
        :columns="tab === 'events' ? eventColumns : whitelistColumns" v-bind="list.data.value" :page="page" :size="size" @page="setPage">
        <template v-if="canWrite" #action="{ row }">
          <el-button v-if="tab === 'events' && canReview(row)" @click="openEditor('review', row)">复核</el-button>
          <template v-else-if="tab === 'whitelist' && canMaintain(row)">
            <el-button @click="openEditor('edit', row)">调整期限</el-button><el-button @click="openEditor('remove', row)">移除</el-button>
          </template><span v-else>—</span>
        </template>
      </TopicRows>
    </AsyncState>
    <RiskEditor v-if="editor" v-bind="editor" :submit="save" @close="editor = null" @saved="refreshAfterSave" />
  </main>
</template>
<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import AsyncState from '@/components/AsyncState.vue'
import { can, isDemoSession } from '@/utils/staff-permissions'
import { getRiskOverview, getRiskEvents, getRiskWhitelist, mutateRisk } from '@/api/ops-analytics'
import { useTopicRead } from './useTopicRead'
import { overviewBasis, riskMetrics, reasonMetrics, reasonChoices, riskOverview, statusChoices, eventColumns, whitelistColumns, canReview, canMaintain, riskPage } from './risk-model'
import TopicChart from './TopicChart.vue'
import TopicMetrics from './TopicMetrics.vue'
import TopicRows from './TopicRows.vue'
import RiskEditor from './RiskEditor.vue'
import './topics.css'

const tabs = [{ key: 'events', label: '事件与复核' }, { key: 'whitelist', label: '限时白名单' }]
const tab = ref('events'), page = ref(1), size = 20, editor = ref(null)
const draft = reactive({ playerId: '', status: '', reason: '', includeRevoked: false }), applied = ref({})
const canWrite = computed(() => can('system.manage') && !isDemoSession())
const overview = useTopicRead(async () => {
  const { data } = await getRiskOverview()
  return riskOverview(data)
})
const list = useTopicRead(async (target, params) => {
  const { data } = await (target === 'events' ? getRiskEvents(params) : getRiskWhitelist(params))
  return riskPage(data)
})
function loadOverview() { return overview.run() }
function loadList() { return list.run(tab.value, { ...applied.value, page: page.value, size }) }
function setPage(next) { page.value = next; loadList() }
function query() {
  applied.value = { ...(draft.playerId && { playerId: draft.playerId }), ...(tab.value === 'events' && draft.status && { status: draft.status }),
    ...(tab.value === 'events' && draft.reason && { reason: draft.reason }), ...(tab.value === 'whitelist' && { includeRevoked: draft.includeRevoked }) }
  setPage(1)
}
function reset() { Object.assign(draft, { playerId: '', status: '', reason: '', includeRevoked: false }); query() }
function selectTab(next) {
  if (tab.value === next) return
  tab.value = next; reset()
  if (next === 'events') loadOverview()
}
function openEditor(mode, row = null) { if (canWrite.value) editor.value = { mode, row } }
// 风控页面不向演示账号开放写操作；系统管理权限仍由对应的服务端接口核验。
function save(mode, row, payload) {
  if (!canWrite.value) throw new Error('当前账号不能维护风控记录')
  return mutateRisk(mode, row, payload)
}
function refreshAfterSave() {
  editor.value = null; ElMessage.success('已保存'); setPage(1); loadOverview()
}
onMounted(() => { loadOverview(); loadList() })
</script>
<style scoped>
.topic-tabs { margin-top: 12px; }
.topic-metrics { margin-top: 12px; }
</style>
