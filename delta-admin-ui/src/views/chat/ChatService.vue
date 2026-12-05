<template>
  <div class="chat-service" :class="{ 'h5-conversation': h5 }">
    <!-- 左侧会话列表 -->
    <ChatSessionPanel v-show="!isCompact || !mobileChatOpen" :sessions="sessions" :mobile="h5"
      :active-id="(!isCompact || mobileChatOpen) ? currentSession?.id : null"
      :loading="sessionsLoading" :error="sessionsError" @select="selectSession" @refresh="fetchSessions" />

    <!-- 右侧聊天区 -->
    <div v-show="!isCompact || mobileChatOpen" class="chat-panel">
      <template v-if="currentSession">
        <div class="chat-header">
          <button v-if="h5" class="chat-back" type="button" aria-label="返回会话列表" @click="mobileChatOpen = false"><H5Icon name="back" /></button>
          <el-button v-else-if="isCompact" plain size="small" aria-label="返回会话列表" @click="mobileChatOpen = false">返回会话</el-button>
          <span class="chat-title">{{ currentSession.targetName || '用户 #' + currentSession.id }}</span>
          <MembershipBadge :tier="currentSession.customerMembership" show-name />
          <el-tag size="small">{{ typeMap[currentSession.type] || currentSession.type }}</el-tag>
          <el-tag v-if="currentSession.status === 'CLOSED'" size="small" type="info">
            已结束{{ currentSession.rating ? ' · ' + currentSession.rating + ' 星' : '' }}
          </el-tag>
          <el-button v-if="isStaffChat(currentSession)" plain @click="transferId=currentSession.id">转接聊天</el-button>
          <el-button
            v-if="currentSession.status !== 'CLOSED'"
            class="close-session-button"
            plain
            size="small"
            type="danger"
            @click="closeCurrentSession"
          >结束会话</el-button>
        </div>

        <div v-if="handoff.orderIds.length || handoff.note || handoffError" class="handoff-context">
          <el-button v-for="id in handoff.orderIds" :key="id" link type="primary" @click="showOrderDetail({id})">关联订单 #{{ id }}</el-button>
          <span v-if="handoff.note">交接备注：{{ handoff.note }}</span>
          <el-button v-if="handoffError" link @click="loadContext">交接信息加载失败，重试</el-button>
        </div>
        <MessageStream :key="currentSession.id" ref="messageStream" :messages="messages" :mobile="h5" :busy="historyBusy" :error="historyError"
          @retry="chat.load" @product="showProductDetail" @order="showOrderDetail" @complaint="openComplaintFromOrder" />

        <!-- 快捷回复栏 -->
        <div v-if="showQuickReply" class="quick-reply-bar">
          <div class="qr-header">
            <span>快捷回复</span>
            <el-button link size="small" @click="showQuickReply = false">收起</el-button>
          </div>
          <div class="qr-list">
            <div v-for="qr in quickReplies" :key="qr.id" class="qr-item" @click="useQuickReply(qr)">
              {{ qr.content }}
            </div>
            <div v-if="quickReplies.length === 0" class="qr-empty">暂无快捷回复，请在系统管理中添加</div>
          </div>
        </div>
        <div class="chat-input">
          <div class="chat-tools">
          <el-button @click="toggleQuickReply" :type="showQuickReply ? 'warning' : ''" plain size="small"><H5Icon v-if="h5" name="messages" :size="16" />快捷</el-button>
          <el-button plain size="small" @click="pickImage"><H5Icon v-if="h5" name="image" :size="16" /><template v-else>🖼️ </template>图片</el-button>
          <el-button plain size="small" @click="openProductPicker"><H5Icon v-if="h5" name="box" :size="16" /><template v-else>🛒 </template>商品</el-button>
          <el-button v-if="currentSession?.type === 'USER_CS'" plain size="small" type="danger" @click="openComplaintFromChat"><H5Icon v-if="h5" name="alert" :size="16" /><template v-else>📋 </template>投诉</el-button>
          </div>
          <div class="chat-compose">
          <el-input
            v-model="inputText"
            placeholder="输入回复内容..."
            aria-label="回复内容"
            enterkeyhint="send"
            @keydown.enter="handleComposerEnter"
            :disabled="sending || currentSession?.status === 'CLOSED'"
          />
          <el-button ref="sendBtnRef" type="primary" @click="sendText" :loading="sending" :disabled="currentSession?.status === 'CLOSED'">发送</el-button>
          </div>
          <input ref="fileInput" type="file" accept="image/*" style="display:none" @change="onFileChange" />
        </div>

        <!-- 商品选择弹窗 -->
        <el-dialog v-model="productPickerVisible" title="选择商品发送" width="560px" destroy-on-close>
          <div class="picker-search">
            <el-input v-model="pickerKeyword" placeholder="搜索商品名称..." clearable :prefix-icon="Search" />
          </div>
          <div class="picker-grid" v-loading="pickerLoading">
            <div
              v-for="p in filteredPickerProducts"
              :key="p.id"
              class="picker-card"
              @click="doSendProduct(p)"
            >
              <div class="picker-card-cover">
                <el-image lazy v-if="p.coverImage" :src="thumbnailUrl(p.coverImage,160)" fit="cover" style="width:100%;height:100%" />
                <div v-else class="picker-card-noimg">暂无图片</div>
              </div>
              <div class="picker-card-body">
                <div class="picker-card-name">{{ p.name }}</div>
                <div class="picker-card-bottom">
                  <span class="picker-card-price">¥{{ Number(p.price||0).toFixed(2) }}</span>
                  <el-button type="primary" size="small" plain>发送</el-button>
                </div>
              </div>
            </div>
            <div v-if="!pickerLoading && filteredPickerProducts.length===0" class="picker-empty">
              <el-empty description="暂无商品" :image-size="80" />
            </div>
          </div>
        </el-dialog>
      </template>
      <div v-else class="empty-chat">
        <el-empty description="选择一个会话开始回复" />
      </div>
    </div>

    <ChatTransferDialog v-if="transferId" :key="transferId" :session-id="transferId"
      @close="transferId=null" @transferred="transferDone" />

    <!-- 商品详情弹窗（完整版） -->
    <el-dialog v-model="productDialogVisible" title="商品详情" width="560px" destroy-on-close>
      <div v-loading="productDetailLoading">
        <div v-if="productDetail" class="product-full">
          <!-- 封面 + 图片轮播 -->
          <div class="product-gallery">
            <el-carousel v-if="productAllImages.length > 1" height="280px" indicator-position="outside">
              <el-carousel-item v-for="(img, i) in productAllImages" :key="i">
                <el-image lazy :src="thumbnailUrl(img,640)" fit="contain" style="width:100%;height:280px" :preview-src-list="productAllImages" :initial-index="i" />
              </el-carousel-item>
            </el-carousel>
            <el-image lazy v-else-if="productAllImages.length === 1" :src="thumbnailUrl(productAllImages[0],640)" fit="contain" style="width:100%;height:280px;border-radius:8px" :preview-src-list="productAllImages" />
            <div v-else class="no-image">暂无图片</div>
          </div>
          <!-- 信息区 -->
          <div class="product-main">
            <div class="product-title">{{ productDetail.name }}</div>
            <div class="product-price-row">
              <span class="price-val">¥{{ Number(productDetail.price || 0).toFixed(2) }}</span>
              <el-tag v-if="productDetail.isRecommend === 1" type="danger" size="small">推荐</el-tag>
              <el-tag :type="productDetail.status === 1 ? 'success' : 'info'" size="small">{{ productDetail.status === 1 ? '上架中' : '已下架' }}</el-tag>
            </div>
          </div>
          <el-descriptions :column="isNarrow ? 1 : 2" border size="small" class="product-desc-table">
            <el-descriptions-item label="分类ID">{{ productDetail.categoryId || '-' }}</el-descriptions-item>
            <el-descriptions-item label="排序">{{ productDetail.sortOrder ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="销量">{{ productDetail.salesCount ?? 0 }}</el-descriptions-item>
            <el-descriptions-item label="评分">{{ productDetail.avgRating ? Number(productDetail.avgRating).toFixed(1) + ' 分' : '-' }}</el-descriptions-item>
            <el-descriptions-item label="评价数">{{ productDetail.reviewCount ?? 0 }}</el-descriptions-item>
            <el-descriptions-item label="创建时间">{{ productDetail.createdAt || '-' }}</el-descriptions-item>
            <el-descriptions-item label="描述" :span="2">
              <div class="product-description">{{ productDetail.description || '暂无描述' }}</div>
            </el-descriptions-item>
          </el-descriptions>
        </div>
      </div>
    </el-dialog>

    <!-- 投诉工单创建弹窗 -->
    <el-dialog v-model="complaintVisible" title="创建投诉工单" width="550px" destroy-on-close>
      <el-form ref="complaintFormRef" :model="complaintForm" :rules="complaintRules" label-width="90px">
        <el-form-item label="用户">
          <div class="selected-info">
            <el-avatar :src="thumbnailUrl(complaintForm._userAvatar,160)" :size="28">{{ (complaintForm._userName || '')[0] || '用' }}</el-avatar>
            <span>{{ complaintForm._userName || '-' }}</span>
            <el-tag size="small" type="info">ID: {{ complaintForm.userId }}</el-tag>
          </div>
        </el-form-item>
        <el-form-item label="关联订单" prop="orderId">
          <el-select
            v-model="complaintForm.orderId"
            placeholder="选择订单"
            filterable
            style="width:100%"
            :loading="complaintOrdersLoading"
            @change="onComplaintOrderChange"
          >
            <el-option v-for="o in complaintOrders" :key="o.id" :value="o.id" :label="o.orderNo + ' - ' + o.productName">
              <div style="display:flex;justify-content:space-between;align-items:center">
                <span>{{ o.orderNo }} - {{ o.productName }}</span>
                <span style="font-size:12px;color:#999">¥{{ o.amount }} · {{ orderStatusMap[o.status] || o.status }}</span>
              </div>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="投诉类型" prop="type">
          <el-select v-model="complaintForm.type" placeholder="选择类型">
            <el-option label="服务态度" value="服务态度" /><el-option label="代练质量" value="代练质量" />
            <el-option label="账号安全" value="账号安全" /><el-option label="违规操作" value="违规操作" />
            <el-option label="其他" value="其他" />
          </el-select>
        </el-form-item>
        <el-form-item label="投诉内容" prop="content">
          <el-input v-model="complaintForm.content" type="textarea" :rows="4" placeholder="描述投诉内容" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="complaintVisible = false">取消</el-button>
        <el-button type="primary" :loading="complaintSubmitting" @click="submitComplaint">创建</el-button>
      </template>
    </el-dialog>

    <OrderContextDrawer v-model="orderDialogVisible" :order-detail="orderDetail" :order-detail-loading="orderDetailLoading"
      :order-progress-list="orderProgressList" :order-confirm-loading="orderConfirmLoading" :is-narrow="isNarrow"
      @confirm="handleOrderConfirm" @complaint="openComplaintFromOrderDetail" />
  </div>
</template>

<script setup>
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import ChatTransferDialog from './ChatTransferDialog.vue'
import { handoffContext } from '@/api/chat-handoff'
import { isH5Path } from '@/utils/h5-route'
import H5Icon from '@/components/h5/H5Icon.vue'
import ChatSessionPanel from './ChatSessionPanel.vue'
import MessageStream from './MessageStream.vue'
import OrderContextDrawer from './OrderContextDrawer.vue'
import { useChatWebSocket } from './useChatWebSocket'
import { orderStatusMap } from './chatPresentation'
import { useLoadTask } from '@/composables/useLoadTask'
import { useRoute } from 'vue-router'
import { useWorkbenchStore } from '@/stores/workbench'
import request from '@/utils/request'
const workbench = useWorkbenchStore()
const route = useRoute()
import { useResponsive } from '@/utils/responsive'
import { ref, reactive, computed, nextTick, watch, onMounted } from 'vue'
import { PLANE_EASE_FLIGHT, PLANE_FLIGHT_MS, planeFlightKeyframes } from '../../../../contracts/paper-plane-flight'
import { csChatSessionList, adminOrderDetail, adminOrderConfirm, csOrderDetail, csOrderConfirm, csOrderProgress, getActiveQuickReplies, uploadFile, csComplaintCreate, csOrderList } from '@/api/business'
import { getProductDetail, getProductList } from '@/api/product'
import { useUserStore } from '@/stores/user'
import { useChatStore } from '@/stores/chat'
import { Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from '@/utils/confirmation-service'
import {thumbnailUrl} from '@/utils/image'

const { isCompact: compactViewport, isNarrow } = useResponsive()
const h5 = computed(() => isH5Path(route.path))
const isCompact = computed(() => h5.value || compactViewport.value)

const userStore = useUserStore()
const chatStore = useChatStore()

const isAdmin = userStore.role === 'admin'
const typeMap = { USER_PLAYER: '订单', USER_CS: '客服', PLAYER_CS: '打手客服', PLAYER_PLAYER: '组队' }
// ===== 会话列表 =====
const { data: sessions, loading: sessionsLoading, error: sessionsError, run: fetchSessions } = useLoadTask(async () => {
  const { data } = await csChatSessionList({ pageNum: 1, pageSize: 100, type: 'USER_CS' }, { silent: true })
  return data?.records || data || []
}, [])

async function closeCurrentSession() {
  if (!currentSession.value || currentSession.value.status === 'CLOSED') return
  const target=chat.ticket(), sid=currentSession.value.id
  try {
    await ElMessageBox.confirm('结束后用户仍可查看历史消息，并可对本次客服服务评分。确定结束当前会话？', '结束客服会话', {
      type: 'warning',
      confirmButtonText: '结束会话',
      cancelButtonText: '取消'
    })
  } catch (_) {
    return
  }
  try {
    if (!chat.current(target)) return
    await request({
      url: '/common/chat/session/' + sid + '/close',
      method: 'post',
      params: { chatRole: 'CS' }
    })
    if (!chat.current(target)) { fetchSessions(); return }
    currentSession.value.status = 'CLOSED'
    ElMessage.success('会话已结束，用户可进行评分')
    fetchSessions()
  } catch (_) {
    ElMessage.error('结束会话失败，请重试')
  }
}

// ===== 聊天消息 =====
const messageStream=ref(null)
const chat=useChatWebSocket({store:chatStore,user:userStore,senderType:isAdmin?'ADMIN':'CS',
  onListChange:fetchSessions,onRead:()=>workbench.changed(),scroll:scrollToBottom})
const {currentSession,messages,historyBusy,historyError,send:sendViaWs}=chat
const mobileChatOpen = ref(false)
const inputText = ref('')
const drafts = new Map() // memory only; discarded on leaving the workbench
const sending = ref(false)
const sendBtnRef = ref(null)
function launchAdminPlane() {
  if (typeof window === 'undefined' || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const host = sendBtnRef.value?.$el
  if (!host || typeof host.animate !== 'function') return
  host.animate([
    { transform: 'scale(1)' },
    { transform: 'scale(0.93)', offset: 0.25 },
    { transform: 'scale(1.03)', offset: 0.6 },
    { transform: 'scale(1)' },
  ], { duration: 380, easing: 'cubic-bezier(0.22, 0.61, 0.36, 1)' })
  const icon = document.createElement('span')
  icon.setAttribute('aria-hidden', 'true')
  icon.innerHTML = '<svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor"><path d="M21.7 2.3 2.6 9.5l7 2.9Zm0 0-10.1 12.1 2.9 7Z"/></svg>'
  const rect = host.getBoundingClientRect()
  Object.assign(icon.style, {
    position: 'fixed', left: `${rect.left + rect.width / 2 - 8}px`, top: `${rect.top + rect.height / 2 - 8}px`,
    pointerEvents: 'none', zIndex: '3000', color: 'var(--el-color-primary, #409eff)',
  })
  document.body.append(icon)
  const anim = icon.animate(planeFlightKeyframes(24), { duration: PLANE_FLIGHT_MS, easing: PLANE_EASE_FLIGHT, fill: 'both' })
  anim.onfinish = anim.oncancel = () => icon.remove()
}
const transferId=ref(null), handoff=ref({orderIds:[],note:''}), handoffError=ref(false)
let contextRequest=0, refreshRequest=0
const isStaffChat = s => s?.status==='ACTIVE' && Number(s.id2)>=3000000000 && Number(s.id2)<4000000000 && Number(s.id1)<3000000000
function clearSelection() {
  const id=currentSession.value?.id
  if(id!=null) drafts.delete(String(id))
  chat.select(null); chatStore.currentSessionId=null; mobileChatOpen.value=false
  inputText.value=''; transferId.value=null; handoff.value={orderIds:[],note:''}; handoffError.value=false
  orderDialogVisible.value=false; complaintVisible.value=false; productDialogVisible.value=false; productPickerVisible.value=false
}
// 交接上下文只应用到当前选中的工作人员会话；后端拒绝、找不到或状态冲突时撤销选择。
async function loadContext() {
  const s=currentSession.value, t=chat.ticket(), serial=++contextRequest
  if (!isStaffChat(s)) return
  handoffError.value=false
  try {
    const {data}=await handoffContext(s.id)
    if (serial===contextRequest && chat.current(t)) handoff.value=data
  } catch (e) {
    if (serial!==contextRequest || !chat.current(t)) return
    handoff.value={orderIds:[],note:''}
    if ([403,404,409].includes(e.code || e.response?.status)) clearSelection()
    else handoffError.value=true
  }
}
async function transferDone(id) {
  transferId.value=null
  if (String(id)===String(currentSession.value?.id)) clearSelection()
  ElMessage.success('会话已转接'); await fetchSessions()
}
async function refreshHandoffs() {
  const serial=++refreshRequest
  const previous=new Set(sessions.value.map(s=>String(s.id)))
  await Promise.all([fetchSessions(),loadContext()])
  if (serial!==refreshRequest || sessionsError.value) return
  const received=sessions.value.find(s=>Number(s.transferVersion)>0 && !previous.has(String(s.id)))
  if (received && !currentSession.value) await selectSession(received)
  else if (received) ElMessage.info('已接手转接会话，可在会话列表查看')
}
watch(()=>chatStore.badgeSignal,refreshHandoffs)
watch(()=>chatStore.connected,connected=>{ if(connected) refreshHandoffs() })

watch([isCompact, mobileChatOpen], () => {
  chatStore.currentSessionId = currentSession.value && (!isCompact.value || mobileChatOpen.value) ? currentSession.value.id : null
  scrollToBottom()
})

function scrollToBottom() { nextTick(()=>messageStream.value?.scrollToEnd()) }
async function selectSession(s) {
  const previous = currentSession.value?.id
  if(previous!=null && String(previous)!==String(s.id)){
    if(inputText.value)drafts.set(String(previous),inputText.value)
    else drafts.delete(String(previous))
    inputText.value=drafts.get(String(s.id))||''
    drafts.delete(String(s.id))
    productPickerVisible.value=false;showQuickReply.value=false
    orderDialogVisible.value=false;productDialogVisible.value=false;complaintVisible.value=false
  }
  transferId.value=null; handoff.value={orderIds:[],note:''}; handoffError.value=false
  chat.select(s)
  void loadContext()
  mobileChatOpen.value=true
  chatStore.currentSessionId=s.id
  await chat.load()
}

const fileInput = ref(null)
const productPickerVisible = ref(false)
const pickerProducts = ref([])
const pickerKeyword = ref('')
const pickerLoading = ref(false)
const filteredPickerProducts = computed(() => {
  const kw = pickerKeyword.value.trim().toLowerCase()
  if (!kw) return pickerProducts.value
  return pickerProducts.value.filter(p => (p.name || '').toLowerCase().includes(kw))
})

async function sendText() {
  if (!inputText.value.trim() || !currentSession.value) return
  sending.value = true
  try {
    if (sendViaWs('TEXT', inputText.value.trim())) {
      launchAdminPlane()
      inputText.value = ''
    }
  } finally {
    sending.value = false
  }
}

function handleComposerEnter(event) {
  if (event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  sendText()
}

function pickImage() {
  fileInput.value?.click()
}
async function onFileChange(e) {
  const file = e.target.files?.[0]
  if (!file) return
  const target=chat.ticket(), input=e.target
  try {
    const res = await uploadFile(file)
    const url = res.data
    if (url) sendViaWs('IMAGE', url, target)
  } catch {
    ElMessage.error('图片上传失败')
  } finally {
    input.value = ''
  }
}
async function openProductPicker() {
  productPickerVisible.value = true
  pickerKeyword.value = ''
  pickerLoading.value = true
  try {
    const res = await getProductList({ pageNum: 1, pageSize: 50, status: 1 })
    pickerProducts.value = res.data?.records || res.data || []
  } catch { pickerProducts.value = [] }
  finally { pickerLoading.value = false }
}
function doSendProduct(p) {
  productPickerVisible.value = false
  sendViaWs('PRODUCT', JSON.stringify({ id: p.id, name: p.name, price: p.price, coverImage: p.coverImage || p.image }))
}

// ===== 快捷回复 =====
const showQuickReply = ref(false)
const quickReplies = ref([])

async function toggleQuickReply() {
  showQuickReply.value = !showQuickReply.value
  if (showQuickReply.value && quickReplies.value.length === 0) {
    try {
      const res = await getActiveQuickReplies()
      quickReplies.value = res.data || []
    } catch { quickReplies.value = [] }
  }
}

function useQuickReply(qr) {
  inputText.value = qr.content
  showQuickReply.value = false
}

// ===== 商品详情弹窗 =====
const productDialogVisible = ref(false)
const productDetail = ref(null)
const productDetailLoading = ref(false)

// 计算商品所有图片（封面 + images JSON数组）
const productAllImages = computed(() => {
  if (!productDetail.value) return []
  const imgs = []
  if (productDetail.value.coverImage) imgs.push(productDetail.value.coverImage)
  if (productDetail.value.images) {
    try {
      const parsed = JSON.parse(productDetail.value.images)
      if (Array.isArray(parsed)) {
        parsed.forEach(u => { if (u && !imgs.includes(u)) imgs.push(u) })
      }
    } catch {
      // images 可能是逗号分隔字符串
      productDetail.value.images.split(',').forEach(u => {
        const trimmed = u.trim()
        if (trimmed && !imgs.includes(trimmed)) imgs.push(trimmed)
      })
    }
  }
  return imgs
})

async function showProductDetail(data) {
  if (!data?.id) return
  productDialogVisible.value = true
  productDetailLoading.value = true
  productDetail.value = null
  try {
    const res = await getProductDetail(data.id)
    productDetail.value = res.data
  } catch {
    productDetail.value = data
  } finally {
    productDetailLoading.value = false
  }
}

// ===== 订单详情弹窗 =====
const orderDialogVisible = ref(false)
const orderDetail = ref(null)
const orderDetailLoading = ref(false)
const orderProgressList = ref([])
const orderConfirmLoading = ref(false)

// 修改打手弹窗
const assignDialogVisible = ref(false)
const assignPlayerLoading = ref(false)
const assignPlayers = ref([])
const assignKeyword = ref('')

async function loadAssignPlayers() {
  if (!orderDetail.value) return
  assignPlayerLoading.value = true
  try {
    const fn = isAdmin ? adminPlayerList : csPlayerList
    const res = await fn({ pageNum: 1, pageSize: 20, keyword: assignKeyword.value, status: 'ACTIVE' })
    assignPlayers.value = res.data?.records || []
  } finally {
    assignPlayerLoading.value = false
  }
}

function openAssignFromOrderDetail() {
  if (!orderDetail.value) return
  assignKeyword.value = ''
  assignPlayers.value = []
  assignDialogVisible.value = true
  loadAssignPlayers()
}

async function handleAssignPlayer(player) {
  if (!orderDetail.value || !player?.id) return
  await orderAssignByRole(orderDetail.value.id, player.id, isAdmin)
  ElMessage.success('修改打手成功')
  assignDialogVisible.value = false
  // 重新加载订单详情
  await showOrderDetail({ id: orderDetail.value.id })
}

async function showOrderDetail(data) {
  if (!data?.id) return
  orderDialogVisible.value = true
  orderDetailLoading.value = true
  orderDetail.value = null
  orderProgressList.value = []
  const t=chat.ticket()
  try {
    // admin 用 admin 接口，cs 用 cs 接口（避免 403）
    const detailFn = isAdmin ? adminOrderDetail : csOrderDetail
    const [detailRes, progressRes] = await Promise.all([
      detailFn(data.id),
      csOrderProgress(data.id)
    ])
    if (!chat.current(t)) return
    orderDetail.value = detailRes.data
    orderProgressList.value = progressRes.data || []
  } catch {
    if (chat.current(t)) { orderDialogVisible.value=false; ElMessage.error('无法读取此订单，请刷新会话') }
  } finally {
    if (chat.current(t)) orderDetailLoading.value = false
  }
}

async function handleOrderConfirm() {
  if (!orderDetail.value?.id) return
  await ElMessageBox.confirm('确定手动结单？订单将变为已确认状态。', '结单确认', { type: 'warning' })
  orderConfirmLoading.value = true
  try {
    const fn = isAdmin ? adminOrderConfirm : csOrderConfirm
    await fn(orderDetail.value.id)
    ElMessage.success('结单成功')
    await showOrderDetail({ id: orderDetail.value.id })
  } finally {
    orderConfirmLoading.value = false
  }
}

// ===== 投诉工单创建 =====
const complaintVisible = ref(false)
const complaintSubmitting = ref(false)
const complaintFormRef = ref(null)
const complaintOrdersLoading = ref(false)
const complaintOrders = ref([])
const complaintForm = reactive({
  userId: null, orderId: null, type: '', content: '',
  _userName: '', _userAvatar: ''
})
const complaintRules = {
  orderId: [{ required: true, message: '请选择关联订单', trigger: 'change' }],
  type: [{ required: true, message: '请选择投诉类型', trigger: 'change' }],
  content: [{ required: true, message: '请输入投诉内容', trigger: 'blur' }]
}

function resetComplaintForm() {
  Object.assign(complaintForm, { userId: null, orderId: null, type: '', content: '', _userName: '', _userAvatar: '' })
  complaintOrders.value = []
}

async function loadUserOrders(userId) {
  complaintOrdersLoading.value = true
  try {
    const res = await csOrderList({ userId, pageNum: 1, pageSize: 50 })
    complaintOrders.value = (res.data?.records || []).filter(o =>
      ['IN_PROGRESS', 'COMPLETED', 'CONFIRMED', 'REVIEWED', 'DISPUTED', 'ARBITRATED'].includes(o.status)
    )
  } catch { complaintOrders.value = [] }
  finally { complaintOrdersLoading.value = false }
}

function onComplaintOrderChange(orderId) {
  const order = complaintOrders.value.find(o => o.id === orderId)
  if (order) complaintForm._orderInfo = order
}

/** 从聊天工具栏打开，自动填充用户信息，拉取用户订单列表 */
async function openComplaintFromChat() {
  if (!currentSession.value) return
  resetComplaintForm()
  const s = currentSession.value
  complaintForm.userId = s.targetId
  complaintForm._userName = s.targetName
  complaintForm._userAvatar = s.avatar
  complaintVisible.value = true
  if (s.targetId) await loadUserOrders(s.targetId)
}

/** 从订单卡片消息打开，自动填充用户+订单 */
async function openComplaintFromOrder(orderData) {
  if (!currentSession.value) return
  resetComplaintForm()
  const s = currentSession.value
  complaintForm.userId = s.targetId
  complaintForm._userName = s.targetName
  complaintForm._userAvatar = s.avatar
  complaintVisible.value = true
  if (s.targetId) await loadUserOrders(s.targetId)
  // 自动选中该订单
  if (orderData?.id) {
    complaintForm.orderId = orderData.id
    onComplaintOrderChange(orderData.id)
  }
}

/** 从订单详情弹窗打开 */
async function openComplaintFromOrderDetail() {
  if (!orderDetail.value) return
  const od = orderDetail.value
  resetComplaintForm()
  complaintForm.userId = od.userId
  complaintForm._userName = od.userNickname || ('ID: ' + od.userId)
  complaintForm._userAvatar = od.userAvatar || ''
  complaintVisible.value = true
  orderDialogVisible.value = false
  if (od.userId) await loadUserOrders(od.userId)
  complaintForm.orderId = od.id
  onComplaintOrderChange(od.id)
}

async function submitComplaint() {
  const valid = await complaintFormRef.value?.validate().catch(() => false)
  if (!valid) return
  complaintSubmitting.value = true
  try {
    await csComplaintCreate({
      userId: complaintForm.userId,
      orderId: complaintForm.orderId,
      type: complaintForm.type,
      content: complaintForm.content
    })
    ElMessage.success('投诉工单已创建')
    complaintVisible.value = false
  } catch (e) {
    ElMessage.error(e?.response?.data?.msg || e?.msg || '创建失败')
  } finally {
    complaintSubmitting.value = false
  }
}

onMounted(fetchSessions)
watch(() => route.query.sessionId, async id => {
  if (typeof id !== 'string' || !/^\d{1,19}$/.test(id)) return
  try {
    const { data } = await request.get('/common/chat/session/' + id, { silent: true })
    if (route.query.sessionId === id && data) await selectSession(data)
  } catch { /* The inbox remains available if this session is no longer accessible. */ }
}, { immediate: true })
</script>

<style scoped>
.chat-service {
  display: flex;
  height: calc(var(--app-viewport-height) - 130px);
  min-height: 180px;
  background: #fff;
  border-radius: 4px;
  overflow: hidden;
  border: 1px solid #e6e7e9;
}

/* 右侧聊天区 */
.chat-panel {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
}
.chat-header {
  padding: 12px 20px;
  border-bottom: 1px solid #e6e7e9;
  display: flex;
  align-items: center;
  gap: 12px;
  font-weight: 500;
}
.handoff-context { display:flex; align-items:center; flex-wrap:wrap; gap:8px; padding:4px 16px; max-height:20%; overflow:auto; overflow-wrap:anywhere }
.chat-header { flex-wrap:wrap }
@media (max-width:768px) { .chat-header .el-button { min-height:44px } }
.close-session-button { margin-left: auto; }
.selected-info { display: flex; align-items: center; gap: 8px; }

/* 快捷回复栏 */
.quick-reply-bar {
  border-top: 1px solid #e6e7e9;
  background: #fafafa;
  max-height: 160px;
  display: flex;
  flex-direction: column;
}
.qr-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 16px;
  font-size: 13px;
  font-weight: 500;
  color: #555b63;
  border-bottom: 1px solid #eee;
}
.qr-list {
  flex: 1;
  overflow-y: auto;
  padding: 8px 12px;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.qr-item {
  padding: 4px 12px;
  background: #fff;
  border: 1px solid #e1e3e6;
  border-radius: 4px;
  font-size: 13px;
  cursor: pointer;
  color: #555b63;
  white-space: nowrap;
  transition: all 0.2s;
}
.qr-item:hover { border-color: #17191c; color: #17191c; background: #f3f4f5; }
.qr-empty { font-size: 12px; color: #b9bdc4; padding: 8px; }

/* 输入区 */
.chat-input {
  padding: 12px 20px;
  border-top: 1px solid #e6e7e9;
  display: flex;
  gap: 12px;
  align-items: center;
}
.chat-input .el-input { flex: 1; }
.chat-tools { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.chat-compose { flex: 1; display: flex; align-items: center; gap: 12px; min-width: 0; }
.chat-compose .el-input { min-width: 0; }
.chat-compose > .el-button { flex-shrink: 0; }
.chat-input .el-button + .el-button { margin-left: 0; }
.chat-header, .chat-input { flex-shrink: 0; }

/* 商品弹窗完整版 */
.product-full {}
.product-gallery { margin-bottom: 16px; background: #fafafa; border-radius: 8px; overflow: hidden; }
.no-image { height: 120px; display: flex; align-items: center; justify-content: center; color: #b9bdc4; font-size: 14px; }
.product-main { margin-bottom: 12px; }
.product-title { font-size: 17px; font-weight: 600; color: #17191c; line-height: 1.4; }
.product-price-row { display: flex; align-items: center; gap: 10px; margin-top: 8px; }
.price-val { font-size: 22px; color: #996b30; font-weight: bold; }
.product-desc-table { margin-top: 4px; }
.product-description { white-space: pre-wrap; line-height: 1.6; color: #555b63; max-height: 160px; overflow-y: auto; }

.empty-chat { flex: 1; display: flex; align-items: center; justify-content: center; }
/* 商品选择弹窗 */
.picker-search { margin-bottom: 16px; }
.picker-grid {
  max-height: 440px;
  overflow-y: auto;
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 12px;
  padding: 2px;
}
.picker-card {
  border: 1px solid #e6e7e9;
  border-radius: 8px;
  overflow: hidden;
  cursor: pointer;
  transition: all 0.25s;
  background: #fff;
}
.picker-card:hover {
  border-color: #17191c;
  box-shadow: 0 4px 12px rgba(23, 25, 28, 0.15);
  transform: translateY(-2px);
}
.picker-card-cover {
  width: 100%;
  height: 140px;
  background: #f5f6f7;
  overflow: hidden;
}
.picker-card-noimg {
  width: 100%; height: 100%;
  display: flex; align-items: center; justify-content: center;
  color: #b9bdc4; font-size: 13px;
}
.picker-card-body {
  padding: 10px 12px;
}
.picker-card-name {
  font-size: 14px;
  font-weight: 500;
  color: #17191c;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  line-height: 1.4;
}
.picker-card-bottom {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8px;
}
.picker-card-price {
  font-size: 16px;
  font-weight: bold;
  color: #996b30;
}
.picker-empty {
  grid-column: 1 / -1;
  padding: 20px 0;
}
@media (max-width: 1024px) {
  .chat-service { height: 100%; }
  .chat-header { padding: 8px; gap: 8px; flex-wrap: wrap; max-height: 30%; overflow-y: auto; }
  .chat-title { min-width: 0; overflow-wrap: anywhere; word-break: break-word; flex: 1; }
  .order-link { font-size: 12px; overflow-wrap: anywhere; }
  .selected-info, .product-price-row { flex-wrap: wrap; }
  .chat-input { flex-direction: column; align-items: stretch; padding: 8px; gap: 6px; }
  .chat-tools { gap: 6px; }
  .chat-tools .el-button { min-height: 32px; padding: 5px 8px; }
  .chat-compose { width: 100%; flex: none; gap: 8px; }
  .chat-compose :deep(.el-input__wrapper) { min-height: 38px; }
  .quick-reply-bar { min-height: 0; max-height: 25%; flex-shrink: 0; }
  .qr-header { padding: 4px 10px; flex-shrink: 0; }
  .qr-list { min-height: 0; padding: 6px 10px; }
  .qr-item { max-width: 100%; white-space: normal; word-break: break-word; }
  .picker-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); max-height: none; }
  .picker-card-cover { height: 110px; }
  .picker-card-name { white-space: normal; overflow-wrap: anywhere; }
  .picker-card-bottom { flex-wrap: wrap; gap: 6px; }
}
@media (max-width: 360px) {
  .picker-grid { grid-template-columns: minmax(0, 1fr); }
}
.chat-service.h5-conversation {
  flex-direction:column; min-height:240px; height:calc(var(--app-viewport-height) - 156px - var(--app-safe-top) - var(--app-safe-bottom));
  background:var(--h5-surface); border:0; border-radius:var(--h5-radius); color:var(--h5-text);
}
.h5-conversation > :deep(.session-panel) { flex:1; }
.h5-conversation .chat-header { padding:6px 12px; gap:6px; border-color:var(--h5-border); max-height:34%; overflow:auto; }
.h5-conversation .chat-title { flex:1; min-width:0; font-size:16px; font-weight:700; overflow-wrap:anywhere; }
.h5-conversation .chat-header .el-button,.h5-conversation .chat-back { min-width:44px; min-height:44px; margin:0; }
.chat-back { display:grid; place-items:center; padding:0; color:var(--h5-text); border:0; background:transparent; cursor:pointer; }
.h5-conversation :deep(.chat-messages) { padding:12px; background:var(--h5-soft); }
.h5-conversation :deep(.msg-bubble) { max-width:90%; padding:10px 13px; border-radius:14px 14px 14px 4px; background:var(--h5-surface); color:var(--h5-text); box-shadow:none; white-space:pre-wrap; overflow-wrap:anywhere; }
.h5-conversation :deep(.msg-bubble.self) { border-radius:14px 14px 4px 14px; background:var(--h5-hero); color:var(--h5-hero-text); }
.h5-conversation :deep(.msg-time) { color:var(--h5-muted); font-size:12px; }
.h5-conversation .chat-input { flex-direction:column; align-items:stretch; padding:6px 10px 10px; gap:4px; border-color:var(--h5-border); background:var(--h5-surface); }
.h5-conversation .chat-tools { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:2px; }
.h5-conversation .chat-tools .el-button { min-height:44px; padding:0 2px; border:0; color:var(--h5-text); background:transparent; font-size:13px; }
.h5-conversation .chat-tools svg { margin-right:4px; }
.h5-conversation .chat-compose { width:100%; flex:none; }
.h5-conversation .chat-compose :deep(.el-input__wrapper),.h5-conversation .chat-compose .el-button { min-height:44px; }
.h5-conversation .chat-compose :deep(.el-input__wrapper) { background:var(--h5-soft); box-shadow:none; border-radius:10px; }
html[data-keyboard-open] .h5-conversation { height:calc(var(--app-viewport-height) - 84px - var(--app-safe-top)); }
</style>
