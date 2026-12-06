<template>
  <el-card :aria-busy="busy">
    <template #header>
      <div class="toolbar">
        <strong>{{ title }}</strong>
        <el-button :loading="busy" @click="load">刷新</el-button>
        <el-button v-if="kind==='invitations'" type="primary" @click="inviteVisible=true">新增邀请链接</el-button>
      </div>
    </template>
    <LoadFeedback :shape="rows.length ? undefined : 'list'" :loading="busy" label="记录" />

    <template v-if="kind==='invitations'">
      <el-alert title="链接绑定创建人作为推荐人。设备限制以浏览器设备标识为依据；清理存储或更换浏览器会改变标识，疑似重复注册仍需人工审核。" :closable="false"/>
      <el-table :data="pagedRows">
        <el-table-column prop="name" label="链接名称" min-width="160"/>
        <el-table-column prop="referrer_id" label="推荐人ID"/>
        <el-table-column prop="registrations" label="注册数"/>
        <el-table-column label="一机限制"><template #default="{row}">{{ row.one_device ? '开启' : '关闭' }}</template></el-table-column>
        <el-table-column prop="expires_at" label="有效期至" min-width="180"/>
        <el-table-column label="操作" min-width="240">
          <template #default="{row}">
            <el-button link @click="copyInvite(row)">获取注册链接</el-button>
            <el-button link @click="toggle(row)">{{ row.enabled ? '停用' : '启用' }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination v-if="rowTotal > 0" :total="rowTotal" v-model:page="rowPage" v-model:limit="rowLimit" />
    </template>

    <div v-if="route.query.taskId" style="margin-bottom:10px">
      已定位待办 <el-button link @click="router.replace({query:{}})">查看全部记录</el-button>
    </div>

    <template v-if="kind==='revisions'">
      <el-tabs v-model="reviewTab" class="review-tabs">
        <el-tab-pane label="打手主页审核" name="player" />
        <el-tab-pane name="user-profile">
          <template #label>
            <span>用户头像/昵称审核</span>
            <el-badge v-if="userReviewPending > 0" :value="userReviewPending" class="tab-badge" />
          </template>
        </el-tab-pane>
      </el-tabs>
      <template v-if="reviewTab==='player'">
        <el-alert title="文本违规规则始终生效。图片/语音可自动检测或直接人工审核；自动服务未配置或不可用时转人工。人工审核通过前，公开资料保持原样。" :closable="false"/>
        <el-table :data="pagedRows">
          <el-table-column prop="nickname" label="打手" min-width="140"/>
          <el-table-column label="状态" min-width="130"><template #default="{row}">{{ status[row.status] || row.status }}</template></el-table-column>
          <el-table-column prop="risk_reason" label="检测/审核状态" min-width="250"/>
          <el-table-column prop="review_note" label="审核备注" min-width="150"/>
          <el-table-column label="操作" min-width="180">
            <template #default="{row}">
              <el-button link @click="preview(row)">查看资料</el-button>
              <el-button v-if="row.status==='PENDING_SYSTEM'" link @click="recheck(row)">重新检测</el-button>
              <el-button v-if="row.status==='PENDING_REVIEW'" link type="primary" @click="review(row)">审核</el-button>
            </template>
          </el-table-column>
        </el-table>
        <Pagination v-if="rowTotal > 0" :total="rowTotal" v-model:page="rowPage" v-model:limit="rowLimit" />
      </template>
      <UserProfileReviewPanel v-else ref="userProfileReviewRef" @pending-change="userReviewPending = $event" />
    </template>

    <template v-if="kind==='privacy'">
      <div class="privacy-filters">
        <el-select v-model="privacyFilter.status" placeholder="全部状态" clearable style="width:130px" @change="load">
          <el-option label="待审核" value="PENDING" />
          <el-option label="已通过" value="APPROVED" />
          <el-option label="已驳回" value="REJECTED" />
          <el-option label="已撤回" value="CANCELLED" />
        </el-select>
        <el-select v-model="privacyFilter.kind" placeholder="全部类型" clearable style="width:145px" @change="load">
          <el-option label="注销账号" value="CLOSE_ACCOUNT" />
          <el-option label="删除实名资料" value="ERASE_IDENTITY" />
        </el-select>
        <el-input v-model="privacyFilter.keyword" placeholder="搜索用户ID / 昵称 / 手机号" clearable style="width:230px" @keyup.enter="load" @clear="load" />
        <el-button type="primary" :loading="busy" @click="load">查询</el-button>
      </div>
      <el-table :data="pagedRows">
        <el-table-column prop="user_id" label="用户ID" width="90"/>
        <el-table-column label="用户" min-width="165">
          <template #default="{row}">
            <div class="user-cell">
              <strong>{{ row.nickname || '已注销用户' }}</strong>
              <small v-if="row.phone">{{ row.phone }}</small>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="申请类型" width="125">
          <template #default="{row}">
            <el-tag size="small" :type="row.kind==='CLOSE_ACCOUNT' ? 'danger' : 'warning'" effect="plain">
              {{ row.kind === 'CLOSE_ACCOUNT' ? '注销账号' : '删除实名资料' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{row}">
            <el-tag size="small" :type="privacyStatusType[row.status] || 'info'">
              {{ privacyStatusLabel[row.status] || row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="余额 / 阻塞" min-width="150">
          <template #default="{row}">
            <div class="balance-cell">
              <span>余额 ¥{{ Number(row.wallet_balance || 0).toFixed(2) }}</span>
              <el-tag v-if="row.status==='PENDING' && (row.blockers || []).length" size="small" type="danger" effect="plain">
                {{ row.blockers.length }} 项阻塞
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="note" label="申请说明" min-width="150">
          <template #default="{row}">{{ row.note || '—' }}</template>
        </el-table-column>
        <el-table-column prop="review_note" label="审核说明" min-width="150">
          <template #default="{row}">{{ row.review_note || '—' }}</template>
        </el-table-column>
        <el-table-column label="提交 / 审核时间" min-width="168">
          <template #default="{row}">
            <div class="time-cell">
              <span>{{ formatTime(row.created_at) }}</span>
              <small v-if="row.reviewed_at">审：{{ formatTime(row.reviewed_at) }}</small>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="108" fixed="right">
          <template #default="{row}">
            <el-button v-if="row.status==='PENDING'" link type="primary" @click="openPrivacyDialog(row)">处理申请</el-button>
            <span v-else class="muted-text">已闭环</span>
          </template>
        </el-table-column>
      </el-table>
      <Pagination v-if="rowTotal > 0" :total="rowTotal" v-model:page="rowPage" v-model:limit="rowLimit" />
    </template>

    <template v-if="kind==='shifts'">
      <el-alert title="客服可以操作自己的上下班，并在打手管理中让打手下班；不能替打手上班。" :closable="false"/>
      <el-table :data="pagedRows">
        <el-table-column prop="nickname" label="员工"/>
        <el-table-column label="状态"><template #default="{row}">{{ row.online ? '上班中' : '已下班' }}</template></el-table-column>
        <el-table-column label="操作">
          <template #default="{row}">
            <el-button v-if="Number(row.id)===Number(me.adminId)||me.role==='admin'" link @click="shift(row)">{{ row.online ? '下班' : '上班' }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination v-if="rowTotal > 0" :total="rowTotal" v-model:page="rowPage" v-model:limit="rowLimit" />
    </template>

    <el-dialog v-model="inviteVisible" title="创建入驻邀请" width="560px">
      <el-form label-position="top">
        <el-form-item label="链接名称"><el-input v-model="invite.name" maxlength="100"/></el-form-item>
        <el-form-item label="有效期至（可留空）"><el-date-picker v-model="invite.expiresAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss"/></el-form-item>
        <el-checkbox v-model="invite.oneDevice">每个设备仅允许一个入驻账号</el-checkbox>
      </el-form>
      <template #footer><el-button type="primary" :loading="saving" @click="createInvite">创建</el-button></template>
    </el-dialog>

    <el-dialog v-model="reviewVisible" title="审核主页资料" width="740px">
      <template v-if="selected">
        <div class="media-preview">
          <el-image v-for="url in images" :key="url" :src="url" :preview-src-list="images" fit="contain"/>
          <audio v-if="payload.voiceUrl" :src="payload.voiceUrl" controls/>
        </div>
        <p><strong>{{ payload.nickname }}</strong></p>
        <p>{{ payload.introduction }}</p>
        <p class="story">{{ payload.story }}</p>
        <p>检测/审核状态：{{ selected.risk_reason }}</p>
        <el-form v-if="selected.status==='PENDING_REVIEW'" label-position="top">
          <el-radio-group v-model="decision.approved"><el-radio :value="true">通过并生效</el-radio><el-radio :value="false">驳回</el-radio></el-radio-group>
          <el-form-item label="审核说明"><el-input v-model="decision.note" type="textarea" maxlength="500"/></el-form-item>
          <el-checkbox v-if="!decision.approved" v-model="decision.violation">确认为违规内容，计入冻结阈值</el-checkbox>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="reviewVisible=false">关闭</el-button>
        <el-button v-if="selected?.status==='PENDING_REVIEW'" type="primary" :loading="saving" @click="submitReview">确认审核</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="privacyDialogOpen" title="处理隐私与注销申请" width="min(560px, 94vw)">
      <div v-if="privacyTarget" class="privacy-review-body">
        <div class="privacy-summary">
          <div><span>申请人</span><strong>{{ privacyTarget.nickname || '未知用户' }}（ID {{ privacyTarget.user_id }}）</strong></div>
          <div><span>手机号</span><strong>{{ privacyTarget.phone || '未绑定' }}</strong></div>
          <div><span>申请类型</span><strong>{{ privacyTarget.kind === 'CLOSE_ACCOUNT' ? '注销账号' : '删除实名资料' }}</strong></div>
          <div><span>钱包状态</span><strong>可用 ¥{{ Number(privacyTarget.wallet_balance || 0).toFixed(2) }} / 冻结 ¥{{ Number(privacyTarget.frozen_balance || 0).toFixed(2) }}</strong></div>
          <div v-if="privacyTarget.note" class="full"><span>申请说明</span><p>{{ privacyTarget.note }}</p></div>
        </div>

        <el-alert
          v-if="privacyTarget.kind === 'CLOSE_ACCOUNT' && (privacyTarget.blockers || []).length"
          type="error"
          :closable="false"
          title="存在以下阻塞条件，当前不可通过注销（请先处理或直接驳回）："
        >
          <ul class="blocker-list">
            <li v-for="item in privacyTarget.blockers" :key="item">{{ item }}</li>
          </ul>
        </el-alert>
        <el-alert
          v-else-if="privacyTarget.kind === 'CLOSE_ACCOUNT'"
          type="warning"
          :closable="false"
          title="资金、订单、押金与售后核验均已通过。批准后将归档账号、清除实名与微信绑定并立即撤销登录。"
        />

        <el-form label-position="top">
          <el-form-item label="审核结论">
            <el-radio-group v-model="privacyForm.approved">
              <el-radio :value="true" :disabled="privacyTarget.kind === 'CLOSE_ACCOUNT' && (privacyTarget.blockers || []).length > 0">通过申请</el-radio>
              <el-radio :value="false">驳回申请</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="审核说明（将同步反馈给用户并记入审计日志）">
            <el-input v-model="privacyForm.note" type="textarea" :rows="3" maxlength="500" show-word-limit placeholder="请填写审核结论及依据" />
          </el-form-item>
        </el-form>
      </div>
      <template #footer>
        <el-button @click="privacyDialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitPrivacyReview">确认提交</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import Pagination from '@/components/Pagination.vue'
import UserProfileReviewPanel from '@/views/player/UserProfileReviewPanel.vue'
import { useLocalPagination } from '@/utils/local-pagination'
import { csUserProfileReviews } from '@/api/users'
import { ref, reactive, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import request from '@/utils/request'
import { getUserInfo } from '@/utils/auth'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'

const router = useRouter()
const props = defineProps({ fixedKind: String })
const route = useRoute()
const kind = computed(() => props.fixedKind || route.meta.governance)
const title = computed(() => props.fixedKind === 'invitations' ? '邀请链接' : route.meta.title)
const rows = ref([])
const { page: rowPage, limit: rowLimit, total: rowTotal, pagedRows } = useLocalPagination(rows, 10)
const busy = ref(false)
const saving = ref(false)
const inviteVisible = ref(false)
const reviewVisible = ref(false)
const reviewTab = ref(route.query.tab === 'user-profile' ? 'user-profile' : 'player')
const userReviewPending = ref(0)
const userProfileReviewRef = ref(null)
const selected = ref(null)
const payload = ref({})
const me = getUserInfo() || {}

const invite = reactive({ name: '', oneDevice: true, expiresAt: null })
const decision = reactive({ approved: true, note: '', violation: false })
const privacyFilter = reactive({ status: '', kind: '', keyword: '' })
const privacyDialogOpen = ref(false)
const privacyTarget = ref(null)
const privacyForm = reactive({ approved: true, note: '' })

const status = { PENDING_SYSTEM: '待系统检测', PENDING_REVIEW: '待人工审核', APPROVED: '已通过', REJECTED: '已驳回' }
const privacyStatusLabel = { PENDING: '待审核', APPROVED: '已通过', REJECTED: '已驳回', CANCELLED: '已撤回' }
const privacyStatusType = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', CANCELLED: 'info' }
const images = computed(() => [payload.value.avatar, payload.value.coverImage, ...(payload.value.albumImages || [])].filter(Boolean))

function formatTime(value) {
  if (!value) return '—'
  return String(value).replace('T', ' ').slice(0, 16)
}

let latestRead = 0
async function load() {
  const seq = ++latestRead
  busy.value = true
  try {
    const params = kind.value === 'privacy'
      ? {
          taskId: route.query.taskId || undefined,
          status: privacyFilter.status || undefined,
          kind: privacyFilter.kind || undefined,
          keyword: privacyFilter.keyword.trim() || undefined
        }
      : { taskId: route.query.taskId }
    const { data } = await request.get(kind.value === 'privacy' ? '/admin/privacy/requests' : '/cs/governance/' + kind.value, { params })
    if (seq === latestRead) rows.value = data || []
    if (kind.value === 'revisions') {
      if (reviewTab.value === 'user-profile' && userProfileReviewRef.value) {
        userProfileReviewRef.value.load()
      } else {
        csUserProfileReviews({ status: 'PENDING', pageNum: 1, pageSize: 1 })
          .then(res => { userReviewPending.value = Number(res?.data?.pendingCount || 0) })
          .catch(() => {})
      }
    }
  } catch { /* The layout owns the read error and retry. */ }
  finally { if (seq === latestRead) busy.value = false }
}

async function createInvite() { saving.value = true; try { await request.post('/cs/governance/invitations', invite); inviteVisible.value = false; await load() } finally { saving.value = false } }
async function copyInvite(row) {
  const { value } = await ElMessageBox.prompt('填写该客户的H5首页地址。', '生成注册链接', { inputPlaceholder: 'https://客户H5域名/' })
  let url
  try { url = new URL(value); if (!['https:', 'http:'].includes(url.protocol)) throw new Error() } catch { ElMessage.error('请输入正确的H5地址'); return }
  const link = url.origin + url.pathname.replace(/\/$/, '') + '/#/pages-player/apply/index?invite=' + row.token
  try { await navigator.clipboard.writeText(link); ElMessage.success('注册链接已复制') } catch { await ElMessageBox.prompt('请复制注册链接', '注册链接', { inputValue: link }) }
}
async function toggle(row) { await request.put('/cs/governance/invitations/' + row.token, { enabled: !row.enabled }); await load() }
function preview(row) { selected.value = row; try { payload.value = JSON.parse(row.payload) } catch { payload.value = {} }; Object.assign(decision, { approved: true, note: '', violation: false }); reviewVisible.value = true }
function review(row) { preview(row) }
async function submitReview() { saving.value = true; try { await request.put('/cs/governance/revisions/' + selected.value.id, decision); reviewVisible.value = false; await load() } finally { saving.value = false } }
async function recheck(row) { await request.post('/cs/governance/revisions/' + row.id + '/recheck'); await load() }

function openPrivacyDialog(row) {
  privacyTarget.value = row
  const hasBlockers = row.kind === 'CLOSE_ACCOUNT' && (row.blockers || []).length > 0
  privacyForm.approved = !hasBlockers
  privacyForm.note = hasBlockers ? `存在未结清事项：${row.blockers[0]}` : '核验通过，同意处理'
  privacyDialogOpen.value = true
}

async function submitPrivacyReview() {
  if (!privacyTarget.value) return
  const note = String(privacyForm.note || '').trim()
  if (!note) return ElMessage.warning('请填写审核说明')
  saving.value = true
  try {
    await request.put('/admin/privacy/requests/' + privacyTarget.value.id, {
      approved: privacyForm.approved,
      note
    })
    ElMessage.success(privacyForm.approved ? '已通过该隐私申请' : '已驳回该隐私申请')
    privacyDialogOpen.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function shift(row) { await request.put('/cs/governance/shifts/' + row.id, { online: !row.online }); await load() }
watch(() => route.query.tab, tab => {
  if (tab === 'user-profile') reviewTab.value = 'user-profile'
})
watch([kind, () => route.query.taskId], load, { immediate: true })
</script>

<style scoped>
.toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.toolbar strong { margin-right: auto; }
.review-tabs { margin-bottom: 12px; }
.tab-badge { margin-left: 6px; vertical-align: middle; }
.el-alert { margin-bottom: 16px; }
.media-preview { display: flex; gap: 12px; flex-wrap: wrap; }
.media-preview .el-image { width: 130px; height: 130px; }
.media-preview audio { max-width: 100%; }
.story { white-space: pre-wrap; }
.el-date-editor { max-width: 100%; }
.privacy-filters { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; align-items: center; }
.user-cell, .balance-cell, .time-cell { display: grid; gap: 2px; }
.user-cell small, .time-cell small { color: var(--app-text-muted); font-size: 12px; }
.muted-text { color: var(--app-text-muted); font-size: 12px; }
.privacy-review-body { display: grid; gap: 14px; }
.privacy-summary { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 14px; padding: 14px; border-radius: 12px; background: var(--app-surface-soft); border: 1px solid var(--app-border); }
.privacy-summary > div { display: grid; gap: 2px; }
.privacy-summary > div.full { grid-column: 1 / -1; }
.privacy-summary span { font-size: 12px; color: var(--app-text-muted); }
.privacy-summary strong, .privacy-summary p { margin: 0; font-size: 13px; color: var(--app-text); }
.blocker-list { margin: 6px 0 0; padding-left: 18px; line-height: 1.7; }
</style>
