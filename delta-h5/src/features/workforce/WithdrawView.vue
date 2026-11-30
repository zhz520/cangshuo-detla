<script setup lang="ts">
import { choice as vChoice } from "../../shared/choice"
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,onScopeDispose,ref,watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import QRCode from 'qrcode'
import { useSession } from '../../integrations/session'
import { ApiError } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'
import { getSitePayment } from '../order/api'
import { mobileH5Url,paymentChannel } from '../order/payment'
import { wechatAuthorizeUrl } from '../account/wechat'
import { accountLabel,money,deposit,depositPayment,earnings,payoutAccounts,withdraw,type Deposit } from './finance'
const route=useRoute(),router=useRouter(),session=useSession()
const scope=()=>route.name==='player-withdraw'?session.tokens.player:''
const {data,pending,error,reload}=useScopedResource(scope,async signal=>{
  const token=session.tokens.player
  const [summary,accounts,policy]=await Promise.all([earnings(token,signal),payoutAccounts(token,signal),deposit(token,signal)])
  if(!policy || typeof policy.needsPayment!=='boolean')throw new Error('未确认押金要求，不能继续提现')
  return {summary,accounts,policy}
})
const accountId=ref(''),amount=ref(''),confirming=ref(false),busy=ref(false),issue=ref(''),notice=ref('')
const applyTrigger=ref<HTMLButtonElement>()
const uncertain=ref(false),qr=ref(''),paymentLock=ref(false)
const selected=computed(()=>data.value?.accounts.find(item=>String(item.id)===accountId.value))
const validAmount=computed(()=>/^(?:0|[1-9]\d{0,6})(?:\.\d{1,2})?$/.test(amount.value)&&Number(amount.value)>0&&Number(amount.value)<=Number(data.value?.summary.balance))
let poll: ReturnType<typeof setTimeout> | undefined, controller:AbortController|undefined
function stop(){clearTimeout(poll);controller?.abort();qr.value=''}
watch(scope,()=>{stop();amount.value='';accountId.value='';uncertain.value=false;paymentLock.value=false;issue.value='';notice.value='';confirming.value=false})
onScopeDispose(stop)
async function submit(){
  const token=scope(), account=selected.value, displayed=amount.value
  if(!confirming.value||!token||!account||!validAmount.value||busy.value||pending.value||uncertain.value||data.value?.policy.needsPayment!==false)return
  let sent=false
  confirming.value=false;busy.value=true;issue.value=''
  try{
    const now=await deposit(token)
    if(scope()!==token)return
    if(now.needsPayment!==false){await reload();throw new Error('请先补缴押金，再重新确认提现')}
    sent=true
    await withdraw(token,account.id,displayed)
    if(scope()===token){amount.value='';await router.replace({name:'player-withdraw-list'})}
  }catch(err){
    if(scope()===token){
      uncertain.value=sent&&(!(err instanceof ApiError)||err.code===0||err.code>=500)
      issue.value=uncertain.value?'未确认是否已提交，请核对提现记录，不要重复申请。':err instanceof Error?err.message:'提现失败'
      await reload()
    }
  }finally{busy.value=false}
}
const policyKey=(p:Deposit)=>[p.needsPayment,p.outstandingAmount,p.requiredAmount].map(String).join('|')
function watchDeposit(token:string,tries=0){
  if(!qr.value || scope()!==token)return
  if(tries>=40){notice.value='等待确认超时，请刷新押金状态。';return}
  poll=setTimeout(async()=>{
    controller=new AbortController()
    try{
      const policy=await deposit(token,controller.signal)
      if(scope()!==token || !qr.value)return
      if(policy.needsPayment===false){stop();paymentLock.value=false;notice.value='已读取最新押金状态。';await reload();return}
    }catch{ /* continue bounded checks, never reissue payment */ }
    watchDeposit(token,tries+1)
  },3000)
}
async function pay(){
  const token=scope(), policy=data.value?.policy
  if(!token||!policy?.needsPayment||busy.value||paymentLock.value||pending.value)return
  busy.value=true;issue.value='';notice.value=''
  try{
    const [latest,site]=await Promise.all([deposit(token),getSitePayment()])
    if(scope()!==token)return
    if(!latest.needsPayment||policyKey(latest)!==policyKey(policy)){await reload();throw new Error('押金金额已变化，请核对后再操作')}
    const channel=paymentChannel(site,navigator.userAgent)
    if(!channel)throw new Error('未启用可用的微信支付方式')
    paymentLock.value=true
    const result=await depositPayment(token,channel==='h5'?'h5':'official')
    if(scope()!==token)return
    if(channel==='h5')location.assign(mobileH5Url(result.h5Url??'',new URL('/work/player/withdraw',location.origin)))
    else{
      const address=wechatAuthorizeUrl(result.authorizeUrl??'')
      if(channel==='official')location.assign(address)
      else{const image=await QRCode.toDataURL(address,{width:560,margin:4});if(scope()===token){qr.value=image;watchDeposit(token)}}
    }
  }catch(err){if(scope()===token)issue.value=err instanceof Error?err.message:'押金支付未确认'}
  finally{busy.value=false}
}
async function reconcile(){
  stop();await reload()
  if(data.value?.policy.needsPayment===false)paymentLock.value=false
  else if(paymentLock.value)notice.value='仍未核实押金到账，请勿重复付款。'
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <LoadFeedback v-else :pending="pending && !data" :error="error" @retry="reload" />
  <template v-if="data">
    <section class="card funds stack" aria-label="提现资金">
      <header class="stack">
        <h2 class="price">可提现 {{ money(data.summary.balance) }}</h2>
        <div class="breakdown"><p v-if="data.summary.frozenAmount!=null" class="muted">冻结金额 {{ money(data.summary.frozenAmount) }}</p>
        <p v-if="data.summary.pendingIncome != null" class="muted">待结算 {{ money(data.summary.pendingIncome) }}</p></div>
      </header>
    </section>
    <details class="card deposit" :open="data.policy.needsPayment || paymentLock">
      <summary>押金状态<span>{{ data.policy.needsPayment ? '待补缴' : '无需补缴' }}</span></summary>
      <div class="stack">
      <p>押金应缴 ¥{{ data.policy.requiredAmount }} · 已缴 ¥{{ data.policy.paidAmount }}</p>
      <p v-if="data.policy.needsPayment">还需补缴 ¥{{ data.policy.outstandingAmount }}</p>
      <button v-if="data.policy.needsPayment && !paymentLock" class="button primary" :disabled="busy||pending" @click="pay">微信补缴押金</button>
      <img v-if="qr" class="qr" :src="qr" alt="微信押金支付二维码">
      <button class="button" :disabled="busy||pending" @click="reconcile">刷新押金状态</button>
      </div>
    </details>
    <form v-if="!data.policy.needsPayment && !paymentLock && !uncertain" class="card stack" @submit.prevent="confirming=true">
      <h2>提现申请</h2>
      <label class="control">提现金额<input v-model.trim="amount" inputmode="decimal" :disabled="busy||confirming" required></label>
      <label class="control">收款账户<select v-choice v-model="accountId" :disabled="busy||confirming" required>
        <option value="">请选择</option><option v-for="a in data.accounts" :key="a.id" :value="String(a.id)">{{ accountLabel(a) }}</option>
      </select></label>
      <RouterLink v-if="!data.accounts.length" to="/work/player/accounts/edit" class="button">添加收款账户</RouterLink>
      <p v-if="selected && selected.identityMatched===false">收款姓名未匹配，请核对收款账户。</p>
      <button ref="applyTrigger" type="submit" class="button primary" aria-haspopup="dialog" :disabled="busy||pending||!validAmount||!selected">申请提现</button>
      <ConfirmPrompt :open="confirming && !!selected" :return-focus="applyTrigger" title="核对提现申请" action-label="确认提现" :busy="busy" :action-disabled="pending||!validAmount"
        :description="selected?'确认向 '+accountLabel(selected)+' 申请提现 ¥'+amount+'？':undefined"
        @confirm="submit" @dismiss="confirming=false" />
    </form>
  </template>
  <nav class="card finance-links" v-if="session.tokens.player" aria-label="打手资金">
    <RouterLink class="button" to="/work/player/withdraw/history">提现记录</RouterLink>
    <RouterLink class="button" to="/work/player/deposit/refund">押金退款</RouterLink>
    <RouterLink class="button" to="/work/player/accounts">收款账户</RouterLink>
    <RouterLink class="button" to="/work/player/earnings">收益明细</RouterLink>
  </nav>
  <p v-if="issue" role="alert">{{ issue }}</p><p v-if="notice" role="status">{{ notice }}</p>
</template>
<style scoped>
.funds .price{font-variant-numeric:tabular-nums;font-size:1.55rem}
.breakdown,.finance-links{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:var(--ui-space-2);overflow-wrap:anywhere}
.breakdown:empty{display:none}
.deposit{padding-block:0}
.deposit summary{min-height:48px;padding-block:var(--ui-space-3);cursor:pointer;font-weight:650}
.deposit summary span{float:inline-end;color:var(--muted);font-size:.875rem}
.deposit[open] .stack{padding-block:var(--ui-space-2)}

.qr{width:min(100%,280px);justify-self:center}
</style>
