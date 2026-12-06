<template>
  <component :is="embedded ? 'div' : ElCard">
    <PageHeader v-if="!embedded" class="standalone-header" title="通知发送记录" description="查看公众号和短信通知的发送、重试与失败结果。">
      <template #actions>
        <el-button v-if="active==='wechat' && retryableFailedCount > 0" type="primary" plain :loading="batchRetrying" @click="confirmBatchRetry">
          一键重试失败（{{ retryableFailedCount }}）
        </el-button>
        <el-button @click="load">刷新</el-button>
      </template>
    </PageHeader>
    <div v-else class="embedded-toolbar">
      <div v-if="channel" class="embedded-channel-title">
        <strong>{{ channel === 'sms' ? '本地业务通知（最近 300 条）' : '公众号通知发送记录' }}</strong>
      </div>
      <el-tabs v-else v-model="active" class="embedded-tabs" @tab-change="onTabChange">
        <el-tab-pane v-if="officialEnabled" label="公众号通知" name="wechat"/>
        <el-tab-pane label="短信通知" name="sms"/>
      </el-tabs>
      <div class="embedded-actions">
        <el-button v-if="active==='wechat' && retryableFailedCount > 0" type="primary" plain size="small" :loading="batchRetrying" @click="confirmBatchRetry">
          一键重试失败（{{ retryableFailedCount }}）
        </el-button>
        <el-button size="small" @click="load">刷新记录</el-button>
      </div>
    </div>
    <el-tabs v-if="!embedded && !channel" v-model="active" @tab-change="onTabChange">
      <el-tab-pane v-if="officialEnabled" label="公众号通知" name="wechat"/>
      <el-tab-pane label="短信通知" name="sms"/>
    </el-tabs>
    <el-alert
      :title="active==='wechat' ? '接收人须先关注公众号并绑定账号；仅失败/待重试记录支持一键重发，状态未知记录需人工核实后单条重发。' : '短信受理后等待运营商回执，最终状态以授权中心为准。'"
      :closable="false"/>
    <el-alert v-if="platformFeatureError" :title="platformFeatureError" type="warning" :closable="false" />
    <el-alert v-if="readError" :title="readError" type="error" :closable="false" />
    <div class="notice-summary">
      <span>最近记录 · 匹配 {{ filteredRows.length }} 条</span>
      <span class="ok">{{ active === 'sms' ? '已受理' : '已发送' }} {{ counts.sent }}</span>
      <span class="warn">待处理 {{ counts.pending }}</span>
      <span class="warn">结果未知 {{ counts.unknown }}</span>
      <span class="bad">失败或过期 {{ counts.failed }}</span>
      <el-checkbox v-if="active==='sms' && historicalUnknownCount && !filterStatus" v-model="includeHistorical">显示旧版未核实记录（{{ historicalUnknownCount }}）</el-checkbox>
    </div>
    <el-form :inline="true" class="notice-filter">
      <el-form-item><el-input v-model="filterEvent" clearable placeholder="搜索通知节点" /></el-form-item>
      <el-form-item>
        <el-select v-model="filterStatus" clearable placeholder="状态">
          <el-option v-for="(label, key) in labels" :key="key" :label="label" :value="key" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-select v-model="filterRole" clearable placeholder="角色">
          <el-option label="用户" value="USER" /><el-option label="打手" value="PLAYER" /><el-option label="管理员" value="ADMIN" /><el-option label="客服" value="CS" />
        </el-select>
      </el-form-item>
      <el-form-item><el-button @click="resetFilter">重置</el-button></el-form-item>
    </el-form>
    <DataTable :loading="busy" :data="pagedRows" height="620" :empty-text="historicalUnknownCount && !includeHistorical && !filterStatus ? '其余均为旧版未核实记录，可勾选上方选项查看。' : '暂无匹配的通知记录'">
      <el-table-column type="expand" width="44">
        <template #default="{ row }">
          <div class="notice-expand">
            <span><b>接收人：</b>{{ roleLabel(row.user_type) }} / {{ row.user_id }}</span>
            <span v-if="row.message"><b>发送摘要：</b>{{ row.message }}</span>
            <span v-if="active==='sms'"><b>手机号：</b>{{ row.phone || '-' }}</span>
            <span><b>创建：</b>{{ row.created_at || '-' }}</span>
            <span v-if="active==='sms'"><b>发送：</b>{{ row.sent_at || '-' }}</span>
            <span><b>错误：</b>{{ row.last_error ? failureReason(row.last_error) : '无' }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="通知节点" min-width="160"><template #default="{row}">{{ eventName(row.event_type) }}</template></el-table-column>
      <el-table-column label="接收人" min-width="120">
        <template #default="{ row }">{{ roleLabel(row.user_type) }} / {{ row.user_id }}</template>
      </el-table-column>
      <el-table-column v-if="active==='wechat'" prop="message" label="通知内容" min-width="200" show-overflow-tooltip>
        <template #default="{ row }">{{ row.message || '-' }}</template>
      </el-table-column>
      <el-table-column label="状态" min-width="110">
        <template #default="{row}"><el-tag :type="statusType(row.status)" size="small">{{ active==='sms' && row.status==='SENT' ? '网关已受理' : labels[row.status]||row.status }}</el-tag></template>
      </el-table-column>
      <el-table-column v-if="active==='sms'" label="原因" min-width="230" show-overflow-tooltip><template #default="{row}">{{ failureReason(row.last_error) }}</template></el-table-column>
      <el-table-column prop="attempts" label="尝试" width="70"/>
      <el-table-column prop="created_at" label="创建时间" min-width="170"/>
      <el-table-column label="操作" width="96" fixed="right">
        <template #default="{row}"><el-button v-if="active==='sms' ? mayRetrySms(row) : ['RETRY','FAILED','DELIVERY_UNKNOWN'].includes(row.status)" link @click="confirmRetry(row)">{{ row.status==='DELIVERY_UNKNOWN' ? '确认重发' : '重试' }}</el-button></template>
      </el-table-column>
    </DataTable>
    <el-pagination
      v-if="displayRows.length > pageSize"
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :page-sizes="[20, 50, 100]"
      :total="displayRows.length"
      layout="total, sizes, prev, pager, next, jumper"
      class="notice-pagination"
    />
  </component>
</template>

<script setup>
import {computed,ref,onMounted,watch} from 'vue'
import { ElCard, ElMessage } from 'element-plus'
import 'element-plus/es/components/card/style/css'
import { eventName, failureReason, statusCounts, mayRetrySms } from '@/utils/sms-delivery.mjs'
import { confirmAction } from '@/utils/feedback'
import { getWechatNotifications, getSmsNotifications, retryNotification, retryFailedWechatNotifications } from '@/api/system'
import PageHeader from '@/components/PageHeader.vue'
import DataTable from '@/components/DataTable.vue'
import {enabledPlatformFeatures,loadPlatformFeatureVisibility,platformFeatureError} from '@/utils/platform-feature-visibility'
const props = defineProps({
  embedded: Boolean,
  channel: { type: String, default: '' }
})
const active=ref(props.channel === 'sms' ? 'sms' : 'wechat'),rows=ref([]),busy=ref(false),batchRetrying=ref(false)
const filterEvent=ref(''),filterStatus=ref(''),filterRole=ref(''),page=ref(1),pageSize=ref(20)
const officialEnabled=computed(()=>enabledPlatformFeatures.value?.has('official_wechat_notifications')===true)
const labels={PENDING:'等待发送',SENDING:'发送中',SENT:'已发送',RETRY:'等待重试',FAILED:'发送失败',REJECTED:'已拒绝',DELIVERY_UNKNOWN:'投递结果未知',EXPIRED:'已过期'}
const filteredRows=computed(()=>rows.value.filter(row=>{
  if(filterEvent.value && !(eventName(row.event_type)+' '+(row.event_type||'')).toLowerCase().includes(filterEvent.value.toLowerCase()))return false
  if(filterStatus.value && row.status!==filterStatus.value)return false
  if(filterRole.value && row.user_type!==filterRole.value)return false
  return true
}))
const includeHistorical=ref(false)
const historicalUnknown=row => active.value==='sms' && row.status==='DELIVERY_UNKNOWN' && row.last_error==='SMS_SEND_FAILED'
const historicalUnknownCount=computed(()=>filteredRows.value.filter(historicalUnknown).length)
const displayRows=computed(()=>includeHistorical.value || filterStatus.value ? filteredRows.value : filteredRows.value.filter(row=>!historicalUnknown(row)))
const pagedRows=computed(()=>displayRows.value.slice((page.value-1)*pageSize.value,page.value*pageSize.value))
const counts=computed(()=>statusCounts(filteredRows.value))
const retryableFailedCount=computed(()=>rows.value.filter(row=>row.status==='FAILED'||row.status==='RETRY').length)
function resetFilter(){includeHistorical.value=false;filterEvent.value='';filterStatus.value='';filterRole.value='';page.value=1}
function onTabChange(){rows.value=[];resetFilter();load()}
watch([filterEvent,filterStatus,filterRole,pageSize,includeHistorical],()=>{page.value=1})
function statusType(status){return status==='SENT'?'success':status==='FAILED'||status==='EXPIRED'?'danger':['RETRY','DELIVERY_UNKNOWN'].includes(status)?'warning':'info'}
function roleLabel(role){return ({USER:'用户',PLAYER:'打手',ADMIN:'管理员',CS:'客服'})[role]||role||'-'}
const readError=ref('')
let requestId=0
async function load(){
  const id=++requestId
  readError.value=''
  busy.value=true
  const channel=active.value
  try {
    const {data}=await (channel==='wechat'?getWechatNotifications():getSmsNotifications())
    if (id===requestId && channel===active.value) rows.value=Array.isArray(data)?data:[]
  } catch {
    if (id===requestId && channel===active.value) { rows.value=[]; readError.value='读取通知记录失败，请刷新重试' }
  } finally { if(id===requestId && channel===active.value) busy.value=false }
}
async function retry(id){await retryNotification(active.value==='wechat'?'wechat':'sms', id);await load()}
async function confirmRetry(row){
  if(row.status==='DELIVERY_UNKNOWN'){
    if (!(await confirmAction('该记录投递结果未知，渠道可能已经送达。再次发送可能造成重复通知，确认继续？', '确认重发', {confirmButtonText:'确认重发'}))) return
  }
  await retry(row.id)
}
async function confirmBatchRetry(){
  if (!retryableFailedCount.value || batchRetrying.value) return
  if (!(await confirmAction(`将 ${retryableFailedCount.value} 条失败/待重试的公众号通知重新加入发送队列，不会重发已过期或状态未知记录。`, '批量重试失败通知', {confirmButtonText:'立即重试'}))) return
  batchRetrying.value=true
  try{
    const {data}=await retryFailedWechatNotifications()
    ElMessage.success(`已重新入队 ${data?.retried ?? 0} 条记录`)
    await load()
  }finally{batchRetrying.value=false}
}
watch(() => props.channel, value => {
  if (value === 'wechat' || value === 'sms') {
    active.value = value
    page.value = 1
    load()
  }
})
onMounted(async()=>{
  await loadPlatformFeatureVisibility()
  if (props.channel === 'wechat' || props.channel === 'sms') {
    active.value = props.channel
  } else if (!officialEnabled.value) {
    active.value = 'sms'
  }
  load()
})
</script>

<style scoped>
.embedded-toolbar{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;margin-bottom:8px}
.embedded-channel-title strong{font-size:15px;color:var(--el-text-color-primary)}
.embedded-tabs{flex:1;min-width:220px}
.embedded-tabs :deep(.el-tabs__header){margin-bottom:0}
.embedded-actions{display:flex;gap:8px;align-items:center}
.toolbar{display:flex;gap:16px;align-items:center;justify-content:space-between}.el-alert{margin-bottom:14px}
.notice-summary{display:flex;flex-wrap:wrap;gap:16px;margin:4px 0 14px;color:var(--el-text-color-secondary);font-size:13px}
.notice-summary .ok{color:var(--el-color-success)}.notice-summary .warn{color:var(--el-color-warning)}.notice-summary .bad{color:var(--el-color-danger)}
.notice-filter{margin-bottom:8px}.notice-filter .el-form-item{margin-bottom:8px}.notice-filter .el-input{width:190px}.notice-filter .el-select{width:130px}
.notice-pagination{display:flex;justify-content:flex-end;margin-top:14px}
.notice-expand{display:flex;flex-wrap:wrap;gap:12px 24px;padding:4px 18px;color:var(--el-text-color-secondary);font-size:12px;line-height:1.7}
.notice-expand b{color:var(--el-text-color-primary);font-weight:600}
</style>
