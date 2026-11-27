<template>
  <view class="homepage">
    <scroll-view scroll-y class="player-detail" @scrolltolower="activeTab==='reviews' && loadReviews()">
      <LoadFeedback v-if="loading && player" phase="refresh" />
      <LoadFeedback v-if="loading && !player" />
      <view v-else-if="!player" class="hint" @click="loadPlayer">{{ errorMessage || '打手暂未开放展示' }}，点击重试</view>
      <template v-else>
        <view class="cover"><AppImage class="cover-main" :width="1080" eager :src="player.coverImage || player.avatar || '/static/images/delta-default-avatar.png'" mode="aspectFill"/><view class="cover-shade"/><text class="cover-label">{{ player.levelName || `Lv.${player.level||1}` }} · 打手主页</text></view>
        <view class="profile-card">
          <view class="profile-row"><view class="profile-info"><text class="name">{{ player.nickname || '打手' }}</text><view class="badges"><text class="level">{{ player.levelName || `Lv.${player.level||1}` }}</text><text class="online" :class="{available:player.isOnline===1}">● {{ player.isOnline===1?'在线接单':'暂时离线' }}</text><text class="follow-button" :class="{active:player.following}" @click.stop="toggleFollow">{{ player.following ? '已关注' : '+ 关注' }}</text><text v-if="Number(player.followerCount)>0" class="follower-count">{{ player.followerCount }} 人关注</text></view></view><AppImage :width="160" class="avatar" data-shared-target="player-avatar" :src="player.avatar || '/static/images/delta-default-avatar.png'" mode="aspectFill"/></view>
          <view class="voice-wrap"><VoicePlayer :src="player.voiceUrl" :duration="player.voiceDuration || 0"/><text v-if="!player.voiceUrl" class="muted">TA还没有留下语音</text></view>
          <text class="intro-title">个人简介</text><text class="introduction">{{ player.introduction || '这位打手暂未填写个人简介' }}</text>
          <view v-if="skillList.length || player.gameLevel" class="skills">
            <text v-if="player.gameLevel">{{ player.gameLevel }}</text>
            <text v-for="skill in skillList" :key="skill">{{ skill }}</text>
          </view>
          <view class="stats"><view><text class="stat-value">{{ Number(player.avgRating||0).toFixed(1) }}</text><text>服务评分</text></view><view><text class="stat-value">{{ player.orderCount||0 }}</text><text>累计接单</text></view><view><text class="stat-value">{{ Number(player.completeRate||0).toFixed(0) }}%</text><text>完成率</text></view></view>
          <view class="service-note">
            <text class="service-note-title">接单说明</text>
            <text class="service-note-text">{{ serviceList.length ? '擅长服务：' + serviceList.join(' · ') : '下单前请确认游戏区服、上号时间与服务时长；指定 TA 后可在订单内沟通细节。' }}</text>
          </view>
        </view>
        <view class="profile-tabs"><text :class="{active:activeTab==='story'}" @click="activeTab='story'">TA的故事</text><text :class="{active:activeTab==='album'}" @click="activeTab='album'">TA的相册</text><text :class="{active:activeTab==='reviews'}" @click="activeTab='reviews'">用户评价</text></view>
        <view v-if="activeTab==='story'" class="section-card"><text class="section-title">TA的故事</text><text v-if="player.story" class="story-text">{{ player.story }}</text><view v-else class="empty-content">TA的故事，等你来了解</view></view>
        <view v-if="activeTab==='album'" class="section-card"><view class="section-header"><text class="section-title">TA的相册</text><text class="muted">{{ album.length }} 张</text></view><view v-if="album.length" class="album-grid"><AppImage v-for="(img,index) in album" :key="index" :src="img" mode="aspectFill" @click="previewAlbum(index)"/></view><view v-else class="empty-content">TA还没有上传相片</view></view>
        <view v-if="activeTab==='reviews'" class="section-card reviews-section">
          <view class="section-header"><text class="section-title">用户评价（{{ reviewTotal }}）</text><text class="review-action" @click="writeReview">写评价</text></view>
          <text class="review-tip">完成该打手的订单后可评价，每个订单限一次</text>
        <view v-for="review in reviews" :key="review.id" class="review-item">
          <view class="review-top"><AppImage :width="160" class="review-avatar" :src="review.userAvatar || '/static/images/delta-default-avatar.png'" mode="aspectFill" /><view class="review-user"><text>{{ review.userNickname || '匿名用户' }}</text><text class="time">{{ formatTime(review.createdAt) }}</text></view><StarRating :model-value="review.rating" readonly :size="24" /></view>
          <text class="review-content">{{ review.content }}</text>
          <view v-if="review.images" class="review-images"><AppImage v-for="(image, index) in review.images.split(',')" :key="index" :src="image" mode="aspectFill" @click="previewImages(review.images, index)" /></view>
          <text v-if="review.productName" class="product-name">{{ review.productName }}</text>
        </view>
        <LoadFeedback v-if="reviewLoading" :phase="reviews.length ? 'more' : 'initial'" />
        <view v-else-if="reviewError" class="hint" @click="loadReviews">评价加载失败，点击重试</view>
        <view v-else-if="!reviews.length" class="hint">暂无评价</view>
        <view v-else-if="reviewFinished" class="hint">没有更多评价了</view>
        </view>
        <view class="page-bottom"/>
      </template>
    </scroll-view>
    <view v-if="player" class="profile-actions"><view v-if="rewardOrders.length" class="action-button secondary" @click="rewardPlayer">打赏</view><view class="action-button secondary" @click="privateChat">{{ chatting?'连接中...':'私聊' }}</view><view v-if="siteStore.orderPurchaseEnabled" class="action-button primary" :class="{unavailable:!player.canOrder}" @click="placeOrder">点单<text> {{ player.canOrder?'指定TA服务':'暂不可接单' }}</text></view><view v-else-if="siteStore.orderContactPurchaseEnabled" class="action-button primary" @click="contactForPurchase">联系客服购买</view></view>
  </view>
