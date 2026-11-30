<template>
  <section class="wechat-accounts">
    <PageHeader title="公众号与通知" description="统一管理公众号授权、发件选择、模板自动配置、个性化通知文案、发送记录与接收人绑定。">
      <template #actions>
        <el-button @click="loadAccounts">刷新</el-button>
        <el-button @click="openAccount()">手动直连</el-button>
        <el-button type="primary" :loading="startingAuthorization" @click="startAuthorization">微信扫码授权</el-button>
      </template>
    </PageHeader>

    <el-card shadow="never" class="account-list-card">
      <div class="account-toolbar">
        <div>
          <strong>已绑定公众号</strong>
          <span>模板 ID 只对当前公众号有效，不能跨客户复制。</span>
        </div>
        <el-select v-model="selectedId" placeholder="选择公众号" style="width: 300px" @change="loadAccountData">
          <el-option v-for="account in accounts" :key="account.id"
            :label="`${account.name} · ${account.appId}`" :value="account.id" />
        </el-select>
      </div>
      <SenderControlCard v-if="sender" :sender="sender" :accounts="accounts" :busy="changingSender"
        @toggle="toggleSender" @choose="chooseSender" @open-market="goFeatureMarket" />
      <DataTable :loading="loading" :data="accounts" row-key="id" height="260" empty-text="尚未绑定公众号">
        <el-table-column prop="name" label="公众号" min-width="170" />
        <el-table-column prop="appId" label="AppID" min-width="190" />
        <el-table-column label="接入方式" width="120">
          <template #default="{ row }">{{ row.mode === 'OPEN_PLATFORM' ? '开放平台' : '客户直连' }}</template>
        </el-table-column>
        <el-table-column label="状态" min-width="160">
          <template #default="{ row }">
            <el-tag v-if="row.defaultAccount" size="small" type="success">默认</el-tag>
            <el-tag v-if="row.mode === 'OPEN_PLATFORM'" size="small">微信授权</el-tag>
            <el-tag v-else-if="!row.secretConfigured" size="small" type="warning">缺凭据</el-tag>
            <el-tag v-if="row.lastError" size="small" type="danger">{{ row.lastError }}</el-tag>
            <span v-if="!row.defaultAccount && !row.lastError && row.secretConfigured" class="muted">正常</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="170" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="selectAccount(row.id)">管理</el-button>
            <el-button v-if="row.mode === 'DIRECT'" link @click="openAccount(row)">编辑</el-button>
            <el-button link type="danger" @click="removeAccount(row)">删除</el-button>
          </template>
        </el-table-column>
      </DataTable>
    </el-card>

    <template v-if="selectedAccount">
      <div class="account-summary">
        <div>
          <span class="summary-label">当前公众号</span>
          <strong>{{ selectedAccount.name }}</strong>
          <small>{{ selectedAccount.appId }} · {{ selectedAccount.mode === 'OPEN_PLATFORM' ? '开放平台' : '客户直连' }}</small>
        </div>
        <div class="summary-actions">
          <el-button v-if="selectedAccount.mode === 'OPEN_PLATFORM' || selectedAccount.secretConfigured"
            type="primary" plain :loading="syncing || setupPending" @click="retrySetup">
            {{ setupPending ? '正在自动配置' : templateSetup.status === 'NOT_STARTED' ? '一键自动配置模板' : '重新检查模板' }}
          </el-button>
          <el-button :loading="syncing" @click="syncTemplates">同步模板库</el-button>
        </div>
      </div>
      <div v-if="selectedAccount.mode === 'DIRECT'" class="callback-hint">
        <span>微信服务器回调 URL</span>
        <code>{{ callbackUrl }}</code>
        <el-button link type="primary" @click="copyCallback">复制</el-button>
      </div>
    </template>

    <el-tabs v-model="activeTab" class="account-tabs" @tab-change="onTabChange">
      <el-tab-pane label="模板与场景配置" name="readiness">
        <template v-if="selectedAccount">
          <el-alert v-if="loadedAccountId === selectedId && (selectedAccount.mode === 'OPEN_PLATFORM' || templateSetup.status !== 'NOT_STARTED')"
            :title="setupTitle" :type="templateSetup.status === 'ATTENTION' ? 'warning' : 'info'" :closable="false" show-icon>
            <p v-for="issue in generalSetupIssues" :key="issue.code">{{ issue.reason }}</p>
          </el-alert>
          <el-radio-group v-model="readinessFilter" aria-label="按配置状态筛选场景" size="small">
            <el-radio-button value="all">全部 · 必选已就绪 {{ readinessView.readyCount }}/{{ readinessView.requiredCount }}</el-radio-button>
            <el-radio-button value="attention">待处理 {{ readinessView.attention.length }}</el-radio-button>
            <el-radio-button value="optional">可选 {{ readinessView.optional.length }}</el-radio-button>
          </el-radio-group>
          <TemplateReadinessTable :rows="readinessView[readinessFilter]" :filtered="readinessFilter !== 'all'" :loading="loadingReadiness"
            :current="loadedAccountId === selectedId" :loading-catalog="loadingCatalog" :syncing="syncing" :toggling-key="togglingKey"
            @toggle="toggleTemplateEnabled" @edit-mapping="openTemplate" @edit-copy="openCustomCopy"
            @repair="confirmRepair" @remove="removeTemplate" />
        </template>
        <el-empty v-else description="先新增或扫码授权一个公众号" />
      </el-tab-pane>

      <el-tab-pane label="公众号模板库" name="catalog">
        <template v-if="selectedAccount">
          <p class="tab-tip">这里保存展示偏好。微信卡片实际展示以公众平台「类目模板 → 详情」设置为准。</p>
          <DataTable :loading="loadingCatalog" :data="catalog" row-key="templateId" empty-text="还没有同步模板，请点击上方“同步模板库”">
            <el-table-column prop="title" label="模板标题" min-width="220" />
            <el-table-column prop="templateId" label="模板 ID" min-width="230" show-overflow-tooltip />
            <el-table-column label="优先展示字段" min-width="210">
              <template #default="{ row }">
                <el-select :model-value="row.priorityDisplayOverride || '__inherit'" aria-label="优先展示字段"
                  :disabled="!!savingDisplay || loadingCatalog || loadedAccountId !== selectedId || (!displayInfo(row).fields.length && !row.priorityDisplayOverride)"
                  @change="saveDisplay(row,$event)">
                  <el-option value="__inherit" :label="'继承授权中心：'+displayInfo(row).inherit"/>
                  <el-option v-if="displayInfo(row).stale" :value="row.priorityDisplayOverride" label="原字段已失效" disabled/>
                  <el-option v-for="f in displayInfo(row).fields" :key="f.key" :value="f.key" :label="f.label+'（'+f.key+'）'"/>
                </el-select>
              </template>
            </el-table-column>
            <el-table-column prop="primaryIndustry" label="主行业" min-width="150" />
            <el-table-column prop="syncedAt" label="同步时间" min-width="170" />
            <el-table-column label="字段清单" width="135">
              <template #default="{ row }"><el-button link type="primary" @click="copyStructure(row)">复制字段清单</el-button></template>
            </el-table-column>
            <el-table-column label="内容预览" min-width="250">
              <template #default="{ row }"><span class="template-content">{{ row.content || '-' }}</span></template>
            </el-table-column>
          </DataTable>
        </template>
        <el-empty v-else description="先选择公众号以查看模板库" />
      </el-tab-pane>

      <el-tab-pane label="通知发送记录" name="records">
        <WechatNotices embedded channel="wechat" />
      </el-tab-pane>

      <el-tab-pane label="接收人与绑定" name="recipients">
        <RecipientBindingPanel :state="recipientState" :loading="loadingRecipients" :role-label="roleLabel"
          @refresh="loadRecipients" />
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="authorizationDialog" title="微信扫码授权" width="min(440px,94vw)" @closed="stopAuthorization">
      <p aria-live="polite">{{ authorizationMessage }}</p>
      <template #footer>
        <el-button @click="authorizationDialog=false">关闭</el-button>
        <a v-if="authorizationUrl && !authorizationOpened" class="el-button el-button--primary"
          :href="authorizationUrl" target="_blank" rel="noopener noreferrer" @click="watchAuthorization">打开扫码窗口 ↗</a>
        <el-button v-if="authorizationOpened" type="primary" plain :loading="startingAuthorization" @click="startAuthorization">重新生成授权</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="accountDialog" :title="accountForm.id ? '编辑公众号' : '新增公众号'" width="min(600px, 94vw)" destroy-on-close>
      <el-form label-position="top" class="dialog-form">
        <el-form-item label="公众号名称"><el-input v-model="accountForm.name" maxlength="80" placeholder="例如：沧炼电竞服务号" /></el-form-item>
        <el-form-item label="AppID"><el-input v-model="accountForm.appId" maxlength="64" placeholder="wx..." /></el-form-item>
        <el-form-item :label="accountForm.id ? 'AppSecret（留空不修改）' : 'AppSecret'">
          <el-input v-model="accountForm.appSecret" type="password" show-password maxlength="256"
            :placeholder="accountForm.id ? '留空保留现有凭据' : '填写公众号 AppSecret'" />
        </el-form-item>
        <div class="form-grid">
          <el-form-item label="回调 Token（选填）"><el-input v-model="accountForm.callbackToken" maxlength="256" /></el-form-item>
          <el-form-item label="EncodingAESKey（选填）"><el-input v-model="accountForm.aesKey" maxlength="256" /></el-form-item>
        </div>
        <div class="switch-row">
          <el-checkbox v-model="accountForm.defaultAccount">设为默认公众号</el-checkbox>
          <el-checkbox v-model="accountForm.enabled">启用</el-checkbox>
        </div>
      </el-form>
      <template #footer><el-button @click="accountDialog=false">取消</el-button><el-button type="primary" :loading="savingAccount" @click="saveAccount">保存</el-button></template>
    </el-dialog>

    <TemplateMappingDialog v-model="templateDialog" :edit="templateEdit" :mode="selectedAccount?.mode"
      :catalog="catalog" :saving="savingTemplate" @save="saveTemplate" />
    <CustomCopyDialog v-model="customCopyDialog" :edit="copyEdit" :site-name="siteNameValue"
      :placeholders="customCopyPlaceholders" :saving="savingCustomCopy" @save="saveCustomCopy" @reset="saveCustomCopy('')" />
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import PageHeader from '@/components/PageHeader.vue'
import DataTable from '@/components/DataTable.vue'
import WechatNotices from '@/views/system/WechatNotices.vue'
import { notificationConfigGuide } from '@/utils/notification-examples'
import { cardDisplay, currentWechatSetupIssue, exportKeywordStructure, readinessGroups } from './template-mapping'
import SenderControlCard from './SenderControlCard.vue'
import TemplateReadinessTable from './TemplateReadinessTable.vue'
import TemplateMappingDialog from './TemplateMappingDialog.vue'
import CustomCopyDialog from './CustomCopyDialog.vue'
import RecipientBindingPanel from './RecipientBindingPanel.vue'
import {
  deleteWechatAccount, deleteWechatTemplate, getWechatAccounts, getWechatReadiness,
  getWechatTemplateCatalog, setWechatDisplayField, saveWechatAccount, saveWechatTemplate, syncWechatTemplates, provisionWechatTemplates, getNoticeSender, changeNoticeSender,
  getWechatOpenStatus, startWechatOpenAuthorization, completeWechatOpenAuthorization,
  getWechatCustomCopy, saveWechatCustomCopy, getWechatRecipients
} from '@/api/wechat-operations'

