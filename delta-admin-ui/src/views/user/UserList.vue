<template>
  <div class="page-container" :class="{ 'biz-list-page': isH5 }">
    <BusinessRouteLinks v-if="isH5" group="people" />
    <el-card>
      <template #header><div class="user-header"><span>用户管理</span><div><el-button v-if="can('media.review')" @click="router.push({ path: isH5 ? '/h5/material-review' : '/material-review', query: { tab: 'user-profile' } })">头像/昵称审核</el-button><el-button v-if="identityFeature" @click="router.push('/user/identity-review')">实名审核</el-button><el-button v-if="isAdmin && can('user.manage')" type="primary" @click="openUserEditor()">新增用户</el-button></div></div></template>
      <el-form :inline="true" :model="query" class="search-form">
        <el-form-item><el-input v-model="query.keyword" placeholder="用户名/手机号" clearable @keyup.enter="searchUsers" /></el-form-item>
        <el-form-item><el-select v-model="query.status" placeholder="状态" clearable><el-option label="正常" :value="1" /><el-option label="封禁" :value="0" /></el-select></el-form-item>
        <el-form-item><el-button type="primary" @click="searchUsers">查询</el-button><el-button @click="query.keyword='';query.status='';searchUsers()">重置</el-button></el-form-item>
      </el-form>
      <BatchActionBar v-if="batchAllowed" :count="selectedRows.length" :disabled="batchBusy" @clear="clearSelection">
        <el-button link :disabled="batchBusy" @click="batchStatus(1)">批量正常</el-button>
        <el-button link :disabled="batchBusy" @click="batchStatus(0)">批量封禁</el-button>
        <el-button link type="danger" :disabled="batchBusy" @click="batchDelete">批量删除</el-button>
      </BatchActionBar>
      <div v-if="isH5 && list.length" class="biz-list-tools"><span>共 {{ total }} 位用户</span>
        <button v-if="batchAllowed" type="button" :disabled="batchBusy" @click="tableRef?.toggleAllSelection()">全选本页</button></div>
      <LoadFeedback shape="list" :loading="loading && !list.length" label="用户列表" />
      <el-table v-show="!loading || list.length > 0" :class="{ 'biz-core-table': isH5 }" :show-header="!isH5" ref="tableRef" row-key="id" :data="list" v-loading="loading" stripe @selection-change="onSelectionChange">
        <el-table-column v-if="batchAllowed" type="selection" class-name="biz-select" width="48" :selectable="row => !batchBusy && row.id > 0" />
        <el-table-column v-if="isH5" label="用户" class-name="biz-summary">
          <template #default="{ row }">
            <article class="biz-person">
              <el-avatar :src="thumbnailUrl(row.avatar || '/static/images/delta-default-avatar.png',160)" :size="44" />
              <div class="biz-record"><div class="biz-line"><strong>{{ row.nickname || ('ID: ' + row.id) }}</strong>
                <span class="biz-status" :data-tone="row.status === 1 ? 'success' : 'danger'">{{ row.status === 1 ? '正常' : '封禁' }}</span></div>
                <p v-if="row.customerMembership"><MembershipBadge :tier="row.customerMembership" show-name /> {{ row.isManualMembership ? '手动' : '' }}</p>
                <p>余额 {{ row.balance != null ? '¥' + row.balance : '—' }}</p></div>
              <details class="biz-secondary"><summary>账号信息</summary><dl>
                <dt>ID</dt><dd>{{ row.id }}</dd><dt>手机号</dt><dd>{{ row.phone || '—' }}</dd>
                <dt>登录密码</dt><dd>{{ row.passwordSet ? '已设置' : '待设置' }}</dd><dt>注册时间</dt><dd>{{ row.createdAt || '—' }}</dd>
              </dl></details>
            </article>
          </template>
        </el-table-column>
        <template v-else>
          <el-table-column prop="id" label="ID" width="80" />
          <el-table-column prop="avatar" label="头像" width="70"><template #default="{ row }"><el-avatar :src="thumbnailUrl(row.avatar || '/static/images/delta-default-avatar.png',160)" :size="36" /></template></el-table-column>
          <el-table-column prop="nickname" label="昵称" width="120" />
          <el-table-column label="会员等级" min-width="150">
            <template #default="{ row }">
              <div v-if="row.customerMembership" class="membership-cell">
                <MembershipBadge :tier="row.customerMembership" show-name />
                <el-tag v-if="row.isManualMembership" type="info" size="small">手动</el-tag>
              </div>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column prop="phone" label="手机号" width="130" />
          <el-table-column label="登录密码" width="100"><template #default="{row}"><el-tag :type="row.passwordSet?'success':'info'" size="small">{{ row.passwordSet?'已设置':'待设置' }}</el-tag></template></el-table-column>
          <el-table-column prop="balance" label="余额" width="100"><template #default="{ row }"><span class="balance-text">¥{{ row.balance || 0 }}</span></template></el-table-column>
          <el-table-column prop="status" label="状态" width="80"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'danger'" size="small">{{ row.status === 1 ? '正常' : '封禁' }}</el-tag></template></el-table-column>
          <el-table-column prop="createdAt" label="注册时间" width="170" />
        </template>
        <el-table-column label="操作" class-name="biz-actions" :width="isAdmin ? 400 : 240" :fixed="isH5 || isCompact ? false : 'right'">
          <template #default="{ row }">
            <el-button link type="primary" @click="showDetail(row.id)">详情</el-button>
            <el-button link type="info" @click="showUserOrders(row)">订单</el-button>
            <el-button v-if="isAdmin && can('finance.manage')" link type="warning" @click="openBalanceDialog(row)">余额</el-button>
            <el-button v-if="isAdmin && can('user.manage')" link type="primary" @click="openUserEditor(row)">编辑</el-button>
            <el-button v-if="canSetMembership" link type="primary" @click="membershipUser = row">设置等级</el-button>
            <el-button v-if="isAdmin && can('user.manage')" link type="danger" @click="deleteUser(row)">删除</el-button>
            <el-popconfirm v-if="can('user.manage')" :title="row.status === 1 ? '确认封禁该用户？' : '确认解封该用户？'" @confirm="handleToggleStatus(row)">
              <template #reference><el-button link :type="row.status === 1 ? 'danger' : 'success'">{{ row.status === 1 ? '封禁' : '解封' }}</el-button></template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="total" v-model:page="query.pageNum" v-model:limit="query.pageSize" @pagination="fetchData" />
    </el-card>

    <UserMembershipDialog v-if="membershipUser && canSetMembership" :key="membershipUser.id"
      :user="membershipUser" :can-write="canSetMembership" @close="membershipUser = null" @saved="membershipSaved" />
    <el-dialog v-if="isAdmin" v-model="userEditorVisible" :title="userForm.id?'编辑用户':'新增用户'" width="560px" destroy-on-close @closed="userForm.password=''">
      <el-form label-width="100px">
        <el-form-item label="手机号"><el-input v-model="userForm.phone" maxlength="11" placeholder="11位手机号" /></el-form-item>
        <el-form-item label="昵称"><el-input v-model="userForm.nickname" maxlength="64" placeholder="用户昵称" /></el-form-item>
        <el-form-item label="头像">
          <div class="avatar-upload">
            <ImageUpload v-model="userForm.avatar" />
            <div class="default-avatar-preview">
              <el-avatar :size="52" :src="userForm.avatar || '/static/images/delta-default-avatar.png'" />
              <span>{{ userForm.avatar ? '当前头像预览' : '未上传时展示此 DELTA 默认头像' }}</span>
            </div>
            <div class="form-tip">建议 1:1 正方形（如 300×300），人物居中；未上传或加载失败时使用 DELTA 程序默认头像。</div>
          </div>
        </el-form-item>
        <el-form-item label="登录密码"><el-input v-model="userForm.password" type="password" show-password maxlength="32" autocomplete="new-password" :placeholder="userForm.id?'留空保持原密码，填写则重置':'选填，留空由用户首次验证后设置'" /></el-form-item>
        <el-form-item><span class="password-tip">密码须8～32位，包含字母和数字。修改手机号、密码或状态后，用户需要重新登录。</span></el-form-item>
        <el-form-item label="状态"><el-switch v-model="userForm.status" :active-value="1" :inactive-value="0" active-text="正常" inactive-text="封禁" /></el-form-item>
      </el-form><template #footer><el-button @click="userEditorVisible=false">取消</el-button><el-button type="primary" :loading="userSaving" @click="saveUser">保存</el-button></template>
    </el-dialog>
    <!-- 用户详情弹窗 -->
    <el-dialog v-model="detailVisible" title="用户详情" width="min(760px, 96vw)" @closed="detailTab='basic'">
      <el-tabs v-model="detailTab">
        <el-tab-pane label="基本信息" name="basic">
          <el-descriptions :column="isNarrow ? 1 : 2" border v-if="detailData" v-loading="detailLoading">
            <el-descriptions-item label="ID">{{ detailData.user?.id }}</el-descriptions-item>
            <el-descriptions-item label="昵称">{{ detailData.user?.nickname }}</el-descriptions-item>
            <el-descriptions-item label="手机号">{{ detailData.user?.phone || '-' }}</el-descriptions-item>
            <el-descriptions-item label="登录密码">{{ detailData.user?.passwordSet?'已设置':'待设置' }}</el-descriptions-item>
            <el-descriptions-item label="状态"><el-tag :type="detailData.user?.status === 1 ? 'success' : 'danger'" size="small">{{ detailData.user?.status === 1 ? '正常' : '封禁' }}</el-tag></el-descriptions-item>
            <el-descriptions-item label="余额">¥{{ detailData.wallet?.balance || 0 }}</el-descriptions-item>
            <el-descriptions-item label="订单数">{{ detailData.orderCount || 0 }}</el-descriptions-item>
            <el-descriptions-item label="注册时间" :span="2">{{ detailData.user?.createdAt }}</el-descriptions-item>
          </el-descriptions>
        </el-tab-pane>
        <el-tab-pane v-if="identityFeature" label="实名认证" name="identity">
          <IdentityReviewPanel v-if="detailVisible && detailTab === 'identity' && detailUserId" :key="detailUserId" :user-id="detailUserId" />
        </el-tab-pane>
      </el-tabs>
    </el-dialog>

    <!-- 用户订单弹窗 -->
    <el-dialog v-model="ordersVisible" :title="ordersUserName ? ordersUserName + ' 的订单' : '用户订单'" width="900px" destroy-on-close>
      <el-table :data="userOrders" v-loading="ordersLoading" stripe size="small">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="orderNo" label="订单号" width="180" />
        <el-table-column prop="productName" label="商品" min-width="150" show-overflow-tooltip />
        <el-table-column prop="playerName" label="打手" width="120">
          <template #default="{ row }">{{ row.playerName || (row.playerId ? 'ID: ' + row.playerId : '未指派') }}</template>
        </el-table-column>
        <el-table-column prop="amount" label="金额" width="100">
          <template #default="{ row }">¥{{ row.amount }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="orderTagType(row.status)" size="small">{{ orderStatusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="下单时间" width="170" />
      </el-table>
      <Pagination :total="ordersTotal" v-model:page="ordersQuery.pageNum" v-model:limit="ordersQuery.pageSize" @pagination="fetchUserOrders" />
    </el-dialog>

    <!-- 余额调整弹窗 -->
    <el-dialog v-model="balanceVisible" title="余额调整" width="450px" destroy-on-close>
      <div class="balance-info">
        <span>用户：<strong>{{ balanceUser?.nickname }}</strong></span>
        <span>当前余额：<strong class="balance-text">¥{{ balanceUser?.balance || 0 }}</strong></span>
      </div>
      <el-form ref="balanceFormRef" :model="balanceForm" :rules="balanceRules" label-width="80px" style="margin-top: 20px">
        <el-form-item label="操作类型">
          <el-radio-group v-model="balanceForm.type">
            <el-radio-button value="add">充值（增加）</el-radio-button>
            <el-radio-button value="sub">扣款（减少）</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="金额" prop="amount">
          <el-input-number v-model="balanceForm.amount" :min="0.01" :precision="2" :step="10" style="width: 100%" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="balanceForm.remark" placeholder="操作原因（选填）" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="balanceVisible = false">取消</el-button>
        <el-button type="primary" :loading="balanceSubmitting" @click="handleBalanceSubmit">确认调整</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import BusinessRouteLinks from '@/views/user/BusinessRouteLinks.vue'