</template>
<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import AppImage from '@/components/AppImage.vue'
import { ref, computed } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import StarRating from '@/components/StarRating.vue'
import VoicePlayer from '@/components/VoicePlayer.vue'
import { getPublicPlayer, getPublicPlayerReviews, getPlayerReviewableOrders, createPlayerChat } from '@/api/player'
import { followPlayer, unfollowPlayer } from '@/api/user'
import { useUserStore } from '@/store/user'
import { getRewardableOrders } from '@/api/reward'
import { useSiteStore } from '@/store/site'
import { openCustomerService } from '@/utils/customer-service'
const siteStore = useSiteStore()
const rewardOrders=ref([])
async function loadRewardOrders(){rewardOrders.value=[];if(!useUserStore().isLoggedIn)return;try{rewardOrders.value=(await getRewardableOrders(playerId.value)).data||[]}catch(_){}}
function rewardPlayer(){const open=o=>uni.navigateTo({url:`/pages/order/detail?id=${o.id}&reward=1`});if(rewardOrders.value.length===1)return open(rewardOrders.value[0]);uni.showActionSheet({itemList:rewardOrders.value.slice(0,6).map(o=>`${o.productName} · ${o.orderNo}`),success:r=>open(rewardOrders.value[r.tapIndex])})}
const activeTab = ref('story'), chatting = ref(false)
const followBusy = ref(false)
function asList(value) {
  if (Array.isArray(value)) return value.filter(Boolean)
  if (!value) return []
  try {
    const parsed = JSON.parse(value)
    if (Array.isArray(parsed)) return parsed.filter(Boolean)
  } catch (_) {}
  return String(value).split(/[,，、|]/).map(item => item.trim()).filter(Boolean)
}
const album = computed(() => asList(player.value?.albumImages))
const skillList = computed(() => asList(player.value?.skillTags))
const serviceList = computed(() => asList(player.value?.serviceTypes))
const playerId = ref(null), player = ref(null), loading = ref(true), errorMessage = ref('')
const reviews = ref([]), reviewTotal = ref(0), reviewLoading = ref(false), reviewFinished = ref(false), reviewError = ref(false)
let reviewPage = 1, choosingOrder = false, reviewGeneration = 0, closedRedirect = false
onLoad(options => { playerId.value = Number(options.id) || null })
onShow(async () => {
  await siteStore.fetchSiteConfig()
  if (!siteStore.playerDirectoryEnabled) {
    if (!closedRedirect) {
      closedRedirect = true
      uni.showToast({ title: '打手页面暂未开放', icon: 'none' })
      setTimeout(() => uni.switchTab({ url: '/pages/index/index' }), 500)
    }
    return
  }
  closedRedirect = false
  loadRewardOrders(); loadPlayer(); reviewGeneration++; reviews.value = []; reviewPage = 1; reviewFinished.value = false; reviewLoading.value = false; loadReviews()
})
async function loadPlayer() {
  loading.value = true
  try { player.value = (await getPublicPlayer(playerId.value)).data; errorMessage.value = '' }
  catch (e) { player.value = null; errorMessage.value = e?.msg || '加载失败' }
  finally { loading.value = false }
}
async function toggleFollow() {
  if (!useUserStore().checkLogin() || followBusy.value || !player.value) return
  followBusy.value = true
  try {
    const response = player.value.following ? await unfollowPlayer(player.value.id) : await followPlayer(player.value.id)
    player.value.following = Boolean(response.data?.following)
    if (response.data?.followerCount != null) player.value.followerCount = response.data.followerCount
    uni.showToast({ title: player.value.following ? '已关注' : '已取消关注', icon: 'none' })
  } finally { followBusy.value = false }
}
async function loadReviews() {
  if (!playerId.value || reviewLoading.value || reviewFinished.value) return
  reviewLoading.value = true; reviewError.value = false
  const generation = reviewGeneration
  try {
    const { data } = await getPublicPlayerReviews(playerId.value, { pageNum: reviewPage, pageSize: 10 })
    if (generation !== reviewGeneration) return
    const records = data?.records || []
    reviews.value.push(...records); reviewTotal.value = Number(data?.total || 0)
    reviewFinished.value = records.length < 10 || reviews.value.length >= reviewTotal.value
    reviewPage++
  } catch (_) { if (generation === reviewGeneration) reviewError.value = true }
  finally { if (generation === reviewGeneration) reviewLoading.value = false }
}
async function writeReview() {
  if (!useUserStore().checkLogin() || choosingOrder) return
  choosingOrder = true
  try {
    const orders = (await getPlayerReviewableOrders(playerId.value)).data || []
    if (!orders.length) return uni.showToast({ title: '暂无已完成且未评价的该打手订单', icon: 'none' })
    const open = order => uni.navigateTo({ url: `/pages/review/create?orderId=${order.id}` })
    if (orders.length === 1) return open(orders[0])
    uni.showActionSheet({ itemList: orders.slice(0,6).map(o => `${o.productName} · ${o.orderNo}`), success: result => open(orders[result.tapIndex]) })
  } finally { choosingOrder = false }
}
async function privateChat() {
  if (!useUserStore().checkLogin() || chatting.value) return
  chatting.value = true
  try { const { data } = await createPlayerChat(playerId.value); uni.navigateTo({url:`/pages/chat/room?sessionId=${data.id}&name=${encodeURIComponent(player.value.nickname || '打手')}`}) }
  catch(e) { uni.showToast({title:e?.msg || '暂时无法发起私聊',icon:'none'}) }
  finally { chatting.value = false }
}
function placeOrder() {
  if (!siteStore.orderPurchaseEnabled) return uni.showToast({title:'购买功能已暂停',icon:'none'})
  if (!player.value.canOrder) return uni.showToast({title:player.value.orderUnavailableReason || '暂不可接单',icon:'none'})
  uni.navigateTo({url:`/pages/product/list?playerId=${playerId.value}`})
}
async function contactForPurchase() {
  try { await openCustomerService() }
  catch (e) { uni.showToast({ title: e?.msg || '连接客服失败', icon: 'none' }) }
}
function previewAlbum(index) { uni.previewImage({urls:album.value,current:index}) }
function formatTime(time) { return String(time || '').replace('T',' ').slice(0,16) }
function previewImages(images,index) { uni.previewImage({ urls: images.split(','), current: index }) }
</script>
<style lang="scss" scoped>
.homepage { height: var(--app-page-height, 100vh); background: var(--store-bg); }
.player-detail { height: 100%; box-sizing: border-box; }
.cover {
  height: 375rpx;
  position: relative;
  overflow: hidden;
  background: #171719;
  :deep(.app-image), .cover-main { height: 100%; width: 100%; display: block; position: relative; z-index: 1; }
  .cover-shade { position: absolute; inset: 0; z-index: 2; pointer-events: none; background: linear-gradient(180deg, rgba(0, 0, 0, .14), transparent 45%, rgba(0, 0, 0, .42)); }
  .cover-label { position: absolute; left: var(--store-gutter, 36rpx); top: 28rpx; z-index: 3; color: #FFFFFF; font-size: 24rpx; font-weight: 550; }
}
.profile-card {
  position: relative;
  z-index: 2;
  margin: -64rpx var(--store-gutter, 36rpx) 0;
  padding: 32rpx 30rpx;
  background: var(--store-surface);
  border-radius: 38rpx;
}
.profile-row { display: flex; align-items: center; gap: 24rpx; }
.profile-info { flex: 1; min-width: 0; }
.name { font-size: 38rpx; font-weight: 700; color: var(--store-text); word-break: break-all; display: block; }
.avatar { height: 136rpx; width: 136rpx; border-radius: 50%; border: 6rpx solid var(--store-surface); background: var(--store-soft); margin-top: -76rpx; flex-shrink: 0; }
.badges { display: flex; flex-wrap: wrap; gap: 12rpx; align-items: center; margin-top: 14rpx; }
.level { background: var(--store-primary); color: var(--store-onprimary); border-radius: 999rpx; font-size: 21rpx; font-weight: 600; padding: 6rpx 16rpx; }
.online { font-size: 22rpx; color: var(--store-muted); &.available { color: var(--store-text); font-weight: 600; } }
.follow-button { padding: 6rpx 18rpx; border-radius: 999rpx; background: var(--store-soft); color: var(--store-text); font-size: 21rpx; font-weight: 550; }
.follow-button.active { background: var(--store-primary); color: var(--store-onprimary); }
.follower-count { font-size: 21rpx; color: var(--store-muted); }
.voice-wrap { margin: 24rpx 0; }
.intro-title { display: block; font-size: 26rpx; font-weight: 650; color: var(--store-text); margin-bottom: 10rpx; }
.introduction, .story-text { display: block; white-space: pre-wrap; word-break: break-word; font-size: 26rpx; line-height: 1.75; color: var(--store-regular); }
.story-text { margin-top: 18rpx; }
.skills {
  display: flex; flex-wrap: wrap; gap: 10rpx; margin-top: 20rpx;
  text { background: var(--store-soft); padding: 8rpx 18rpx; border-radius: 999rpx; font-size: 22rpx; color: var(--store-regular); }
}
.stats {
  display: flex; padding-top: 26rpx; margin-top: 26rpx;
  > view { flex: 1; text-align: center; font-size: 22rpx; color: var(--store-muted); }
  .stat-value { display: block; font-size: 34rpx; font-weight: 700; color: var(--store-text); margin-bottom: 6rpx; font-variant-numeric: tabular-nums; }
}
.service-note { display: flex; flex-direction: column; gap: 8rpx; margin-top: 24rpx; padding: 22rpx 24rpx; border-radius: 26rpx; background: var(--store-soft); }
.service-note-title { color: var(--store-text); font-size: 24rpx; font-weight: 650; }
.service-note-text { color: var(--store-regular); font-size: 24rpx; line-height: 1.65; }

.profile-tabs {
  display: flex; gap: 8rpx; margin: 24rpx var(--store-gutter, 36rpx); padding: 8rpx;
  background: var(--store-soft); border-radius: 26rpx;
  > text {
    flex: 1; text-align: center; padding: 16rpx 6rpx; font-size: 26rpx; color: var(--store-regular); border-radius: 20rpx; font-weight: 500;
    &.active { background: var(--store-surface); color: var(--store-text); font-weight: 650; }
  }
}
.section-card { margin: 0 var(--store-gutter, 36rpx) 24rpx; padding: 30rpx; background: var(--store-surface); border-radius: 38rpx; }
.section-title { font-size: 30rpx; font-weight: 700; color: var(--store-text); display: block; }
.section-header { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.muted { color: var(--store-muted); font-size: 23rpx; }
.empty-content { padding: 64rpx 12rpx; text-align: center; font-size: 25rpx; color: var(--store-muted); }
.album-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14rpx; margin-top: 24rpx; .app-image { width: 100%; height: 200rpx; border-radius: 20rpx; } }
.review-action { background: var(--store-primary); color: var(--store-onprimary); border-radius: 999rpx; padding: 12rpx 26rpx; font-size: 24rpx; font-weight: 600; }
.review-tip { font-size: 23rpx; color: var(--store-muted); display: block; margin-top: 14rpx; line-height: 1.6; }
.review-item { padding: 26rpx 0; }
.review-top { display: flex; align-items: center; gap: 14rpx; }
.review-avatar { height: 64rpx; width: 64rpx; border-radius: 50%; }
.review-user { flex: 1; min-width: 0; font-size: 26rpx; color: var(--store-text); font-weight: 600; text { display: block; } .time { font-size: 21rpx; color: var(--store-muted); font-weight: 400; margin-top: 4rpx; } }
.review-content { display: block; margin-top: 16rpx; line-height: 1.7; font-size: 26rpx; color: var(--store-regular); white-space: pre-wrap; word-break: break-word; }
.review-images { display: flex; flex-wrap: wrap; gap: 12rpx; margin-top: 14rpx; .app-image { height: 140rpx; width: 140rpx; border-radius: 16rpx; } }
.product-name { display: block; font-size: 22rpx; color: var(--store-muted); margin-top: 14rpx; }
.hint { padding: 40rpx 0; color: var(--store-muted); font-size: 24rpx; text-align: center; }
.page-bottom { height: calc(168rpx + var(--app-safe-bottom, env(safe-area-inset-bottom))); }
.profile-actions {
  position: fixed; bottom: 0; left: 0; right: 0; display: flex; gap: 18rpx;
  padding: 16rpx var(--store-gutter, 36rpx) calc(16rpx + var(--app-safe-bottom, env(safe-area-inset-bottom)));
  background: var(--store-surface); box-shadow: 0 -4rpx 20rpx rgba(0, 0, 0, 0.04); z-index: 20;
}
.action-button {
  height: 92rpx; display: flex; align-items: center; justify-content: center; border-radius: 30rpx; font-size: 28rpx; font-weight: 650;
  &.secondary { flex: 1; background: var(--store-soft); color: var(--store-text); }
  &.primary { flex: 2; background: var(--store-primary); color: var(--store-onprimary); text { font-size: 22rpx; font-weight: 400; margin-left: 10rpx; opacity: .78; } }
  &.unavailable { background: var(--store-soft); color: var(--store-muted); }
}
</style>