async function copyStructure(row) {
  const structure=exportKeywordStructure(row.content)
  if (!structure) return ElMessage.warning('关键词缺失、重名或格式不支持，无法生成清单')
  try { await navigator.clipboard.writeText(JSON.stringify(structure)); ElMessage.success('已复制，可粘贴到授权中心的转换预览') }
  catch { ElMessage.error('复制失败，请允许浏览器访问剪贴板后重试') }
}
function semanticScheme(row) {
  return authoritySchemes.value.find(x=>x.role===row.role && x.scenario===row.scenario && x.mappingMode==='SEMANTIC')
}
function mappingIssue(row) {
  if (row.required === false) return null
  return currentWechatSetupIssue(row, templateSetup.value, semanticScheme(row)?.revision)
}
function mappingStatus(row) {
  const issue = mappingIssue(row)
  if (issue?.code === 'REPAIR_PENDING' || issue?.code === 'REPAIR_UNVERIFIED') return '等待微信核实'
  if (issue?.code === 'FIELD_CONFLICT' && row.status !== 'READY') return '字段不匹配'
  return mappingStatusLabels[row.status] || '缺模板'
}
function schemeProgress(row) {
  const s=semanticScheme(row)
  const issue=mappingIssue(row)
  if (row.required === false) return '可选 · 可手工配置'
  if(!s) return issue?.reason || '—'
  const key=row.role+':'+row.scenario
  if(templateSetup.value.revisions?.[key]!==s.revision)
    return 'v'+s.version+' · '+(setupPending.value ? '正在核对' : templateSetup.value.message || '待后台同步')
  return 'v'+s.version+(issue ? ' · '+issue.reason : '')
}
const accounts = ref([])
const selectedId = ref('')
const readinessRows = ref([])
const catalog = ref([])
const authoritySchemes = ref([])
const loading = ref(false)
const loadingReadiness = ref(false)
const loadingCatalog = ref(false)
const loadedAccountId = ref('')
const sender = ref(null), changingSender = ref(false), togglingKey = ref('')
function goFeatureMarket() {
  router.push(route.path.startsWith('/h5/') ? '/h5/platform/features' : '/platform/features')
}
async function toggleSender(nextEnabled) {
  if (changingSender.value) return
  if (!nextEnabled) {
    try { await ElMessageBox.confirm('停用后将暂停发送所有角色的公众号业务通知，已配置模板和已绑定接收人会保留。', '停用公众号业务通知', { type: 'warning' }) }
    catch { return }
  }
  changingSender.value = true
  try {
    sender.value = (await changeNoticeSender({ mode: nextEnabled ? 'AUTO' : 'DISABLED' })).data
    ElMessage.success(nextEnabled ? '已启用公众号业务通知' : '已停用公众号业务通知')
  } catch (error) {
    ElMessage.error(apiError(error, '发件开关保存失败'))
  } finally { changingSender.value = false }
}
async function toggleTemplateEnabled(row, nextEnabled) {
  const accountId = selectedId.value
  if (!accountId || !row?.configured || togglingKey.value) return
  togglingKey.value = row.key
  try {
    await saveWechatTemplate(accountId, {
      role: row.role,
      scenario: row.scenario,
      templateId: row.templateId,
      fields: row.fields || {},
      url: row.url || '',
      miniprogram: row.miniprogram && Object.keys(row.miniprogram).length ? row.miniprogram : {},
      enabled: Boolean(nextEnabled)
    })
    if (selectedId.value === accountId) {
      ElMessage.success(`${roleLabel(row.role)}「${scenarioLabel(row.scenario)}」已${nextEnabled ? '启用' : '停用'}`)
      await loadAccountData(true)
    }
  } catch (error) {
    ElMessage.error(apiError(error, '切换场景开关失败'))
  } finally { togglingKey.value = '' }
}
async function chooseSender(value) {
  const account = sender.value?.candidates?.find(a=>a.id === value)
  const label = account?.name || (value === 'AUTO' ? '自动选择' : '停用通知')
  try { await ElMessageBox.confirm('业务通知将使用「'+label+'」，不改变登录和支付配置。','确认发件设置') }
  catch { return }
  changingSender.value=true
  try { sender.value=(await changeNoticeSender(account?{mode:'MANUAL',accountId:account.id}:{mode:value})).data }
  catch(error){ ElMessage.error(apiError(error,'发件设置保存失败')) }
  finally { changingSender.value=false }
}
/**
 * @typedef {{role?: string, scenario?: string, code?: string, reason?: string}} SetupIssue
 * @typedef {{status: string, message?: string, issues?: SetupIssue[], revisions?: Record<string, string>, verificationAttempt?: number}} TemplateSetup
 */