import { isH5Path } from '@/utils/h5-route'
import { useResponsive } from '@/utils/responsive'
import { computed, ref, reactive, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminUserList, adminUserDetail, adminUserUpdateStatus, adminUserAdjustBalance, adminOrderList, csUserList, csUserDetail, csUserUpdateStatus, csOrderList } from '@/api/business'
import { adminUserCreate,adminUserUpdate,adminUserDelete,adminUserBatchStatus,adminUserBatchDelete } from '@/api/business'
import ImageUpload from '@/components/ImageUpload.vue'
import { useUserStore } from '@/stores/user'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import Pagination from '@/components/Pagination.vue'
import BatchActionBar from '@/components/BatchActionBar.vue'
import { showBatchResult } from '@/utils/batch-result'
import { can, isDemoSession } from '@/utils/staff-permissions'
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import UserMembershipDialog from './UserMembershipDialog.vue'
import {thumbnailUrl} from '@/utils/image'
import { loadPlatformFeatureVisibility, platformFeatureAllowed } from '@/utils/platform-feature-visibility'
import IdentityReviewPanel from '@/components/IdentityReviewPanel.vue'

const { isCompact, isNarrow } = useResponsive()
const route = useRoute()
const isH5 = computed(() => isH5Path(route.path))
const router = useRouter()

