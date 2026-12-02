<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import { thumbnailUrl } from '@/utils/image'
import { formatTime, orderStatusMap, orderTagType, progressNodeType } from './chatPresentation'
const orderDialogVisible=defineModel({type:Boolean,required:true})
defineProps({orderDetail:Object,orderDetailLoading:Boolean,orderProgressList:{type:Array,required:true},orderConfirmLoading:Boolean,isNarrow:Boolean})
defineEmits(['confirm','complaint'])
</script>
<template>
<el-dialog v-model="orderDialogVisible" title="订单详情" width="720px" destroy-on-close>
  <div>
    <LoadFeedback shape="detail" :loading="orderDetailLoading" label="订单详情" />
    <template v-if="!orderDetailLoading && orderDetail">
      <!-- 用户 & 打手信息卡片 -->
      <div class="order-people">
        <div class="person-card">
          <el-avatar :src="thumbnailUrl(orderDetail.userAvatar,160)" :size="42">用户</el-avatar>
          <div class="person-info">
            <div class="person-label">下单用户</div>
            <div class="person-name">{{ orderDetail.userNickname || ('ID: ' + orderDetail.userId) }}</div>
            <MembershipBadge :tier="orderDetail.customerMembership" show-name />
          </div>
        </div>
        <div class="person-arrow">→</div>
        <div class="person-card">
          <el-avatar :src="thumbnailUrl(orderDetail.playerAvatar,160)" :size="42">打手</el-avatar>
          <div class="person-info">
            <div class="person-label">服务打手</div>
            <div class="person-name">{{ orderDetail.playerName || (orderDetail.playerId ? 'ID: ' + orderDetail.playerId : '未指派') }}</div>
          </div>
        </div>
      </div>

      <!-- 订单基本信息 -->
      <el-descriptions :column="isNarrow ? 1 : 2" border size="small" style="margin-top:16px">
        <el-descriptions-item label="订单号">{{ orderDetail.orderNo }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="orderTagType(orderDetail.status)" size="small">{{ orderStatusMap[orderDetail.status] || orderDetail.status }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="商品">{{ orderDetail.productName }}</el-descriptions-item>
        <el-descriptions-item label="规格">{{ orderDetail.specInfo || '-' }}</el-descriptions-item>
        <el-descriptions-item label="金额"><span style="color:#e6a23c;font-weight:bold">¥{{ orderDetail.amount }}</span></el-descriptions-item>
        <el-descriptions-item label="结算状态">{{ orderDetail.settled === 1 ? '已结算' : '未结算' }}</el-descriptions-item>
        <el-descriptions-item label="游戏账号">{{ orderDetail.gameAccount || '-' }}</el-descriptions-item>
        <el-descriptions-item label="联系方式">{{ orderDetail.contact || '-' }}</el-descriptions-item>
        <el-descriptions-item label="备注" :span="2">{{ orderDetail.remark || '-' }}</el-descriptions-item>
      </el-descriptions>

      <!-- 操作按钮 -->
      <div style="margin-top:16px;text-align:right">
        <el-button
          v-if="orderDetail.status === 'COMPLETED'"
          type="primary"
          :loading="orderConfirmLoading"
          @click="$emit('confirm')"
        >
          结单
        </el-button>
        <el-button type="danger" plain @click="$emit('complaint')">创建投诉工单</el-button>
      </div>

      <!-- 订单进度时间线 -->
      <div class="order-progress-section">
        <div class="section-title">订单进度</div>
        <el-timeline v-if="orderProgressList.length > 0">
          <el-timeline-item
            v-for="p in orderProgressList"
            :key="p.id"
            :timestamp="formatTime(p.createdAt)"
            :type="progressNodeType(p)"
            placement="top"
          >
            <div class="progress-content">{{ p.content }}</div>
            <div v-if="p.remark" class="progress-remark">{{ p.remark }}</div>
            <div v-if="p.images" class="progress-images">
              <el-image lazy
                v-for="(img, imgIdx) in p.images.split(',')"
                :key="img + imgIdx"
                :src="thumbnailUrl(img,640)"
                :preview-src-list="p.images.split(',')"
                :initial-index="imgIdx"
                fit="cover"
                class="progress-image"
              />
            </div>
          </el-timeline-item>
        </el-timeline>
        <div v-else class="empty-progress">暂无进度记录</div>
      </div>
    </template>
  </div>
</el-dialog>
</template>
<style scoped>
/* 订单弹窗 - 人员卡片 */
.order-people {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 24px;
  padding: 16px;
  background: #f5f6f7;
  border-radius: 8px;
}
.person-card {
  display: flex;
  align-items: center;
  gap: 10px;
}
.person-info {}
.person-label { font-size: 12px; color: #73777e; }
.person-name { font-size: 14px; font-weight: 500; color: #17191c; margin-top: 2px; }
.person-arrow { font-size: 20px; color: #b9bdc4; }

/* 订单弹窗 - 进度时间线 */
.order-progress-section { margin-top: 20px; }
.section-title { font-size: 15px; font-weight: 600; color: #17191c; margin-bottom: 12px; padding-left: 8px; border-left: 3px solid #17191c; }
.progress-content { font-size: 14px; color: #17191c; }
.progress-remark { font-size: 12px; color: #73777e; margin-top: 2px; }
.progress-images { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 10px; }
.progress-image { width: 72px; height: 72px; border-radius: 6px; overflow: hidden; }
.empty-progress { text-align: center; padding: 20px; color: #b9bdc4; font-size: 13px; }
@media(max-width:1024px){
  .order-people { flex-wrap: wrap; justify-content: flex-start; gap: 12px; padding: 12px; }
  .person-card, .person-info { min-width: 0; }
  .person-name { overflow-wrap: anywhere; word-break: break-word; }
  .person-card { flex: 1 1 180px; }
}
</style>