/** @type {import('vue').Ref<TemplateSetup>} */
const templateSetup = ref({status:'NOT_STARTED'})
const generalSetupIssues = computed(() => (templateSetup.value.issues || []).filter(issue => !issue.role || !issue.scenario))
let setupTimer
const setupPending = computed(() => ['PENDING','PROCESSING'].includes(templateSetup.value.status))
const setupTitle = computed(() => {
  const s = templateSetup.value
  if (s.status === 'DONE') return '模板配置完成'
  if (s.status === 'ATTENTION') return s.message || '部分模板需要处理，修正后可重新检查'
  if (setupPending.value && s.verificationAttempt > 0) return '等待微信目录更新，系统会自动核实'
  if (setupPending.value) return '正在后台配置模板，关闭页面不影响处理'
  return '此号尚未运行自动配置'
})
let accountDataEpoch = 0
const templateEdit = ref(null)
const syncing = ref(false)
const savingAccount = ref(false)
const savingTemplate = ref(false)
const accountDialog = ref(false)
const templateDialog = ref(false)
const authorizationDialog = ref(false), startingAuthorization = ref(false), authorizationOpened = ref(false)
const authorizationUrl = ref(''), authorizationMessage = ref('')
let authorizationState = '', authorizationExpires = 0, authorizationTimer, authorizationEpoch = 0, disposed = false
const route = useRoute()
const router = useRouter()
const allowedTabs = new Set(['readiness', 'catalog', 'records', 'recipients'])
const initialTab = route.query.tab
const activeTab = ref(typeof initialTab === 'string' && allowedTabs.has(initialTab) ? initialTab : 'readiness')
watch(() => route.query.tab, value => {
  if (typeof value === 'string' && allowedTabs.has(value) && value !== activeTab.value) activeTab.value = value
})
function onTabChange(name) {
  if (route.query.tab !== name) router.replace({ query: { ...route.query, tab: name } })
  if (name === 'recipients') loadRecipients()
}