const userStore = useUserStore()
const isAdmin = userStore.role === 'admin'
const canSetMembership = computed(() => userStore.role === 'admin' && can('user.manage') && !isDemoSession())
const membershipUser = ref(null)
async function membershipSaved() {
  membershipUser.value = null
  try {
    await fetchData()
    ElMessage.success('会员等级已保存')
  } catch {
    ElMessage.warning('等级已保存，列表未刷新，请重新查询')
  }
}
const loading = ref(false), list = ref([]), total = ref(0)
const tableRef = ref(null), selectedRows = ref([]), batchBusy = ref(false)
const batchAllowed = computed(() => isAdmin && can('user.manage'))
const selectedIds = computed(() => selectedRows.value.map(row => row.id))
const query = reactive({ pageNum: 1, pageSize: 10, keyword: '', status: '' })
function onSelectionChange(rows) { selectedRows.value = rows }
function clearSelection() { tableRef.value?.clearSelection(); selectedRows.value = [] }
const userEditorVisible=ref(false),userSaving=ref(false),userForm=reactive({id:null,phone:'',nickname:'',avatar:'',status:1,password:''})
function openUserEditor(row){Object.assign(userForm,row?{id:row.id,phone:row.phone||'',nickname:row.nickname||'',avatar:row.avatar||'',status:row.status,password:''}:{id:null,phone:'',nickname:'',avatar:'',status:1,password:''});userEditorVisible.value=true}
async function saveUser(){
  if(userSaving.value)return
  if(!/^1\d{10}$/.test(userForm.phone)||!userForm.nickname.trim())return ElMessage.warning('请填写正确的手机号和昵称')
  if(userForm.password&&!/^(?=.*[A-Za-z])(?=.*[0-9]).{8,32}$/.test(userForm.password))return ElMessage.warning('密码须8～32位，包含字母和数字')
  userSaving.value=true
  try{const data={phone:userForm.phone,nickname:userForm.nickname.trim(),avatar:userForm.avatar,status:userForm.status,password:userForm.password};if(userForm.id)await adminUserUpdate(userForm.id,data);else await adminUserCreate(data);userForm.password='';userEditorVisible.value=false;ElMessage.success('用户已保存');fetchData()}finally{userSaving.value=false}
}
async function deleteUser(row){try{await ElMessageBox.confirm(`确认删除用户“${row.nickname}”（${row.phone||row.id}）？有关联打手时会同时停用。有余额或未完成业务时不能删除，历史订单及流水保留。`,'删除用户',{type:'warning',confirmButtonText:'确认删除'})}catch(_){return}await adminUserDelete(row.id);ElMessage.success('用户已删除，历史业务记录保留');searchUsers()}
function searchUsers(){query.pageNum=1;fetchData()}
const orderStatusMap = {
  PENDING_PAYMENT: '待支付', PAID: '待接单', ASSIGNED: '已指派', ACCEPTED: '已接单',
  WAITING_TEAMMATE: '组队中', IN_PROGRESS: '进行中', COMPLETED: '待确认',
  CONFIRMED: '已完成', REVIEWED: '已评价', CANCELLED: '已取消',
  REFUNDING: '退款中', REFUNDED: '已退款', DISPUTED: '争议中', ARBITRATED: '已仲裁'
}
const orderTagTypeMap = {
  PENDING_PAYMENT: 'info', PAID: '', ASSIGNED: '', ACCEPTED: '',
  WAITING_TEAMMATE: 'warning', IN_PROGRESS: 'warning', COMPLETED: 'success',
  CONFIRMED: 'success', REVIEWED: 'success', CANCELLED: 'info',
  REFUNDING: 'danger', REFUNDED: 'info', DISPUTED: 'danger', ARBITRATED: 'info'
}
function orderStatusLabel(status) { return orderStatusMap[status] || status }
function orderTagType(status) { return orderTagTypeMap[status] || '' }

