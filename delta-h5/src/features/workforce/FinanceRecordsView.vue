<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,onScopeDispose,ref } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import WithdrawProof from './WithdrawProof.vue'
import RewardRecords from '../order/RewardRecords.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { accountKind,money,earnings,earningRows,pendingIncome,statusName,withdrawal,withdrawHistory,type Ledger } from './finance'
const session=useSession(),route=useRoute(),page=ref(1)
onScopeDispose(session.observeAccount('player'))
const id=String(route.params.id??''),name=String(route.name)
const detail=name==='player-withdraw-detail'
const isEarnings=name==='player-earnings'||name==='player-earnings-detail'
const range=ref({start:'',end:''}),start=ref(''),end=ref(''),issue=ref('')
const {data,pending,error,reload}=useScopedResource(()=>route.name===name && session.tokens.player ? JSON.stringify([session.tokens.player,page.value,range.value]) : '',async s=>{
  const token=session.tokens.player
  if(detail)return {detail:await withdrawal(token,id,s)}
  if(isEarnings){
    const [summary,rows,waiting]=await Promise.all([earnings(token,s),earningRows(token,page.value,s,range.value.start,range.value.end),
      name==='player-earnings'?pendingIncome(token,s):Promise.resolve([])])
    return {summary,earnings:rows,waiting}
  }
  return {history:await withdrawHistory(token,page.value,s)}
})
const maxPage=computed(()=>Number(data.value?.history?.pages??data.value?.earnings?.pages??page.value))
function accountTail(value?:string){
  const text=value?.trim()
  return !text?'未记录':text.length>4?'尾号 '+text.slice(-4):'已记录'
}
const withdrawDetailStatus:Record<string,string>={PENDING:'审核中',APPROVED:'已通过',REJECTED:'已拒绝',COMPLETED:'已到账',CANCELLED:'已取消'}
const ledgerNames:Record<string,string>={INCOME:'服务收益',WITHDRAW:'提现冻结',WITHDRAW_COMPLETE:'提现打款（冻结款支出）',
  WITHDRAW_REJECT:'提现退回',REFUND:'退款',REWARD_INCOME:'打赏收益',REWARD_REVERSAL:'打赏冲正'}