const customCopyMap = ref({})
const customCopyPlaceholders = ref([
  { key: '{siteName}', label: '站点名称' },
  { key: '{orderNo}', label: '订单编号' },
  { key: '{productName}', label: '商品名称' },
  { key: '{amount}', label: '订单金额' },
  { key: '{status}', label: '当前状态' },
  { key: '{customerName}', label: '客户昵称' },
  { key: '{playerName}', label: '打手昵称' },
  { key: '{message}', label: '默认内容' }
])
const siteNameValue = ref('')
const customCopyDialog = ref(false), savingCustomCopy = ref(false)
const copyEdit = ref(null)
async function loadCustomCopy() {
  try {
    const { data } = await getWechatCustomCopy()
    customCopyMap.value = data?.customCopy && typeof data.customCopy === 'object' ? data.customCopy : {}
    if (Array.isArray(data?.placeholders) && data.placeholders.length) customCopyPlaceholders.value = data.placeholders
    siteNameValue.value = data?.siteName || ''
  } catch { /* Non-blocking when feature check fails. */ }
}
function openCustomCopy(row) {
  copyEdit.value = {
    role: row.role, scenario: row.scenario, roleLabel: roleLabel(row.role), scenarioLabel: scenarioLabel(row.scenario),
    text: customCopyMap.value[row.key] || ''
  }
  customCopyDialog.value = true
}
async function saveCustomCopy(text) {
  const nextMap = { ...customCopyMap.value }
  const { role, scenario } = copyEdit.value
  const key = role + ':' + scenario
  if (text) nextMap[key] = text
  else delete nextMap[key]
  savingCustomCopy.value = true
  try {
    const { data } = await saveWechatCustomCopy({ customCopy: nextMap })
    customCopyMap.value = data?.customCopy || nextMap
    customCopyDialog.value = false
    ElMessage.success('个性化通知文案已保存')
  } catch (error) {
    ElMessage.error(apiError(error, '保存自定义文案失败'))
  } finally { savingCustomCopy.value = false }
}