async function fetchData() {
  clearSelection()
  loading.value = true
  try {
    const fn = isAdmin ? adminUserList : csUserList
    const res = await fn(query)
    list.value = res.data.records; total.value = Number(res.data.total)
  } finally { loading.value = false }
}

async function batchStatus(status) {
  if (!selectedIds.value.length || batchBusy.value) return
  const action = status === 1 ? '恢复正常' : '封禁'
  try { await ElMessageBox.confirm('确认将已选的 '+selectedIds.value.length+' 个用户批量'+action+'？', '批量'+action, { type: 'warning', confirmButtonText: '确认处理' }) } catch (_) { return }
  batchBusy.value = true
  try {
    const response = await adminUserBatchStatus(selectedIds.value, status)
    showBatchResult(response.data, '批量'+action)
    clearSelection()
    await fetchData()
  } finally { batchBusy.value = false }
}
async function batchDelete() {
  if (!selectedIds.value.length || batchBusy.value) return
  try { await ElMessageBox.confirm('确认删除已选的 '+selectedIds.value.length+' 个用户？有余额、流水或未完成业务时系统会阻止，并将逐项反馈。', '批量删除用户', { type: 'warning', confirmButtonText: '确认删除' }) } catch (_) { return }
  batchBusy.value = true
  try {
    const response = await adminUserBatchDelete(selectedIds.value)
    showBatchResult(response.data, '批量删除用户')
    clearSelection()
    await fetchData()
  } finally { batchBusy.value = false }
}
async function handleToggleStatus(row) {
  const newStatus = row.status === 1 ? 0 : 1
  const fn = isAdmin ? adminUserUpdateStatus : csUserUpdateStatus
  await fn(row.id, newStatus)
  ElMessage.success('操作成功'); fetchData()
}

