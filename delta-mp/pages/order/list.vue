<template>
  <view class="order-list-page">
    <scroll-view scroll-x class="order-filter-scroll" :show-scrollbar="false">
      <view class="order-filter-bar">
        <view
          v-for="tab in tabs"
          :key="tab.key"
          class="order-filter"
          :class="{ active: activeTab === tab.key }"
          @click="selectTab(tab.key)"
        >{{ tab.label }}</view>
      </view>
    </scroll-view>
    <scroll-view data-delta-content="page" scroll-y class="list" :show-scrollbar="false" @scrolltolower="loadMore">
      <OrderCard v-for="o in visibleOrders" :key="o.id" :order="o" :owner-actions="canUseOwnerActions(o)" />
      <LoadFeedback v-if="loading" :phase="!orders.length ? 'initial' : pageNum > 1 ? 'more' : 'refresh'" />
      <PageState v-if="error && !loading" :error="error" @retry="loadData" />
      <EmptyState v-if="!error && !loading && visibleOrders.length === 0" :text="emptyLabel" />
      <view class="order-list-bottom-space" />
    </scroll-view>
  </view>
</template>

<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import PageState from '@/components/PageState.vue'
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import OrderCard from '@/components/OrderCard.vue'
import EmptyState from '@/components/EmptyState.vue'
import { getOrderList } from '@/api/order'
import { useUserStore } from '@/store/user'

const userStore = useUserStore()
const orders = ref([])
const pageNum = ref(1)
const loading = ref(false)
const finished = ref(false)
const error = ref('')
const activeTab = ref('all')

const tabs = [
  { key: 'all', label: '全部' },
  { key: 'pending', label: '待支付' },
  { key: 'active', label: '进行中' },
  { key: 'completed', label: '已完成' },
  { key: 'aftersale', label: '售后' },
  { key: 'cancelled', label: '已取消' }
]
const statusGroups = {
  pending: ['PENDING_PAYMENT'],
  active: ['PAID', 'ASSIGNED', 'ACCEPTED', 'WAITING_TEAMMATE', 'IN_PROGRESS'],
  completed: ['COMPLETED', 'CONFIRMED', 'REVIEWED'],
  aftersale: ['DISPUTED', 'ARBITRATED', 'REFUNDING', 'REFUNDED'],
  cancelled: ['CANCELLED']
}
const visibleOrders = computed(() => {
  if (activeTab.value === 'all') return orders.value
  const allowed = statusGroups[activeTab.value] || []
  return orders.value.filter(order => allowed.includes(order.status))
})
const emptyLabel = computed(() => {
  const labels = { pending: '暂无待支付订单', active: '暂无进行中订单', completed: '暂无已完成订单', aftersale: '暂无售后订单', cancelled: '暂无已取消订单' }
  return labels[activeTab.value] || '暂无订单'
})

onLoad(options => {
  if (tabs.some(tab => tab.key === options.tab)) activeTab.value = options.tab
})
onShow(() => {
  userStore.syncSessionFromStorage?.()
  if (!userStore.isLoggedIn && !userStore.isGuest) {
    uni.redirectTo({ url: '/pages/login/index?redirect=' + encodeURIComponent('/pages/order/list') })
    return
  }
  refresh()
})

function refresh() { pageNum.value = 1; finished.value = false; loadData() }
function canUseOwnerActions(order) {
  return userStore.isLoggedIn && String(order.userId || '') === String(userStore.userInfo?.id || '')
}
async function loadData() {
  loading.value = true
  error.value = ''
  try {
    const res = await getOrderList({ pageNum: pageNum.value, pageSize: 50 }, { loading: false })
    const list = res.data?.records || []
    if (list.length < 50) finished.value = true
    orders.value = pageNum.value === 1 ? list : [...orders.value, ...list]
  } catch (e) {
    error.value = e?.msg || e?.message || '订单暂时无法加载'
  } finally { loading.value = false }
}
function loadMore() { if (!loading.value && !finished.value) { pageNum.value++; loadData() } }
function selectTab(key) {
  activeTab.value = key
  if (!orders.value.length && !loading.value) refresh()
}
</script>

<style lang="scss" scoped>
.order-list-page {
  background: var(--store-bg);
  height: var(--app-page-height, 100vh);
  position: relative;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.order-filter-scroll { flex: 0 0 auto; white-space: nowrap; }
.order-filter-bar {
  display: inline-flex;
  gap: 12rpx;
  padding: 16rpx var(--store-gutter, 36rpx) 16rpx;
}
.order-filter {
  flex-shrink: 0;
  height: 62rpx;
  line-height: 62rpx;
  padding: 0 26rpx;
  border-radius: 999rpx;
  background: var(--store-surface);
  color: var(--store-regular);
  font-size: 24rpx;
  font-weight: 500;
  &.active {
    background: var(--store-primary);
    color: var(--store-onprimary);
    font-weight: 650;
  }
}
.list {
  flex: 1;
  height: 0;
  min-height: 0;
  padding: 8rpx var(--store-gutter, 36rpx) 24rpx;
  box-sizing: border-box;
}
.order-list-bottom-space { height: calc(40rpx + var(--app-safe-bottom, env(safe-area-inset-bottom))); }
</style>