const loadingRecipients = ref(false)
const recipientState = reactive({ total: 0, byRole: {}, items: [], customerOrigin: '', staffOrigin: '' })
async function loadRecipients() {
  loadingRecipients.value = true
  try {
    const { data } = await getWechatRecipients()
    recipientState.total = Number(data?.total || 0)
    recipientState.byRole = data?.byRole || {}
    recipientState.items = Array.isArray(data?.items) ? data.items : []
    recipientState.customerOrigin = data?.customerOrigin || ''
    recipientState.staffOrigin = data?.staffOrigin || ''
  } catch {
    recipientState.items = []
  } finally { loadingRecipients.value = false }
}
const accountForm = reactive({ id: '', name: '', appId: '', appSecret: '', mode: 'DIRECT', callbackToken: '', aesKey: '', defaultAccount: false, enabled: true })
const roleNames = { USER: '客户', PLAYER: '打手', ADMIN: '管理员', CS: '客服' }
const mappingStatusLabels = { OPTIONAL: '可选 · 未配置', READY: '映射就绪', DISABLED: '已停用', FIELDS_MISMATCH: '字段不匹配', CATALOG_MISSING: '模板不在当前目录', TEMPLATE_MISSING: '缺模板' }
const selectedAccount = computed(() => accounts.value.find(row => row.id === selectedId.value) || null)
const callbackUrl = computed(() => selectedId.value ? `${window.location.origin}/common/wechat/callback/${selectedId.value}` : '')
const eventMap = computed(() => Object.fromEntries((notificationConfigGuide('wechat.official.templates.admin')?.events || []).map(item => [item.key, item])))

function roleLabel(role) { return roleNames[role] || role || '-' }
function scenarioLabel(scenario) { return scenario === 'staff_approved' ? '入驻审批通过' : eventMap.value[scenario]?.label || scenario }