const detailVisible = ref(false), detailData = ref(null), detailLoading = ref(false)
const detailTab = ref('basic'), detailUserId = ref(null)
const identityFeature = computed(() => isAdmin && can('user.manage') && platformFeatureAllowed('identity_verification'))
async function showDetail(id) {
  detailVisible.value = true; detailLoading.value = true; detailData.value = null; detailUserId.value = id; detailTab.value = 'basic'
  try {
    const res = isAdmin ? await adminUserDetail(id) : await csUserDetail(id)
    detailData.value = res.data
  } finally { detailLoading.value = false }
}

const ordersVisible = ref(false), ordersLoading = ref(false)
const userOrders = ref([]), ordersTotal = ref(0), ordersUserName = ref('')
const ordersQuery = reactive({ pageNum: 1, pageSize: 10, userId: null })
function showUserOrders(row) {
  ordersUserName.value = row.nickname || ('ID: ' + row.id)
  ordersQuery.userId = row.id
  ordersQuery.pageNum = 1
  userOrders.value = []
  ordersTotal.value = 0
  ordersVisible.value = true
  fetchUserOrders()
}
async function fetchUserOrders() {
  if (!ordersQuery.userId) return
  ordersLoading.value = true
  try {
    const fn = isAdmin ? adminOrderList : csOrderList
    const res = await fn({
      pageNum: ordersQuery.pageNum,
      pageSize: ordersQuery.pageSize,
      userId: ordersQuery.userId
    })
    userOrders.value = res.data?.records || []
    ordersTotal.value = Number(res.data?.total || 0)
  } finally { ordersLoading.value = false }
}

