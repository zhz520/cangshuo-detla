<script setup>
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
import H5PageSkeleton from '@/components/h5/H5PageSkeleton.vue'
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import { ref, computed } from 'vue'
import LoadFeedback from '@/components/LoadFeedback.vue'
import { thumbnailUrl } from '@/utils/image'
import { formatTime, orderStatusMap } from './chatPresentation'
const props=defineProps({messages:{type:Array,required:true},busy:Boolean,error:String,mobile:Boolean})
defineEmits(['retry','product','order','complaint'])
const msgContainer=ref(null)
defineExpose({scrollToEnd(){const el=msgContainer.value;if(el)el.scrollTop=el.scrollHeight}})
function payload(m){
  if(m.type!=='ORDER' && m.type!=='PRODUCT')return null
  try{return JSON.parse(m.content) ?? {}}catch{return {}}
}
const rows=computed(()=>props.messages.map(m=>({m,card:payload(m)})))
const isSelf=m=>m.senderType==='CS'||m.senderType==='ADMIN'
</script>
<template>
<div class="chat-messages" ref="msgContainer">
  <div v-for="{m,card} in rows" :key="m.id" class="msg-row" :class="{ self: isSelf(m) }">
    <div class="msg-bubble" :class="{ self: isSelf(m) }">
      <!-- 文本 -->
      <template v-if="m.type === 'TEXT'">{{ m.content }}</template>
      <!-- 图片 -->
      <el-image lazy v-else-if="m.type === 'IMAGE'" :src="thumbnailUrl(m.content,640)" style="max-width:200px;border-radius:4px" fit="cover" :preview-src-list="[m.content]" />
      <!-- 商品卡片 -->
      <div v-else-if="m.type === 'PRODUCT'" class="card-msg" @click="$emit('product',card)">
        <el-image lazy v-if="card.coverImage" :src="thumbnailUrl(card.coverImage,320)" class="card-cover" fit="cover" />
        <div class="card-info">
          <div class="card-name">{{ card.name }}</div>
          <div class="card-price">¥{{ Number(card.price || 0).toFixed(2) }}</div>
        </div>
        <el-tag size="small" type="success" class="card-tag">商品</el-tag>
      </div>
      <!-- 订单卡片 -->
      <div v-else-if="m.type === 'ORDER'" class="card-msg">
        <div class="card-info" style="flex:1" @click="$emit('order',card)">
          <div class="card-name">{{ card.productName || card.orderNo }}</div>
          <div class="card-meta">
            <span class="card-price">¥{{ Number(card.amount || 0).toFixed(2) }}</span>
            <el-tag size="small">{{ orderStatusMap[card.status] || card.status }}</el-tag>
          </div>
          <div class="card-sub">{{ card.orderNo }}</div>
          <MembershipBadge :tier="m.customerMembership" show-name />
        </div>
        <div class="card-actions">
          <el-tag size="small" type="warning" class="card-tag">订单</el-tag>
          <el-button v-if="!isSelf(m)" size="small" type="danger" plain class="card-complaint-btn" @click.stop="$emit('complaint',card)">创建投诉</el-button>
        </div>
      </div>
      <!-- 系统消息 -->
      <template v-else>{{ m.content }}</template>
    </div>
    <div class="msg-time">{{ formatTime(m.createdAt) }}</div>
  </div>
  <H5EmptyState v-if="mobile && error" type="error" :label="error" @retry="$emit('retry')" />
  <H5PageSkeleton v-else-if="mobile && busy && !messages.length" type="chat" />
  <H5EmptyState v-else-if="mobile && !busy && !messages.length" label="暂无消息" />
  <div v-else-if="!mobile && !messages.length && !busy && !error" class="empty-tip" style="padding:40px 0">暂无消息</div>
  <LoadFeedback v-if="!mobile" shape="chat" :loading="busy && !messages.length" :error="error" label="会话消息" @retry="$emit('retry')" />
</div>
</template>
<style scoped>
.chat-messages {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px;
  background: var(--app-surface-soft);
}
.msg-row {
  margin-bottom: 16px;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
}
.msg-row.self { align-items: flex-end; }
.msg-bubble {
  max-width: 60%;
  padding: 10px 14px;
  background: var(--app-surface);
  border-radius: 8px;
  font-size: 14px;
  color: var(--app-text);
  box-shadow: 0 1px 2px rgba(0,0,0,0.06);
  word-break: break-all;
}
.msg-bubble.self {
  background: #17191c;
  color: #fff;
}
.msg-time { font-size: 11px; color: #b9bdc4; margin-top: 4px; }

/* 卡片消息 */
.card-msg {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  min-width: 240px;
  padding: 0;
  position: relative;
}
.card-msg:hover { opacity: 0.85; }
.card-cover { width: 60px; height: 60px; border-radius: 4px; flex-shrink: 0; }
.card-info { flex: 1; overflow: hidden; }
.card-name { font-size: 13px; font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.card-price { font-size: 14px; color: #996b30; font-weight: bold; margin-top: 2px; }
.card-meta { display: flex; align-items: center; gap: 8px; margin-top: 2px; }
.card-sub { font-size: 11px; color: #73777e; margin-top: 2px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.card-actions { display: flex; flex-direction: column; align-items: flex-end; gap: 6px; flex-shrink: 0; }
.card-actions .card-tag { position: static; }
.card-complaint-btn { font-size: 11px !important; padding: 2px 6px !important; }
.msg-bubble.self .card-name { color: #fff; }
.msg-bubble.self .card-price { color: #ffd; }
.msg-bubble.self .card-sub { color: rgba(255,255,255,0.7); }
.empty-tip { text-align: center; padding: 20px; color: #b9bdc4; font-size: 13px; }
@media(max-width:1024px){
  .chat-messages { padding: 12px 10px; }
  .msg-bubble { max-width: 92%; padding: 10px; white-space: pre-wrap; }
  .msg-bubble :deep(.el-image) { max-width: 100% !important; }
  .card-msg { width: 260px; min-width: 0; max-width: 100%; flex-wrap: wrap; }
  .card-info { min-width: 0; }
  .card-name, .card-sub { white-space: normal; overflow-wrap: anywhere; word-break: break-word; }
  .card-meta{flex-wrap:wrap}
}
</style>