const readinessFilter = ref('all')
const readinessTableRows = computed(() => readinessRows.value.map(row => ({
  ...row, roleLabel: roleLabel(row.role), scenarioLabel: scenarioLabel(row.scenario),
  statusLabel: mappingStatus(row), progress: schemeProgress(row), canRepair: Boolean(repairRevision(row)),
  customCopy: customCopyMap.value[row.key]
})))
const readinessView = computed(() => readinessGroups(readinessTableRows.value))
function apiError(error, fallback) { return error?.response?.data?.msg || error?.message || fallback }
function stopAuthorization() {
  authorizationEpoch++
  clearTimeout(authorizationTimer)
  authorizationState = ''
  authorizationUrl.value = ''
  authorizationOpened.value = false
}
async function startAuthorization() {
  if (startingAuthorization.value) return
  stopAuthorization()
  startingAuthorization.value = true
  try {
    const { data: status } = await getWechatOpenStatus()
    if (disposed) return
    authorizationDialog.value = true
    authorizationMessage.value = status?.ready ? '正在申请扫码授权…' : (status?.reason || '开放平台尚未就绪')
    if (!status?.ready) return
    const epoch = authorizationEpoch
    const { data } = await startWechatOpenAuthorization()
    if (disposed || epoch !== authorizationEpoch || !authorizationDialog.value) return
    authorizationState = data.state
    authorizationExpires = Date.parse(data.expiresAt)
    authorizationUrl.value = data.authorizationUrl
    authorizationMessage.value = '请用有授权权限的微信，在微信官方页面扫码。每个公众号授权一次。'
  } catch (error) {
    if (!disposed) {
      authorizationDialog.value = true
      authorizationMessage.value = apiError(error, '无法发起微信授权，请稍后重试')
    }
  } finally { startingAuthorization.value = false }
}
function watchAuthorization(event) {
  if (authorizationOpened.value) { event.preventDefault(); return }
  authorizationOpened.value = true
  authorizationMessage.value = '请在新窗口点击「继续前往微信」。窗口未弹出或已关闭，可重新生成授权。'
  const state = authorizationState, epoch = authorizationEpoch
  const active = () => authorizationDialog.value && epoch === authorizationEpoch && !disposed
  const poll = async () => {
    if (!active()) return
    if (!Number.isFinite(authorizationExpires) || Date.now() >= authorizationExpires) {
      authorizationMessage.value = '授权已过期，点击「重新生成授权」获取新窗口。'
      return
    }
    try {
      const { data } = await completeWechatOpenAuthorization(state)
      if (!active()) return
      if (data.status === 'AUTHORIZED') {
        authorizationDialog.value = false
        stopAuthorization()
        selectedId.value = data.account.id
        ElMessage.success(data.account.mode === 'DIRECT' ? '授权已完成，保留原公众号直连配置' : '公众号已添加')
        await loadAccounts()
        return
      }
      if (['FAILED','EXPIRED'].includes(data.status)) {
        authorizationMessage.value = '授权未完成，请点击「重新生成授权」重试。'
        return
      }
      if (data.status === 'PROCESSING') authorizationMessage.value = '微信已返回授权结果，正在确认。'
      else if (data.opened) authorizationMessage.value = '已发起微信扫码，请在微信官方页面确认。未能打开可重新生成授权。'
      authorizationTimer = setTimeout(poll, 2500)
    } catch (error) {
      if (active()) {
        authorizationMessage.value = apiError(error, '暂时无法读取授权结果，请重新发起。')
        if (!error?.response && ![401,403,404].includes(error?.code)) authorizationTimer = setTimeout(poll, 4000)
      }
    }
  }
  authorizationTimer = setTimeout(poll, 1500)
}
onUnmounted(() => { disposed = true; ++accountDataEpoch; clearTimeout(setupTimer); stopAuthorization() })

async function loadAccounts() {
  loading.value = true
  try {
    const { data } = await getWechatAccounts()
    accounts.value = Array.isArray(data) ? data : []
    try {sender.value=(await getNoticeSender()).data} catch {sender.value=null;ElMessage.warning('业务通知发件设置读取失败，请刷新重试')}
    if (!selectedId.value || !accounts.value.some(row => row.id === selectedId.value)) selectedId.value = accounts.value[0]?.id || ''
    if (selectedId.value) await loadAccountData()
  } catch (error) {
    ElMessage.error(error?.message || '公众号账号读取失败')
  } finally {
    loading.value = false
  }
}

async function loadAccountData(quiet = false) {
  if (!selectedId.value) return
  const accountId = selectedId.value
  const epoch = ++accountDataEpoch
  clearTimeout(setupTimer)
  loadingReadiness.value = quiet !== true
  loadingCatalog.value = quiet !== true
  try {
    const [state, templates] = await Promise.all([getWechatReadiness(accountId), getWechatTemplateCatalog(accountId)])
    if (selectedId.value !== accountId || epoch !== accountDataEpoch) return
    readinessRows.value = (state.data?.templates || []).map(row => ({ ...row, key: `${row.role}:${row.scenario}` }))
    authoritySchemes.value = Array.isArray(state.data?.authoritySchemes) ? state.data.authoritySchemes : []
    catalog.value = Array.isArray(templates.data) ? templates.data : []
    loadedAccountId.value = accountId
    templateSetup.value = state.data?.templateSetup || {status:'NOT_STARTED'}
    if ((setupPending.value || readinessRows.value.some(x=>schemeProgress(x).endsWith('待后台同步'))) && !disposed) setupTimer = setTimeout(() => loadAccountData(true),3000)
  } catch (error) {
    if (epoch === accountDataEpoch) ElMessage.error(error?.message || '公众号模板状态读取失败')
  } finally {
    if (epoch === accountDataEpoch) { loadingReadiness.value = false; loadingCatalog.value = false }
  }
}