const balanceVisible = ref(false)
const balanceUser = ref(null)
const balanceSubmitting = ref(false)
const balanceFormRef = ref(null)
const balanceForm = reactive({ type: 'add', amount: null, remark: '' })
const balanceRules = {
  amount: [{ required: true, message: '请输入金额', trigger: 'change' }]
}

function openBalanceDialog(row) {
  balanceUser.value = row
  balanceForm.type = 'add'
  balanceForm.amount = null
  balanceForm.remark = ''
  balanceVisible.value = true
}

async function handleBalanceSubmit() {
  const valid = await balanceFormRef.value.validate().catch(() => false)
  if (!valid) return

  const amount = balanceForm.type === 'add' ? balanceForm.amount : -balanceForm.amount
  const action = balanceForm.type === 'add' ? '充值' : '扣款'

  try {
    await ElMessageBox.confirm(
      `确认对用户 "${balanceUser.value.nickname}" ${action} ¥${balanceForm.amount}？`,
      '确认操作', { type: 'warning' }
    )
  } catch { return }

  balanceSubmitting.value = true
  try {
    await adminUserAdjustBalance(balanceUser.value.id, { amount, remark: balanceForm.remark })
    ElMessage.success(`${action}成功`)
    balanceVisible.value = false
    fetchData()
  } catch (e) {
    const msg = e?.data?.msg || e?.msg || '操作失败'
    ElMessage.error(msg)
  } finally {
    balanceSubmitting.value = false
  }
}

onMounted(async () => {
  if (isAdmin) await loadPlatformFeatureVisibility().catch(() => null)
  await fetchData()
  const userId = Number(route.query.userId || route.query.taskId)
  if (userId) {
    await showDetail(userId)
    if (route.query.tab === 'identity' && identityFeature.value) detailTab.value = 'identity'
  }
})
</script>

<style scoped>
.user-header{display:flex;align-items:center;justify-content:space-between}.password-tip{font-size:12px;color:#858992;line-height:1.7}
.search-form { margin-bottom: 16px; }
.membership-cell { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; }
.balance-text { color: #17191c; font-weight: 600; }
.form-tip { margin-top: 6px; color: #909399; font-size: 12px; line-height: 1.5; }
.default-avatar-preview { display: flex; align-items: center; gap: 10px; margin-top: 10px; color: #777777; font-size: 12px; }
.default-avatar-preview .el-avatar { background: #17191c; }
.balance-info {
  display: flex;
  justify-content: space-between;
  padding: 16px 20px;
  background: #f5f6f7;
  border-radius: 8px;
  font-size: 14px;
  color: #555b63;
}
@media (max-width: 768px) {
  .balance-info { flex-wrap: wrap; gap: 8px; padding: 12px; overflow-wrap: anywhere; word-break: break-word; }
}
</style>
