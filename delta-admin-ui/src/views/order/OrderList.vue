<template>
  <div :class="{ 'biz-list-page': isH5 }" class="page-container">
    <el-card>
      <template v-if="!isH5 || canManage" #header>
        <div class="manage-header"><span v-if="!isH5">订单管理</span>
          <el-button v-if="canManage" type="primary" @click="manualOpen=true">新增订单</el-button>
        </div>
      </template>
      <OrderMobileFilters v-if="isH5" v-model:keyword="query.orderNo" :query="query" :statuses="orderStatusMap" :exceptions="exceptionLabels"
        :admin="isAdmin" :staff="csStaff" @search="searchOrders" @reset="resetSearch" @apply="applyFilters" />
      <el-form v-else :inline="true" :model="query" class="search-form">
        <el-form-item><el-input v-model="query.orderNo" placeholder="订单号" aria-label="订单号" clearable @keyup.enter="searchOrders" /></el-form-item>
        <el-form-item>
          <el-select v-model="query.status" placeholder="订单状态" clearable>
            <el-option v-for="(v, k) in orderStatusMap" :key="k" :label="v" :value="k" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-select v-model="query.exceptionType" aria-label="订单异常" placeholder="订单异常" clearable style="width: 160px">
            <el-option label="全部异常" value="ANY" />
            <el-option v-for="(name, code) in exceptionLabels" :key="code" :value="code" :label="name" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="isAdmin">
          <el-select v-model="query.csId" placeholder="归属客服" clearable>
            <el-option label="公共池（未分配）" :value="0" />
            <el-option v-for="s in csStaff" :key="s.id" :label="s.nickname || s.username" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item><el-button type="primary" :loading="loading" @click="searchOrders">查询</el-button><el-button @click="resetSearch">重置</el-button></el-form-item>
      </el-form>
      <LoadFeedback :error="loadError" label="订单" @retry="fetchData" />
      <div v-if="canManage && selected.length" class="bulk-actions">
        <span aria-live="polite">已选 {{ selected.length }} 单</span>
        <el-button :disabled="!eligible('ASSIGN_CS')" @click="openCs">指派客服</el-button>
        <el-button :disabled="!eligible('ASSIGN_PLAYER')" @click="openBatchPlayers">指派打手</el-button>
        <el-button :disabled="!eligible('CANCEL')" @click="changeOrders('CANCEL', selected)">取消待支付</el-button>
        <el-button type="danger" plain :disabled="!eligible('DELETE')" @click="changeOrders('DELETE', selected)">删除所选</el-button>
      </div>
      <LoadFeedback v-if="!loadError" shape="list" :loading="loading && !list.length" label="订单" />
      <div v-if="isH5 && list.length" class="biz-list-tools"><span>共 {{ total }} 笔订单</span>
        <button v-if="canManage" type="button" @click="orderTable?.toggleAllSelection()">全选本页</button>
      </div>
      <el-table v-show="list.length || (!loading && !loadError)" :class="{ 'biz-core-table': isH5 }" :show-header="!isH5" ref="orderTable" row-key="id" :data="list" v-loading="loading || mutating" stripe @selection-change="rows => selected=rows">
        <template v-if="isH5" #empty><H5EmptyState label="没有符合条件的订单"><el-button v-if="query.orderNo || query.status || query.exceptionType || query.csId != null" @click="resetSearch">清除筛选</el-button></H5EmptyState></template>
        <el-table-column v-if="canManage" type="selection" class-name="biz-select" width="48" :selectable="row => allowed('DELETE',row) || allowed('ASSIGN_CS',row)" />
        <el-table-column v-if="isH5" label="订单" class-name="biz-summary">
          <template #default="{ row }">
            <article class="biz-record">
              <header class="biz-line"><small>{{ row.orderNo }}</small><span class="biz-status" :data-tone="orderTagType(row.status)">{{ orderStatusLabel(row.status) }}</span></header>
              <div class="biz-line"><strong>{{ row.productName }}</strong><b class="biz-money">{{ row.amount != null ? '¥' + row.amount : '—' }}</b></div>
              <p>用户 {{ row.userNickname || ('ID: ' + row.userId) }} <MembershipBadge :tier="row.customerMembership" show-name /></p>
              <p>{{ row.playerName || (row.playerId ? '打手 ID: ' + row.playerId : '未指派打手') }} · {{ settlementLabel(row.settled) }}</p>
              <span v-for="code in (row.exceptionCodes || '').split(',').filter(Boolean)" :key="code" class="biz-alert">{{ exceptionLabels[code] || code }}</span>
              <details class="biz-secondary"><summary>{{ row.createdAt || '订单信息' }}</summary><dl>
                <dt>ID / 来源</dt><dd>{{ row.id }} · {{ row.orderSource === 'MANUAL' ? '手录' : '线上' }}</dd>
                <dt>客户手机号</dt><dd>{{ row.userPhone || '—' }}</dd><dt>归属客服</dt><dd>{{ row.csName || '公共池' }}</dd>
              </dl></details>
            </article>
          </template>
        </el-table-column>
        <template v-else>
          <el-table-column prop="id" label="ID" width="64" />
          <el-table-column prop="orderNo" label="订单号" width="160" show-overflow-tooltip />
          <el-table-column label="来源" width="70"><template #default="{ row }">{{ row.orderSource === 'MANUAL' ? '手录' : '线上' }}</template></el-table-column>
          <el-table-column prop="productName" label="商品" min-width="130" show-overflow-tooltip />
          <el-table-column prop="userNickname" label="用户" min-width="110">
            <template #default="{ row }">
              <div>{{ row.userNickname || ('ID: ' + row.userId) }}</div>
              <MembershipBadge :tier="row.customerMembership" show-name />
            </template>
          </el-table-column>
          <el-table-column prop="userPhone" label="客户手机号" width="120">
            <template #default="{ row }">{{ row.userPhone || '-' }}</template>
          </el-table-column>
          <el-table-column prop="playerName" label="主打手 / 结算" min-width="145" show-overflow-tooltip>
            <template #default="{ row }">{{ row.playerName || (row.playerId ? 'ID: ' + row.playerId : '未指派') }} · {{ settlementLabel(row.settled) }}</template>
          </el-table-column>
          <el-table-column label="归属客服" width="110">
            <template #default="{ row }">
              <el-tag size="small" :type="row.csId ? 'success' : 'info'">{{ row.csName || '公共池' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="amount" label="金额" width="90"><template #default="{ row }">¥{{ row.amount }}</template></el-table-column>
          <el-table-column prop="status" label="状态 / 异常" min-width="140">
            <template #default="{ row }"><el-tag :type="orderTagType(row.status)" size="small">{{ orderStatusLabel(row.status) }}</el-tag>
              <div v-for="code in (row.exceptionCodes || '').split(',').filter(Boolean)" :key="code"><el-tag type="danger" size="small">{{ exceptionLabels[code] || code }}</el-tag></div>
            </template>
          </el-table-column>
          <el-table-column prop="createdAt" label="下单时间" width="145" show-overflow-tooltip />
        </template>
        <el-table-column v-if="canManage" label="备注" class-name="biz-note" min-width="180">
          <template #default="{row}">
            <template v-if="editing?.id===row.id">
              <el-input v-model="editing.remark" maxlength="500" aria-label="订单备注" :disabled="mutating" @keyup.enter="saveNote" @keyup.esc="editing=null" />
              <el-button link type="primary" :disabled="mutating" @click="saveNote">保存</el-button>
              <el-button link :disabled="mutating" @click="editing=null">放弃</el-button>
            </template>
            <template v-else><template v-if="!isH5 || row.remark">{{ isH5 ? '备注：' : '' }}{{ row.remark || '—' }}</template>
              <el-button v-if="row.status==='PENDING_PAYMENT'" link type="primary" @click="editing={id:row.id, previousRemark:row.remark || '', remark:row.remark || ''}">编辑</el-button>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="操作" class-name="biz-actions" width="180" :fixed="isH5 || isCompact ? false : 'right'">
          <template #default="{ row }">
            <el-button link type="primary" @click="showDetail(row.id)">详情</el-button>
            <el-button v-if="canManage && allowed('DELETE',row)" link type="danger" @click="changeOrders('DELETE',[row],true)">删除</el-button>
            <el-button v-if="canAssign(row)" link type="warning" @click="openAssignDialog(row)">{{ row.status === 'ASSIGNED' ? '重新指派' : '指派' }}</el-button>
            <el-button v-if="actions(row).release" link type="warning" :disabled="savingAction" @click="handleRelease(row)">撤回指派</el-button>
            <el-button v-if="canRefund(row)" link type="danger" :disabled="savingAction" @click="handleRefund(row)">发起退款</el-button>
          </template>
        </el-table-column>
      </el-table>
      <Pagination :total="total" v-model:page="query.pageNum" v-model:limit="query.pageSize" @pagination="fetchData" />
    </el-card>
    <ManualOrderDialog v-if="canManage" v-model="manualOpen" @saved="searchOrders" />
    <el-dialog v-model="csOpen" :title="'为 '+csIds.length+' 单指派客服'" width="min(410px,calc(100vw - 24px))" :close-on-click-modal="false" :show-close="!mutating" :close-on-press-escape="!mutating">
      <el-select v-model="csTarget" aria-label="指派客服" placeholder="选择客服或公共池">
        <el-option label="公共池（未分配）" :value="0" />
        <el-option v-for="s in csStaff" :key="s.id" :label="s.nickname || s.username" :value="s.id" />
      </el-select>
      <template #footer><el-button :disabled="mutating" @click="csOpen=false">返回</el-button><el-button type="primary" :loading="mutating" :disabled="csTarget==null" @click="saveBulkCs">确认指派</el-button></template>
    </el-dialog>
    <!-- 详情弹窗 -->
    <el-dialog v-model="detailVisible" title="订单详情" width="700px" :fullscreen="isH5" :append-to-body="isH5" :class="{ 'biz-order-detail': isH5 }">
      <H5PageSkeleton v-if="isH5 && detailLoading && !detail" type="detail" />
      <H5EmptyState v-if="isH5 && !detailLoading && !detail" type="error" label="订单详情加载失败" @retry="showDetail(openedId)" />
      <header v-if="isH5 && detail" class="biz-order-hero">
        <span class="biz-status" :data-tone="orderTagType(detail.status)">{{ orderStatusLabel(detail.status) }}</span>
        <strong>{{ detail.amount != null ? '¥' + detail.amount : '—' }}</strong><small>订单金额 · {{ detail.orderNo }}</small>
      </header>
      <h3 v-if="isH5 && detail" class="biz-detail-label">服务与订单信息</h3>
      <el-descriptions :column="isH5 || isNarrow ? 1 : 2" border v-if="detail" v-loading="detailLoading">
        <el-descriptions-item v-if="!isH5" label="订单号">{{ detail.orderNo }}</el-descriptions-item>
        <el-descriptions-item v-if="!isH5" label="状态"><el-tag :type="orderTagType(detail.status)" size="small">{{ orderStatusLabel(detail.status) }}</el-tag></el-descriptions-item>
        <el-descriptions-item label="商品">{{ detail.productName }}</el-descriptions-item>
        <el-descriptions-item label="规格">{{ detail.specInfo || '-' }}</el-descriptions-item>
        <el-descriptions-item v-if="parsedAddons(detail).length" label="附加服务">
          {{ parsedAddons(detail).map(a => a.name + (a.price != null ? ' +¥' + Number(a.price).toFixed(2) : '')).join('、') }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.preferredTime" label="期望开黑时间">{{ detail.preferredTime }}</el-descriptions-item>
        <el-descriptions-item v-if="detail.batchNo" label="合并结算批次">{{ detail.batchNo }}</el-descriptions-item>
        <el-descriptions-item v-if="!isH5" label="金额">¥{{ detail.amount }}</el-descriptions-item>
        <el-descriptions-item v-if="Number(detail.memberDiscountAmount) > 0" label="会员优惠">{{ detail.memberTier || '会员' }}：-¥{{ Number(detail.memberDiscountAmount).toFixed(2) }}</el-descriptions-item>
        <el-descriptions-item v-if="Number(detail.couponDiscountAmount) > 0" label="优惠券">{{ detail.couponName || '优惠券' }}：-¥{{ Number(detail.couponDiscountAmount).toFixed(2) }}</el-descriptions-item>
        <el-descriptions-item v-if="detail.playerLevelName" label="打手等级">{{ detail.playerLevelName }}</el-descriptions-item>
        <el-descriptions-item v-if="detail.baseAmount != null" label="商品原价">¥{{ detail.baseAmount }}</el-descriptions-item>
        <el-descriptions-item v-if="Number(detail.priceIncreaseRate)>0" label="打手涨价">{{ Number(detail.priceIncreaseRate) }}%（¥{{ detail.priceIncreaseAmount }}）</el-descriptions-item>
        <el-descriptions-item label="用户">
          <div>{{ detail.userNickname || ('ID: ' + detail.userId) }}</div>
          <MembershipBadge :tier="detail.customerMembership" show-name />
        </el-descriptions-item>
        <el-descriptions-item label="客户手机号">{{ detail.userPhone || '-' }}</el-descriptions-item>
        <el-descriptions-item label="订单结算">{{ settlementLabel(detail.settled) }}</el-descriptions-item>
        <el-descriptions-item label="打手">{{ detail.playerName || (detail.playerId ? 'ID: ' + detail.playerId : '未指派') }}</el-descriptions-item>
        <el-descriptions-item v-if="detail.designatedPlayerId" label="客户指定打手">ID: {{ detail.designatedPlayerId }}（改派其他打手将解除原指定）</el-descriptions-item>
        <el-descriptions-item label="归属客服">
          <el-select v-if="canManage && allowed('ASSIGN_CS',detail)" v-model="detailCsId" size="small" style="width:150px" @change="saveCsAssignment">
            <el-option label="公共池（未分配）" :value="0" />
            <el-option v-for="s in csStaff" :key="s.id" :label="s.nickname || s.username" :value="s.id" />
          </el-select>
          <span v-else>{{ detail.csName || '公共池' }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="游戏账号">{{ detail.gameAccount || '-' }}</el-descriptions-item>
        <el-descriptions-item label="联系方式">{{ detail.contact || '-' }}</el-descriptions-item>
        <el-descriptions-item label="下单时间">{{ detail.createdAt }}</el-descriptions-item>
        <el-descriptions-item label="指派时间">{{ detail.assignTime || '-' }}</el-descriptions-item>
        <el-descriptions-item label="完成时间">{{ detail.completeTime || '-' }}</el-descriptions-item>
        <el-descriptions-item label="备注" :span="2">{{ detail.remark || '-' }}</el-descriptions-item>
        <el-descriptions-item v-if="parsedExtraFields(detail).length" label="动态字段" :span="2">
          <div v-for="f in parsedExtraFields(detail)" :key="f.key" style="margin-bottom:4px">
            <span style="color:#909399">{{ f.key }}：</span>{{ f.value }}
          </div>
        </el-descriptions-item>
      </el-descriptions>
      <OrderTeamPanel v-if="detail && (detail.playerId || detail.teammates?.length || canManageTeam && ['PAID','ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS'].includes(detail.status))" :key="detail.id" :order="detail"
        :admin="isAdmin" :can-manage="canManageTeam" :can-switch-primary="Boolean(actions(detail).primary)" @changed="refreshTeamOrder" />
      <div v-if="detail && !isH5" class="detail-actions">
        <el-button v-if="canAssign(detail)" type="primary" @click="openAssignDialog(detail)">{{ detail.status === 'ASSIGNED' ? '重新指派' : '指派打手' }}</el-button>
        <el-button v-if="actions(detail).release" :disabled="savingAction" @click="handleRelease(detail)">撤回指派</el-button>
        <el-button v-if="canRefund(detail)" type="danger" plain :disabled="savingAction" @click="handleRefund(detail)">发起退款</el-button>
        <el-button v-if="actions(detail).confirm" type="primary" :disabled="savingAction" @click="handleConfirm(detail)">结单</el-button>
      </div>
      <div v-if="progressList.length" class="progress-section">
        <h4 style="margin:20px 0 12px;color:#303133">订单进度</h4>
        <el-timeline>
          <el-timeline-item v-for="(p, idx) in progressList" :key="idx" :timestamp="p.createdAt" placement="top"
            :type="idx === progressList.length - 1 ? 'primary' : ''">
            <span>{{ p.content || p.description || orderStatusLabel(p.toStatus) || p.toStatus }}</span>
            <span v-if="p.operatorType" style="margin-left:8px;color:#909399;font-size:12px">({{ { USER: '用户', PLAYER: '打手', CS: '客服', SYSTEM: '系统', ADMIN: '管理员' }[p.operatorType] || p.operatorType }})</span>
            <div v-if="p.remark && p.type?.startsWith('TEAMMATE_')" class="team-audit-reason">原因：{{ p.remark }}</div>
            <div v-if="p.images" class="progress-images">
              <el-image lazy
                v-for="(img, imgIdx) in p.images.split(',')"
                :key="img + imgIdx"
                :src="img"
                :preview-src-list="p.images.split(',')"
                :initial-index="imgIdx"
                fit="cover"
                class="progress-image"
              />
            </div>
          </el-timeline-item>
        </el-timeline>
      </div>
      <template v-if="isH5" #footer><div class="biz-footer">
        <el-button @click="detailVisible=false">返回列表</el-button>
        <el-button v-if="actions(detail).release" :disabled="savingAction || detailLoading" @click="handleRelease(detail)">撤回指派</el-button>
        <el-button v-if="detail && canRefund(detail)" type="danger" plain :disabled="savingAction || detailLoading" @click="handleRefund(detail)">发起退款</el-button>
        <el-button v-if="detail && canAssign(detail)" type="primary" :disabled="detailLoading" @click="openAssignDialog(detail)">{{ detail.status === 'ASSIGNED' ? '重新指派' : '指派打手' }}</el-button>
        <el-button v-else-if="actions(detail).confirm" type="primary" :disabled="savingAction || detailLoading" @click="handleConfirm(detail)">结单</el-button>
      </div></template>
    </el-dialog>
    <!-- 指派弹窗 -->
    <el-dialog v-model="assignVisible" :title="batchPlayers.length ? '为 '+batchPlayers.length+' 单指派打手' : assignMode === 'reassign' ? '重新指派打手' : '指派打手'"
      width="min(600px, calc(100vw - 32px))" :close-on-click-modal="false"
      :close-on-press-escape="!assigning" :show-close="!assigning">
      <p v-if="assignmentCandidates" class="assignment-note">
        {{ assignmentCandidates.requiredLevelId == null ? '订单未限制打手等级' :
          '订单要求等级：' + (assignmentCandidates.requiredLevelName || '等级 #' + assignmentCandidates.requiredLevelId) }}
        · 仅显示在线打手
      </p>
      <p v-if="!batchPlayers.length && assignTargetOrder?.designatedPlayerId" class="assignment-note">
        该订单原由客户指定打手（ID: {{ assignTargetOrder.designatedPlayerId }}），改派给其他打手将解除原指定并通知客户。
      </p>
      <el-form :inline="true" @submit.prevent="searchPlayers">
        <el-form-item><el-input v-model="playerSearch" placeholder="按打手昵称搜索" aria-label="打手昵称" clearable :disabled="assigning" @clear="searchPlayers" /></el-form-item>
        <el-form-item><el-button type="primary" native-type="submit" :disabled="assigning">搜索</el-button></el-form-item>
      </el-form>
      <LoadFeedback :error="candidateError" label="候选打手" @retry="fetchPlayers" />
      <p v-if="assignError" class="assignment-error" role="alert">{{ assignError }}</p>
      <el-table v-if="!candidateError" :data="playerList" v-loading="playerLoading" stripe size="small" max-height="300"
        :empty-text="playerLoading ? '正在加载候选打手…' : '暂无符合条件的在线打手'">
        <el-table-column prop="id" label="ID" width="64" />
        <el-table-column prop="nickname" label="昵称" min-width="90" show-overflow-tooltip />
        <el-table-column label="等级" min-width="90" show-overflow-tooltip>
          <template #default="{ row }">{{ row.levelName || (row.levelId == null ? '未分级' : '等级 #' + row.levelId) }}</template>
        </el-table-column>
        <el-table-column label="接单数" width="85">
          <template #default="{ row }">{{ row.activeOrders }} / {{ assignmentCandidates.maxConcurrent }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="playerLoading || assigning || isFull(row)" @click="handleAssign(row)">
              {{ isFull(row) ? '订单已满' : '选择' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-if="!candidateError && assignmentCandidates?.players?.total > candidatePageSize"
        v-model:current-page="candidatePage" :page-size="candidatePageSize" :total="Number(assignmentCandidates.players.total)"
        layout="total, prev, pager, next, jumper" :pager-count="5" :disabled="assigning" @current-change="fetchPlayers" />
    </el-dialog>
  </div>
</template>
<script setup>
import { isH5Path } from '@/utils/h5-route'
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import { useRoute } from 'vue-router'
import {can, isDemoSession} from '@/utils/staff-permissions'
import OrderMobileFilters from './OrderMobileFilters.vue'
import H5PageSkeleton from '@/components/h5/H5PageSkeleton.vue'
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
import OrderTeamPanel from './OrderTeamPanel.vue'
import ManualOrderDialog from './ManualOrderDialog.vue'
import { adminOrderEditRemark, adminOrderBatch, adminOrderDelete, releaseOrderAssignment } from '@/api/orders'
import { orderRescueActions } from './order-rescue-actions'
import { useResponsive } from '@/utils/responsive'
import { ref, reactive, onMounted, onBeforeUnmount, computed, watch } from 'vue'
import { useLoadTask } from '@/composables/useLoadTask'
import LoadFeedback from '@/components/LoadFeedback.vue'
import { adminOrderList, adminOrderDetail, adminOrderAssign, adminOrderRefund, adminOrderConfirm, adminOrderProgress, adminOrderReassignCs, csOrderList, csOrderDetail, csOrderAssign, csOrderRefund, csOrderConfirm, csOrderProgress } from '@/api/orders'
import { orderAssignmentCandidates } from '@/api/order-assignment'
import { csRoutingStaff } from '@/api/cs-routing'
import { useUserStore } from '@/stores/user'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import Pagination from '@/components/Pagination.vue'
const { isCompact, isNarrow } = useResponsive()

const userStore = useUserStore()
const isAdmin = userStore.role === 'admin'
const canManage = computed(() => isAdmin && !isDemoSession() && can('order.manage'))
function actions(row) {
  return orderRescueActions(row, { admin: isAdmin, staffId: userStore.adminId,
    manage: !isDemoSession() && can('order.manage'), refund: !isDemoSession() && can('order.refund') })
}
const canManageTeam = computed(() => Boolean(actions(detail.value).team))
// 兼容后端大写和前端小写枚举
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
function settlementLabel(value) { return value == null ? '未返回' : Number(value) === 1 ? '已结算' : '未结算' }
function orderStatusLabel(s) { return orderStatusMap[s] || s }
function orderTagType(s) { return orderTagTypeMap[s] || '' }
function parsedExtraFields(order) {
  if (!order?.extraFields) return []
  try {
    const obj = typeof order.extraFields === 'string' ? JSON.parse(order.extraFields) : order.extraFields
    return Object.entries(obj).map(([key, value]) => ({ key, value }))
  } catch { return [] }
}
const exceptionLabels = { REFUND_HOLD:'退款挂起', REFUND_IN_SERVICE:'履约单有待审退款', UNSETTLED_CONFIRMED:'已完成未结算', REFUND_FAILED:'退款失败', REFUNDED_IN_SERVICE:'已退款仍在履约链', MISSING_PLAYER:'履约缺少主打手', PREMIUM_LEVEL_UNVERIFIED:'等级溢价待核账', RECOVERY_PENDING:'收益待追回' }
const query = reactive({ exceptionType:'', pageNum: 1, pageSize: 10, orderNo: '', status: '', csId: null })
const csStaff = ref([])
const detailCsId = ref(0)
const { data: result, loading, error: loadError, run: loadOrders } = useLoadTask(async params => {
  const fn = isAdmin ? adminOrderList : csOrderList
  return (await fn(params, { silent: true })).data || {}
}, {})
const list = computed(() => result.value.records || [])
const total = computed(() => Number(result.value.total || 0))
const manualOpen=ref(false), selected=ref([]), orderTable=ref(null), editing=ref(null), mutating=ref(false)
const csOpen=ref(false), csIds=ref([]), csTarget=ref(null), batchPlayers=ref([])
const batchActionKeys = { ASSIGN_CS: 'assignCs', ASSIGN_PLAYER: 'batchAssign', CANCEL: 'cancel', DELETE: 'remove' }
function allowed(action,row) {
  return Boolean(actions(row)[batchActionKeys[action]])
}
function eligible(action) {
  return !loading.value && !mutating.value && selected.value.length>0 && selected.value.length<=50 && selected.value.every(row=>allowed(action,row))
}
function fetchData() { selected.value=[]; editing.value=null; orderTable.value?.clearSelection(); return loadOrders({ ...query }) }
function openCs(){csIds.value=selected.value.map(row=>row.id); csTarget.value=null; csOpen.value=true}
async function saveBulkCs(){
  if(mutating.value || csTarget.value==null)return
  mutating.value=true
  try {await adminOrderBatch({action:'ASSIGN_CS',ids:csIds.value,targetId:csTarget.value}); csOpen.value=false; ElMessage.success('已指派客服'); await fetchData()}
  finally {mutating.value=false}
}
// 提交新备注时带上编辑前的值，供服务端检查是否已被其他操作覆盖。
async function saveNote(){
  if(!editing.value || mutating.value)return
  const {id,previousRemark,remark}=editing.value
  mutating.value=true
  try {await adminOrderEditRemark(id,{previousRemark,remark}); ElMessage.success('备注已保存'); await fetchData()}
  finally {mutating.value=false}
}
async function changeOrders(action,rows,single=false){
  if(mutating.value || !rows.length)return
  const ids=rows.map(r=>r.id), del=action==='DELETE', label=del?'删除':'取消'
  const what=single?'订单 '+rows[0].orderNo:'选中的 '+ids.length+' 笔订单'
  try {await ElMessageBox.confirm(del?'从运营列表删除'+what+'？待支付订单将先取消并释放商品占用。':'取消'+what+'？商品占用将释放。',label+'确认',
    {type:'warning',confirmButtonText:'确认'+label,cancelButtonText:'返回'})} catch {return}
  mutating.value=true
  try {
    if(single && del)await adminOrderDelete(ids[0]); else await adminOrderBatch({action,ids})
    ElMessage.success('已'+label+' '+ids.length+' 单')
    if(del && ids.length>=list.value.length && query.pageNum>1)query.pageNum--
    await fetchData()
  } finally {mutating.value=false}
}
function applyFilters(filters) { Object.assign(query, filters); searchOrders() }
function searchOrders() { query.pageNum = 1; return fetchData() }
function resetSearch() { query.orderNo = ''; query.status = ''; query.exceptionType = ''; query.csId = null; searchOrders() }
// 详情
const detailVisible = ref(false), detail = ref(null), detailLoading = ref(false), progressList = ref([])
const savingAction = ref(false)
const openedId = ref(null)
let detailRequest = 0
async function showDetail(id) {
  const request = ++detailRequest
  openedId.value = id
  detailVisible.value = true; detailLoading.value = true; detail.value = null; progressList.value = []
  try {
    const detailFn = isAdmin ? adminOrderDetail : csOrderDetail
    const progressFn = isAdmin ? adminOrderProgress : csOrderProgress
    const detailRes = await detailFn(id)
    if (request !== detailRequest) return
    detail.value = detailRes.data
    detailCsId.value = detail.value?.csId || 0
    try { const timeline = await progressFn(id); if (request === detailRequest) progressList.value = timeline.data || [] }
    catch (_) { if (request !== detailRequest) return; progressList.value = []; ElMessage.warning('订单进度加载失败，可稍后重试') }
  } catch (_) {
    if (request !== detailRequest) return
    ElMessage.error('订单详情加载失败，请稍后重试')
  } finally { if (request === detailRequest) detailLoading.value = false }
}
async function refreshTeamOrder() {
  const id = detail.value?.id
  if (!id || !detailVisible.value) return
  try {
    const [fresh, timeline] = await Promise.all([
      (isAdmin ? adminOrderDetail : csOrderDetail)(id),
      (isAdmin ? adminOrderProgress : csOrderProgress)(id),
    ])
    if (detailVisible.value && detail.value?.id === id) {
      detail.value = fresh.data
      progressList.value = timeline.data || []
      fetchData()
    }
  } catch (_) { ElMessage.warning('协同操作已保存，订单详情可稍后刷新') }
}
async function loadCsStaff() {
  if (!isAdmin) return
  try { csStaff.value = (await csRoutingStaff()).data || [] } catch (_) { csStaff.value = [] }
}
async function saveCsAssignment(value) {
  if (!detail.value?.id) return
  try {
    await adminOrderReassignCs(detail.value.id, value || null)
    ElMessage.success('归属客服已更新')
    await showDetail(detail.value.id)
    fetchData()
  } catch (_) {
    detailCsId.value = detail.value?.csId || 0
  }
}
async function handleConfirm(row) {
  if (savingAction.value || !actions(row).confirm) return
  savingAction.value = true
  try {
    try { await ElMessageBox.confirm('确定手动结单？订单将变为已确认状态。', '结单确认', { type: 'warning' }) }
    catch { return }
    const fn = isAdmin ? adminOrderConfirm : csOrderConfirm
    await fn(row.id)
    ElMessage.success('结单成功')
    await refreshAfterAction(row.id)
  } finally {
    savingAction.value = false
  }
}
// 指派
const assignVisible = ref(false), assignOrderId = ref(null), assignMode = ref('assign'), assignTargetOrder = ref(null)
const playerSearch = ref(''), candidateKeyword = ref(''), candidatePage = ref(1)
const assignmentCandidates = ref(null), playerLoading = ref(false), candidateError = ref('')
const assigning = ref(false), assignError = ref('')
const candidatePageSize = 20
let candidateRequest = 0
const playerList = computed(() => playerLoading.value ? [] : assignmentCandidates.value?.players?.records || [])
const canRefund = row => Boolean(actions(row).refund)
const canAssign = row => Boolean(actions(row).assign)
function openBatchPlayers() {
  let rows=selected.value.slice()
  if (rows.some(r => r.designatedPlayerId)) {
    return ElMessage.warning('包含客户指定打手的订单不支持批量改派，请单独点击改派')
  }
  if (new Set(rows.map(r=>r.requestedPlayerLevelId).filter(Boolean)).size>1) return ElMessage.warning('所选订单的打手要求不一致，请分批指派')
  openAssignDialog(rows.find(r=>r.requestedPlayerLevelId) || rows[0],rows)
}
function openAssignDialog(row, batch=[]) {
  if (assigning.value || !canAssign(row)) return
  batchPlayers.value=batch
  assignTargetOrder.value = row
  assignOrderId.value = row.id
  assignMode.value = row.status === 'ASSIGNED' ? 'reassign' : 'assign'
  playerSearch.value = ''
  assignmentCandidates.value = null
  assignVisible.value = true
  searchPlayers()
}
function searchPlayers() {
  if (assigning.value) return
  candidateKeyword.value = playerSearch.value.trim()
  candidatePage.value = 1
  assignError.value = ''
  return fetchPlayers()
}
async function fetchPlayers() {
  if (!assignVisible.value) return
  const current = ++candidateRequest
  playerLoading.value = true
  candidateError.value = ''
  try {
    const res = await orderAssignmentCandidates(isAdmin, assignOrderId.value, {
      pageNum: candidatePage.value, pageSize: candidatePageSize, keyword: candidateKeyword.value
    })
    if (current === candidateRequest) assignmentCandidates.value = res.data
  } catch (error) {
    if (current === candidateRequest) candidateError.value = error?.response?.data?.msg || error?.message || '请稍后重试'
  } finally {
    if (current === candidateRequest) playerLoading.value = false
  }
}
function isFull(row) {
  return Number(row.activeOrders)+Math.max(1,batchPlayers.value.length)>assignmentCandidates.value?.maxConcurrent ||
    batchPlayers.value.some(o=>String(o.playerId)===String(row.id))
}
// 指派基于当前可选打手列表；批量走管理端接口，单单按管理员或客服角色提交。
async function handleAssign(row) {
  if (assigning.value || playerLoading.value || candidateError.value || !playerList.value.includes(row) || isFull(row)) return
  assigning.value = true
  assignError.value = ''
  const orderId = assignOrderId.value
  const targetDesignated = !batchPlayers.value.length ? assignTargetOrder.value?.designatedPlayerId : null
  if (targetDesignated && String(targetDesignated) !== String(row.id)) {
    try {
      await ElMessageBox.confirm(
        `该订单原由客户指定打手（ID: ${targetDesignated}），改派给「${row.nickname || ('打手 #' + row.id)}」将解除原指定并通知客户，确认继续？`,
        '改派确认',
        { type: 'warning', confirmButtonText: '确认改派', cancelButtonText: '取消' }
      )
    } catch { assigning.value = false; return }
  }
  try {
    if (batchPlayers.value.length) await adminOrderBatch({action:'ASSIGN_PLAYER',ids:batchPlayers.value.map(o=>o.id),targetId:row.id})
    else await (isAdmin ? adminOrderAssign : csOrderAssign)(orderId, row.id)
    ElMessage.success(assignMode.value === 'reassign' ? '重新指派成功' : '指派成功')
    assignVisible.value = false
    fetchData()
    if (detailVisible.value && detail.value?.id === orderId) showDetail(orderId)
  } catch (error) {
    assignError.value = error?.response?.data?.msg || error?.message || '指派失败，请重试'
    await fetchPlayers()
  } finally {
    assigning.value = false
  }
}
watch(assignVisible, visible => { if (!visible) ++candidateRequest })
onBeforeUnmount(() => { ++candidateRequest })
async function handleRefund(row) {
  if (savingAction.value || !canRefund(row)) return
  savingAction.value = true
  try {
    try { await ElMessageBox.confirm('确定为该订单发起整单退款申请？提交后将进入退款审批流程，不会立即打款。', '发起退款确认', { type: 'warning' }) }
    catch { return }
    await (isAdmin ? adminOrderRefund : csOrderRefund)(row.id)
    ElMessage.success('退款申请已提交')
    await refreshAfterAction(row.id)
  } finally { savingAction.value = false }
}
async function handleRelease(row) {
  if (savingAction.value || !actions(row).release) return
  savingAction.value = true
  try {
    let reason
    try {
      const result = await ElMessageBox.prompt('订单将放回待接池，原打手将收到通知。请输入撤回原因。', '撤回指派', {
        type: 'warning', inputType: 'textarea', confirmButtonText: '确认撤回', cancelButtonText: '返回',
        inputValidator: value => (value?.trim().length > 0 && value.trim().length <= 200) || '请填写 1 至 200 字'
      })
      reason = result.value.trim()
    } catch { return }
    await releaseOrderAssignment(isAdmin, row.id, { expectedPlayerId: row.playerId ?? null,
      expectedDesignatedPlayerId: row.designatedPlayerId ?? null, reason })
    ElMessage.success('订单已返回待接池')
    await refreshAfterAction(row.id)
  } finally { savingAction.value = false }
}
async function refreshAfterAction(id) {
  await Promise.all([fetchData(), detailVisible.value && detail.value?.id === id ? showDetail(id) : null])
}
function parsedAddons(row) {
  if (!row?.addonInfo) return []
  try {
    const list = typeof row.addonInfo === 'string' ? JSON.parse(row.addonInfo) : row.addonInfo
    return Array.isArray(list) ? list.filter(item => item && typeof item.name === 'string') : []
  } catch (_) {
    return []
  }
}
const route = useRoute()
const isH5 = computed(() => isH5Path(route.path))
onMounted(loadCsStaff)
watch(() => route.query, queryParams => {
  query.orderNo = typeof queryParams.orderNo === 'string' ? queryParams.orderNo.slice(0, 32) : ''
  query.status = queryParams.status === 'PAID' ? 'PAID' : ''
  searchOrders()
}, { immediate: true })
</script>
<style scoped>
.search-form { margin-bottom: 16px; }
.manage-header,.bulk-actions {display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.manage-header {justify-content:space-between}
.bulk-actions {margin-bottom:12px}
.bulk-actions .el-button {margin-left:0}
.assignment-note { color: var(--el-text-color-secondary); }
.assignment-error { color: var(--el-color-danger); }
.detail-actions { margin-top: 16px; text-align: right; }
.team-audit-reason { color: var(--el-text-color-secondary); font-size: 12px; margin-top: 6px; overflow-wrap: anywhere; }
.team-member { padding: 8px 0; border-top: 1px solid #ebeef5; }
.team-member:first-of-type { border-top: 0; }
.team-member-main { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.team-name { font-weight: 500; }
.team-member-meta { display: flex; align-items: center; gap: 8px 14px; flex-wrap: wrap; margin: 6px 0 0 38px; color: #909399; font-size: 12px; }
.progress-images { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 10px; }
.progress-image { width: 72px; height: 72px; border-radius: 6px; overflow: hidden; }
</style>