function hasWithdrawal(row:Ledger){
  const id=row.relatedWithdrawId
  return ['WITHDRAW','WITHDRAW_COMPLETE','WITHDRAW_REJECT'].includes(row.type) &&
    (typeof id==='string'||Number.isSafeInteger(id)) && /^[1-9]\d{0,18}$/.test(String(id))
}
function filter(){
  issue.value=''
  if(start.value&&end.value&&start.value>end.value){issue.value='结束日期不能早于开始日期';return}
  page.value=1;range.value={start:start.value,end:end.value}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <LoadFeedback v-else :pending="pending" :error="error" :empty="data?.history?.records.length===0" @retry="reload" />
  <template v-if="data?.detail">
    <section class="card stack withdraw-state">
      <h2>{{ withdrawDetailStatus[data.detail.status] || statusName(data.detail.status) }}</h2>
      <p class="price withdraw-amount">{{ money(data.detail.amount) }}</p>
      <p v-if="data.detail.rejectReason">驳回原因：{{ data.detail.rejectReason }}</p>
      <p v-if="data.detail.reviewNote">审核说明：{{ data.detail.reviewNote }}</p>
    </section>
    <dl class="card record-info">
      <div><dt>提现单号</dt><dd>{{ data.detail.id }}</dd></div>
      <div><dt>提现方式</dt><dd>{{ accountKind(data.detail.accountTypeSnapshot||data.detail.accountType||'') }}</dd></div>
      <div><dt>提现账号</dt><dd>{{ accountTail(data.detail.accountNoSnapshot||data.detail.accountNo) }}</dd></div>
      <div><dt>收款人</dt><dd>{{ data.detail.accountNameSnapshot || data.detail.accountName || '未记录' }}</dd></div>
      <div><dt>申请时间</dt><dd>{{ data.detail.createdAt || '—' }}</dd></div>
      <div v-if="data.detail.processedAt"><dt>处理时间</dt><dd>{{ data.detail.processedAt }}</dd></div>
    </dl>
  </template>
  <WithdrawProof v-if="data?.detail?.proofImage && session.tokens.player" :id="id" :token="session.tokens.player"
    :active="route.name===name && String(route.params.id)===id" />
  <article v-if="data?.summary" class="card stack income-summary" aria-label="收益概览">
    <span>累计收益</span>
    <h2 class="price">{{ money(data.summary.totalIncome) }}</h2>
    <div class="heading"><span>可提现 {{ money(data.summary.balance) }}</span><span>待结算 {{ money(data.summary.pendingIncome) }}</span></div>
    <p v-if="data.summary.frozenAmount!=null">冻结金额 {{ money(data.summary.frozenAmount) }}</p>
    <p v-if="Number(data.summary.pendingRefundRecovery)>0">退款待追回 {{ money(data.summary.pendingRefundRecovery) }}，后续收益优先抵扣</p>
    <p v-if="data.summary.rewardIncome!=null">其中打赏收入 {{ money(data.summary.rewardIncome) }}</p>
    <dl class="income-grid">
      <div><dt>本月收益</dt><dd>{{ money(data.summary.monthIncome) }}</dd></div>
      <div><dt>本周收益</dt><dd>{{ money(data.summary.weekIncome) }}</dd></div>
      <div><dt>今日收益</dt><dd>{{ money(data.summary.todayIncome) }}</dd></div>
    </dl>
  </article>
  <RewardRecords v-if="isEarnings&&route.name===name&&session.tokens.player" :key="session.tokens.player" role="player" :token="session.tokens.player"/>
  <nav v-if="name==='player-earnings'&&session.tokens.player" class="heading" aria-label="收益操作">
    <RouterLink class="button" to="/work/player/earnings/detail">收益明细</RouterLink>
    <RouterLink class="button primary" to="/work/player/withdraw">去提现</RouterLink>
  </nav>
  <dl v-if="name==='player-earnings' && data?.summary" class="card stats">
    <div><dt>累计订单</dt><dd>{{ data.summary.totalOrders ?? '—' }}</dd></div>
    <div><dt>本月订单</dt><dd>{{ data.summary.monthOrders ?? '—' }}</dd></div>
    <div><dt>单均收益</dt><dd>{{ money(data.summary.avgOrderAmount) }}</dd></div>
    <div><dt>完成率</dt><dd>{{ data.summary.completionRate==null?'—':data.summary.completionRate+'%' }}</dd></div>
  </dl>
  <section v-if="data?.waiting?.length" class="card stack">
    <h2>待结算订单</h2>
    <article v-for="row in data.waiting" :key="row.orderId" class="stack">
      <strong>{{ row.productName || '订单收益' }} · {{ money(row.amount) }}</strong>
      <p v-if="row.orderNo" class="muted">订单号：{{ row.orderNo }}</p>
      <p v-if="row.releaseAt" class="muted">预计 {{ row.releaseAt }}</p>
    </article>
  </section>
  <form v-if="isEarnings&&session.tokens.player" class="card date-range" @submit.prevent="filter">
    <label class="control">开始日期<input v-model="start" type="date"></label>
    <label class="control">结束日期<input v-model="end" type="date"></label>
    <button class="button" :disabled="pending">筛选收益明细</button><p v-if="issue" role="alert">{{ issue }}</p>
  </form>
  <p v-if="!pending&&!error&&data?.earnings?.records.length===0" class="muted" role="status">暂无收益流水</p>
  <section v-if="data?.earnings?.records.length" class="card ledger" aria-label="收益流水">
  <article v-for="row in data.earnings.records" :key="row.id" class="stack">
    <div class="heading"><strong>{{ ledgerNames[row.type] || '资金变动' }}</strong><strong class="price">{{ Number(row.amount)>0?'+':'' }}{{ money(row.amount) }}</strong></div>
    <time class="muted">{{ row.createdAt }}</time>
    <RouterLink v-if="hasWithdrawal(row)" class="button" :to="{name:'player-withdraw-detail',params:{id:row.relatedWithdrawId}}">提现单：{{ row.relatedWithdrawId }}</RouterLink>
    <p v-if="row.relatedOrderId">来源订单 {{ row.relatedOrderId }}</p>
    <p v-if="row.remark" class="muted">{{ row.remark }}</p>
  </article>
  </section>
  <nav v-if="data?.history?.records.length" class="card ledger" aria-label="提现记录">
  <RouterLink v-for="row in data.history.records" :key="row.id" class="stack" :to="{name:'player-withdraw-detail',params:{id:row.id}}">
    <div class="heading"><strong class="price">{{ money(row.amount) }}</strong><span>{{ statusName(row.status) }}</span></div>
    <time class="muted">{{ row.createdAt }}</time>
  </RouterLink>
  </nav>
  <div v-if="!detail&&(page>1||maxPage>1)" class="heading">
    <button class="button" :disabled="pending||page<=1" @click="page--">上一页</button>
    <button class="button" :disabled="pending||page>=maxPage" @click="page++">下一页</button>
  </div>
  <RouterLink v-if="session.tokens.player" class="button" to="/work/player/withdraw">返回提现</RouterLink>
</template>
<style scoped>
.ledger{display:grid;gap:var(--ui-space-1);padding-block:var(--ui-space-2)}
.ledger>.stack{padding-block:var(--ui-space-2);overflow-wrap:anywhere}
.date-range{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(9rem,100%),1fr));gap:var(--ui-space-3)}
.date-range button,.date-range [role="alert"]{grid-column:1/-1}
.income-summary{background:var(--accent);color:var(--on-accent);border-radius:var(--ui-radius-lg);padding:var(--ui-space-5);overflow-wrap:anywhere}
.income-summary h2,.withdraw-amount{font-size:1.875rem;line-height:1.15;letter-spacing:-.02em}
.income-summary .heading{flex-wrap:wrap}
.income-grid,.stats{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:var(--ui-space-3);margin:0}
.stats{grid-template-columns:repeat(2,minmax(0,1fr))}
.income-grid{border-block-start:1px solid color-mix(in srgb, currentColor 18%, transparent);padding-block-start:var(--ui-space-3)}
.income-grid dd,.stats dd,.record-info dd{margin:var(--ui-space-1) 0 0;font-weight:650;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.income-grid dt,.stats dt,.record-info dt{font-size:.8125rem}
.stats dt,.record-info dt{color:var(--muted)}
.withdraw-state{text-align:center}
.record-info{margin:0;display:grid;gap:var(--ui-space-1)}
.record-info div{display:grid;grid-template-columns:5.5em minmax(0,1fr);gap:var(--ui-space-2);padding-block:var(--ui-space-2)}
.record-info dd{margin:0;text-align:end}
</style>
