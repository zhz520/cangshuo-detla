<script setup lang="ts">
import {rewardPayMethodLabel,rewardStatus,type Receipt,type RewardRole} from './reward'
defineProps<{receipt:Receipt;role:RewardRole}>()
</script>
<template>
  <article class="stack receipt" aria-label="打赏回执">
    <strong class="price">{{ rewardPayMethodLabel(receipt.paymentMethod) }} ¥{{ receipt.amount }} · {{ rewardStatus(receipt.status) }}</strong>
    <p v-if="role==='player'">打手实收 ¥{{ receipt.income }} · 服务费 ¥{{ receipt.fee }}</p>
    <p v-if="receipt.remark" class="note">留言：{{ receipt.remark }}</p>
    <small v-if="receipt.orderNo" class="muted">订单号：{{ receipt.orderNo }}</small>
    <time v-if="receipt.createdAt" class="muted">{{ receipt.createdAt.replace('T',' ') }}</time>
    <small v-if="receipt.rewardNo" class="muted">打赏单号：{{ receipt.rewardNo }}</small>
  </article>
</template>
<style scoped>.receipt{min-width:0;overflow-wrap:anywhere}.note{white-space:pre-wrap}</style>
