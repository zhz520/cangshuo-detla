<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { onScopeDispose, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import RewardRecords from '../order/RewardRecords.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { displayPrice } from '../../shared/displayPrice'
import { ledger, wallet, type Transaction } from './api'

const route = useRoute(), session = useSession()
onScopeDispose(session.observeAccount('user'))
const balance = ref<number | string>(), items = shallowRef<Transaction[]>([]), page = ref(0), more = ref(false)
const busy = ref(false), error = ref('')
let current: AbortController | undefined, retryPage = 1
const labels: Record<string,string> = { RECHARGE:'余额充值', BALANCE_PAY:'余额支付', REFUND:'退款', PAY:'订单支付',
  INCOME:'收入', WITHDRAW:'提现', REWARD_PAY:'打赏支出', REWARD_INCOME:'打赏收入', REWARD_REFUND:'打赏退款', REWARD_REVERSAL:'打赏冲正' }
function signedAmount(value:Transaction['amount']){
  const magnitude=displayPrice(String(value).replace(/^-/,''))
  if(!magnitude)return '—'
  return (Number(value)<0?'−':Number(value)>0?'+':'')+'¥'+magnitude
}
async function load(target: number) {
  const token = session.tokens.user
  if (!token || busy.value) return
  current?.abort()
  const { signal } = current = new AbortController()
  error.value = ''; busy.value = true; retryPage = target
  try {
    const [account, result] = await Promise.all([target === 1 ? wallet(token, signal) : undefined, ledger(token, target, signal)])
    if (signal.aborted || token !== session.tokens.user) return
    if (account) balance.value = account.balance
    const unique = new Map<string, Transaction>()
    for (const row of [...(target === 1 ? [] : items.value), ...result.records]) unique.set(String(row.id), row)
    items.value = [...unique.values()]; page.value = target; more.value = target < Number(result.pages)
  } catch (err) {
    if (!signal.aborted) error.value = err instanceof Error ? err.message : '交易流水读取失败'
  } finally { if (!signal.aborted) busy.value = false }
}
watch(() => session.tokens.user, () => {
  current?.abort(); balance.value = undefined; items.value = []; page.value = 0; more.value = false; busy.value = false; error.value = ''
  void load(1)
}, { immediate:true, flush:'sync' })
onScopeDispose(() => current?.abort())
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" :to="{ name:'login', query:{ redirect:'/wallet' } }">登录查看余额</AccessEntry>
  <template v-else>
    <section class="card balance-summary">
      <h2>可用余额</h2><p v-if="balance != null" class="price balance">¥{{ displayPrice(balance) || balance }}</p>
      <p v-else class="muted">{{ busy ? '读取中' : '暂未读取到余额' }}</p>
      <p v-if="route.query.rechargeReturn === '1'" class="muted">充值是否到账以余额和交易流水为准。</p>
      <RouterLink class="button primary recharge-link" :to="{ name:'wallet-recharge' }">充值</RouterLink>
    </section>
    <RewardRecords v-if="route.name==='wallet'" :key="session.tokens.user" role="user" :token="session.tokens.user"/>
    <section class="stack" aria-label="交易流水">
      <div class="heading ledger-heading">
        <h2>交易流水</h2>
        <button class="button" :disabled="busy" @click="load(1)">刷新余额与流水</button>
      </div>
      <div v-if="items.length" class="card ledger">
        <article v-for="item in items" :key="item.id">
          <div class="ledger-summary">
            <strong>{{ Object.hasOwn(labels,item.type) ? labels[item.type] : '交易' }}</strong>
            <p v-if="item.remark && !/[A-Za-z]/.test(item.remark)" class="muted">{{ item.remark }}</p>
            <time v-if="item.createdAt" class="muted">{{ item.createdAt }}</time>
          </div>
          <span class="price">{{ signedAmount(item.amount) }}</span>
        </article>
      </div>
      <LoadFeedback :pending="busy && !items.length" :error="error" :empty="page > 0 && !items.length" @retry="load(retryPage)" />
      <button v-if="more && !error" class="button" :disabled="busy" @click="load(page + 1)">加载更多流水</button>
    </section>
  </template>
</template>
<style scoped>
.recharge-link { justify-self: end; min-width: 5rem; min-height: 38px; border-radius: var(--ui-radius-pill); background: var(--accent); color: var(--on-accent); border: 0; font-weight: 650; }
.ledger-heading { flex-wrap: wrap; gap: var(--ui-space-2); }
.ledger { display: grid; gap: var(--ui-space-1); padding-block: var(--ui-space-2); }
.ledger article { display: grid; grid-template-columns: minmax(0,1fr) fit-content(46%); align-items: baseline; gap: var(--ui-space-2); padding-block: var(--ui-space-2); overflow-wrap: anywhere; }
.ledger-summary { display: grid; gap: var(--ui-space-1); }
.ledger time { font-size: .8125rem; }
.ledger .price { text-align: end; font-variant-numeric: tabular-nums; }
.balance-summary {
  position: relative;
  overflow: hidden;
  display: grid;
  grid-template-columns: minmax(0,1fr) auto;
  align-items: center;
  gap: var(--ui-space-2) var(--ui-space-3);
  background: linear-gradient(135deg, var(--surface) 0%, color-mix(in srgb, var(--accent) 8%, var(--surface)) 100%);
  border: 1px solid color-mix(in srgb, var(--accent) 18%, var(--line));
  color: var(--text);
  border-radius: var(--ui-radius-lg);
  padding: var(--ui-space-5);
}
.balance-summary h2 { grid-column: 1; font-size: .875rem; font-weight: 550; color: var(--muted); }
.balance-summary .muted { color: var(--muted); }
.balance-summary .recharge-link { grid-column: 2; grid-row: 1/span 2; }
.balance-summary .muted:last-of-type:not(:nth-child(2)) { grid-column: 1/-1; }
.balance { font-size: 1.875rem; font-weight: 800; line-height: 1.15; letter-spacing: -.02em; overflow-wrap: anywhere; color: var(--text); }
</style>
