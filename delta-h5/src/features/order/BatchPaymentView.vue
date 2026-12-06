<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import AnimatedPrice from '../../shared/AnimatedPrice.vue'
import { displayPrice } from '../../shared/displayPrice'
import { wallet as getWallet } from '../wallet/api'
import { orderStatusLabel } from './order-tabs'
import { getOrderBatch, money, payOrderBatchByBalance } from './checkout'

const route = useRoute(), router = useRouter(), session = useSession()
const batchNo = computed(() => String(route.params.batchNo || ''))

const { data: batch, pending, error, reload } = useScopedResource(
  () => (session.tokens.user && batchNo.value ? JSON.stringify([batchNo.value, session.tokens.user]) : ''),
  signal => getOrderBatch(batchNo.value, session.tokens.user, signal),
)

const wallet = useScopedResource(
  () => session.tokens.user,
  signal => getWallet(session.tokens.user, signal),
)

const paying = ref(false), feedback = ref('')
const totalText = computed(() => (batch.value ? money(batch.value.totalAmount) : ''))
const walletBalance = computed(() => Number(wallet.data.value?.balance ?? 0))
const totalNumber = computed(() => Number(batch.value?.totalAmount ?? 0))
const canBalancePay = computed(() => batch.value?.status === 'PENDING_PAYMENT' && walletBalance.value >= totalNumber.value)

async function payAllByBalance() {
  if (!session.tokens.user || !batch.value || paying.value) return
  paying.value = true; feedback.value = ''
  try {
    await payOrderBatchByBalance(batch.value.batchNo, session.tokens.user)
    await Promise.all([reload(), wallet.reload()])
    feedback.value = '合并支付成功，所有子订单已进入接单流程。'
  } catch (err) {
    feedback.value = err instanceof Error ? err.message : '合并支付失败，请刷新确认状态'
    void reload()
  } finally {
    paying.value = false
  }
}
</script>

<template>
  <RouterLink v-if="!session.tokens.user" class="button primary" :to="{ name: 'login', query: { redirect: route.fullPath } }">
    登录后支付合单
  </RouterLink>
  <LoadFeedback v-else :pending="pending && !batch" :error="error" @retry="reload" />
  <template v-if="batch">
    <section class="card stack batch-pay-hero" aria-label="合并订单应付总额">
      <p class="batch-pay-meta">
        <span>合并批次：{{ batch.batchNo }}</span>
        <strong>{{ batch.status === 'PAID' ? '已全部支付' : batch.status === 'PARTIAL' ? '部分已支付' : batch.status === 'CANCELLED' ? '已取消' : '待支付' }}</strong>
      </p>
      <div class="batch-pay-amount">
        <small>共 {{ batch.itemCount }} 笔子订单合计</small>
        <strong class="price"><AnimatedPrice :value="totalText" /></strong>
      </div>
      <p v-if="wallet.data.value && batch.status === 'PENDING_PAYMENT'" class="muted">
        当前可用余额：¥{{ displayPrice(wallet.data.value.balance) || '0.00' }}
      </p>
      <div v-if="batch.status === 'PENDING_PAYMENT'" class="batch-pay-actions">
        <button
          v-if="canBalancePay"
          type="button"
          class="button primary"
          :disabled="paying"
          :aria-busy="paying || undefined"
          @click="payAllByBalance"
        >余额一键合并支付</button>
        <RouterLink v-else class="button primary" :to="{ name: 'wallet-recharge' }">
          余额不足，前往充值后合并支付
        </RouterLink>
      </div>
      <div v-else class="batch-pay-actions">
        <button type="button" class="button primary" @click="router.push({ name: 'orders' })">查看我的订单</button>
      </div>
      <p v-if="feedback" role="status">{{ feedback }}</p>
    </section>

    <section class="card stack" aria-label="批次子订单列表">
      <h2>子订单明细（支持逐单微信支付）</h2>
      <article v-for="order in batch.orders" :key="order.id" class="child-order-row">
        <div class="child-order-main">
          <strong>{{ order.productName }}</strong>
          <small class="muted">订单号：{{ order.orderNo }} · {{ orderStatusLabel(order.status) }}</small>
        </div>
        <div class="child-order-side">
          <strong class="price">¥{{ displayPrice(order.amount) }}</strong>
          <RouterLink v-if="order.status === 'PENDING_PAYMENT'" class="button child-pay-btn" :to="{ name: 'order-payment', params: { id: order.id } }">
            单独支付
          </RouterLink>
          <RouterLink v-else class="button child-pay-btn" :to="{ name: 'order', params: { id: order.id } }">
            查看订单
          </RouterLink>
        </div>
      </article>
    </section>
  </template>
</template>

<style scoped>
.batch-pay-hero {
  border-radius: 18px;
  background: var(--surface);
  border: 1px solid color-mix(in srgb, var(--line) 70%, transparent);
  box-shadow: 0 1px 2px rgb(15 23 42 / .04), 0 8px 24px rgb(15 23 42 / .06);
  gap: 10px;
}
.batch-pay-meta { margin: 0; display: flex; justify-content: space-between; align-items: center; gap: 8px; font-size: .8rem; color: var(--muted); }
.batch-pay-meta strong { color: var(--accent); }
.batch-pay-amount { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; }
.batch-pay-amount small { font-size: .82rem; color: var(--muted); }
.batch-pay-amount .price { font-size: 1.78rem; font-weight: 800; color: var(--text); font-feature-settings: 'tnum'; }
.batch-pay-actions { display: grid; gap: 8px; margin-top: 4px; }
.batch-pay-actions .button { border-radius: var(--ui-radius-pill); min-height: 46px; font-weight: 700; transition: transform 120ms ease, opacity 160ms ease; }
.batch-pay-actions .button:active:not(:disabled) { transform: scale(.98); }
.batch-pay-actions .button:disabled { opacity: .5; }
.child-order-row {
  display: flex; align-items: center; justify-content: space-between; gap: 12px;
  padding-block: 10px; border-top: 1px solid color-mix(in srgb, var(--line) 68%, transparent);
}
.child-order-main { display: grid; gap: 3px; min-width: 0; }
.child-order-main strong { font-size: .92rem; overflow-wrap: anywhere; }
.child-order-side { display: flex; align-items: center; gap: 8px; flex: none; }
.child-pay-btn { min-height: 34px; padding-inline: 12px; font-size: .8rem; border-radius: var(--ui-radius-pill); transition: transform 120ms ease; }
.child-pay-btn:active { transform: scale(.97); }
@media (prefers-reduced-motion: reduce) {
  .batch-pay-actions .button, .child-pay-btn { transition: none; }
  .batch-pay-actions .button:active, .child-pay-btn:active { transform: none; }
}
</style>
<style src="./order-layout.css"></style>