watch(selectedId, () => {
  ++accountDataEpoch
  clearTimeout(setupTimer)
  templateSetup.value = {status:'NOT_STARTED'}
  loadedAccountId.value = ''
  catalog.value = []
  readinessRows.value = []
  authoritySchemes.value = []
  loadingReadiness.value = false
  loadingCatalog.value = false
  templateDialog.value = false
}, { flush: 'sync' })

function selectAccount(id) { selectedId.value = id; loadAccountData() }

function openAccount(row = null) {
  Object.assign(accountForm, { id: '', name: '', appId: '', appSecret: '', mode: 'DIRECT', callbackToken: '', aesKey: '', defaultAccount: false, enabled: true }, row || {})
  accountForm.appSecret = ''
  accountForm.callbackToken = ''
  accountForm.aesKey = ''
  accountDialog.value = true
}

async function saveAccount() {
  if (!accountForm.name.trim() || !accountForm.appId.trim()) return ElMessage.warning('请填写公众号名称和 AppID')
  if (!accountForm.id && !accountForm.appSecret.trim() && accountForm.mode === 'DIRECT') return ElMessage.warning('直连模式请填写 AppSecret')
  savingAccount.value = true
  try {
    const { data } = await saveWechatAccount({ ...accountForm })
    accountDialog.value = false
    ElMessage.success('公众号账号已保存')
    selectedId.value = data?.id || selectedId.value
    await loadAccounts()
  } catch (error) {
    ElMessage.error(error?.message || '保存公众号账号失败')
  } finally { savingAccount.value = false }
}

async function removeAccount(row) {
  try {
    await ElMessageBox.confirm(`确认删除“${row.name}”？模板映射会一并删除，已发送通知记录不会删除。`, '删除公众号', { type: 'warning' })
    await deleteWechatAccount(row.id)
    ElMessage.success('公众号已删除')
    selectedId.value = ''
    await loadAccounts()
  } catch (error) { if (error?.message) ElMessage.error(error.message) }
}

async function syncTemplates() {
  const accountId = selectedId.value
  if (!accountId || syncing.value) return
  syncing.value = true
  try {
    const { data } = await syncWechatTemplates(accountId)
    if (selectedId.value !== accountId) return
    ElMessage.success(`已同步 ${Array.isArray(data) ? data.length : 0} 个公众号模板`)
    await loadAccountData()
  } catch (error) {
    if (selectedId.value === accountId) ElMessage.error(error?.message || '模板同步失败')
  } finally { syncing.value = false }
}
function repairRevision(row) {
  const s=authoritySchemes.value.find(x=>x.role===row.role && x.scenario===row.scenario && x.mappingMode==='SEMANTIC')
  if(!s?.revision || templateSetup.value.status!=='ATTENTION' || templateSetup.value.revisions?.[row.role+':'+row.scenario]!==s.revision) return ''
  return mappingIssue(row)?.code === 'RECEIPT_NOT_IN_CATALOG' ? s.revision : ''
}
const savingDisplay=ref('')
const displayInfo=row=>cardDisplay(row,readinessRows.value,authoritySchemes.value)
async function saveDisplay(row,value) {
  const account=selectedId.value
  if(!account || loadedAccountId.value!==account || savingDisplay.value || !catalog.value.includes(row)) return
  const fieldKey=value==='__inherit'?'':value
  if(fieldKey && !displayInfo(row).fields.some(f=>f.key===fieldKey)) return
  savingDisplay.value=account
  try {
    await setWechatDisplayField(account,row.templateId,fieldKey)
    if(selectedId.value===account) { await loadAccountData(); ElMessage.success('已保存展示偏好') }
  } catch(e){ if(selectedId.value===account) ElMessage.error(apiError(e,'展示偏好保存失败')) }
  finally { savingDisplay.value='' }
}
async function confirmRepair(row) {
  const id=selectedId.value, revision=repairRevision(row)
  if(!id || !revision || loadedAccountId.value!==id || syncing.value) return
  try { await ElMessageBox.confirm('将向当前公众号添加此方案指定的关键词组合。微信可能替换同编号的旧模板；系统会复核新旧模板后再绑定。不会发送消息。','补建缺失模板',{type:'warning',confirmButtonText:'确认补建',cancelButtonText:'取消'}) }
  catch { return }
  if(selectedId.value!==id || loadedAccountId.value!==id || repairRevision(row)!==revision || syncing.value) return
  syncing.value=true
  try {
    await provisionWechatTemplates(id,{action:'REBUILD_MISSING',role:row.role,scenario:row.scenario,revision})
    if(selectedId.value===id) await loadAccountData()
  } catch(error) { if(selectedId.value===id) ElMessage.error(apiError(error,'无法启动模板补建')) }
  finally { syncing.value=false }
}
async function retrySetup() {
  const id = selectedId.value
  if (!id || syncing.value || setupPending.value) return
  syncing.value = true
  try {
    await provisionWechatTemplates(id)
    if (selectedId.value === id) await loadAccountData()
  } catch (error) {
    if (selectedId.value === id) ElMessage.error(apiError(error,'暂时无法启动模板配置'))
  } finally { syncing.value = false }
}
async function copyCallback() {
  try { await navigator.clipboard.writeText(callbackUrl.value); ElMessage.success('回调地址已复制') }
  catch { ElMessage.warning('复制失败，请手动复制回调地址') }
}

function openTemplate(row) {
  if (!row || loadedAccountId.value !== selectedId.value || loadingCatalog.value) return
  templateEdit.value = {
    accountId: selectedId.value, row, roleLabel: roleLabel(row.role), scenarioLabel: scenarioLabel(row.scenario),
    authority: authoritySchemes.value.find(item => item.role === row.role && item.scenario === row.scenario)
  }
  templateDialog.value = true
}

async function saveTemplate(accountId, mapping) {
  if (!accountId || accountId !== selectedId.value) return
  savingTemplate.value = true
  try {
    await saveWechatTemplate(accountId, mapping)
    if (selectedId.value !== accountId) return
    templateDialog.value = false
    ElMessage.success('模板映射已保存')
    await loadAccountData()
  } catch (error) {
    ElMessage.error(error?.message || '保存模板映射失败')
  } finally { savingTemplate.value = false }
}

async function removeTemplate(row) {
  const accountId = selectedId.value
  try {
    await ElMessageBox.confirm(`确认删除“${scenarioLabel(row.scenario)}”的模板映射？`, '删除模板映射', { type: 'warning' })
    if (selectedId.value !== accountId) return
    await deleteWechatTemplate(accountId, row.role, row.scenario)
    ElMessage.success('模板映射已删除')
    await loadAccountData()
  } catch (error) { if (error?.message) ElMessage.error(error.message) }
}

onMounted(() => {
  loadAccounts()
  loadCustomCopy()
  if (activeTab.value === 'recipients') loadRecipients()
})
</script>

<style scoped>
.wechat-accounts { display:grid; gap:16px; }
.account-list-card :deep(.el-card__body) { padding:0; }
.account-toolbar { display:flex; align-items:center; justify-content:space-between; gap:16px; padding:18px 20px; border-bottom:1px solid var(--el-border-color-lighter); }
.account-toolbar strong, .account-toolbar span { display:block; }
.account-toolbar strong { color:var(--el-text-color-primary); font-size:14px; }
.account-toolbar span { margin-top:4px; color:var(--el-text-color-secondary); font-size:12px; }
.account-summary { display:flex; align-items:center; justify-content:space-between; gap:16px; padding:18px 20px; border:1px solid var(--el-border-color-light); border-radius:14px; background:var(--el-bg-color); }
.account-summary strong, .account-summary small { display:block; }
.account-summary strong { margin-top:3px; font-size:18px; }
.account-summary small { margin-top:4px; color:var(--el-text-color-secondary); }
.callback-hint { display:flex; align-items:center; gap:10px; padding:10px 20px; border:1px solid var(--el-border-color-lighter); border-top:0; border-radius:0 0 14px 14px; background:var(--el-fill-color-lighter); color:var(--el-text-color-secondary); font-size:12px; }
.callback-hint code { min-width:0; overflow-wrap:anywhere; color:var(--el-text-color-primary); }
.summary-label { color:var(--el-text-color-secondary); font-size:12px; }
.summary-actions { display:flex; gap:8px; }
.account-tabs :deep(.el-tabs__header) { margin-bottom:12px; }
.tab-tip { margin:0 0 10px; color:var(--el-text-color-secondary); font-size:12px; }
.muted { margin-left:4px; color:var(--el-text-color-placeholder); font-size:11px; }
.template-content { color:var(--el-text-color-secondary); font-size:12px; line-height:1.6; white-space:pre-wrap; display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; overflow:hidden; }
.dialog-form { display:grid; gap:2px; }
.form-grid { display:grid; grid-template-columns:1fr 1fr; gap:12px; }
.switch-row { display:flex; gap:24px; margin-bottom:18px; }
@media(max-width:768px) {
  .account-toolbar, .account-summary { align-items:stretch; flex-direction:column; }
  .account-toolbar :deep(.el-select) { width:100% !important; }
  .summary-actions { width:100%; }
  .summary-actions :deep(.el-button) { flex:1; }
  .callback-hint { align-items:flex-start; flex-wrap:wrap; }
  .form-grid { grid-template-columns:1fr; }
}
</style>
