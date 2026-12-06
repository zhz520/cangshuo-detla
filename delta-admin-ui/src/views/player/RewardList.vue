<template>
  <div class="page-container"><el-card><template #header><div class="header"><span>打赏记录</span><el-button v-if="can('system.manage')" @click="$router.push('/system/reward-grab')">打赏与抢单设置</el-button></div></template>
    <el-form inline :model="query" class="search-form">
      <el-form-item label="客户ID"><el-input v-model="query.userId" clearable style="width:110px" /></el-form-item>
      <el-form-item label="打手ID"><el-input v-model="query.playerId" clearable style="width:110px" /></el-form-item>
      <el-form-item label="订单号"><el-input v-model="query.orderNo" clearable /></el-form-item>
      <el-form-item label="状态"><el-select v-model="query.status" clearable style="width:140px"><el-option v-for="(name,key) in statuses" :key="key" :label="name" :value="key" /></el-select></el-form-item>
      <el-form-item label="时间"><el-date-picker v-model="dates" type="daterange" value-format="YYYY-MM-DD" start-placeholder="开始日期" end-placeholder="结束日期" /></el-form-item>
      <el-button type="primary" @click="search">查询</el-button>
    </el-form>
    <el-alert title="余额不足会进入待追回，不会扣款；余额充足后可重试冲正。" type="info" :closable="false" style="margin-bottom:16px" />
    <section v-if="isCompact" class="compact-records" aria-label="打赏记录列表" v-loading="loading">
      <p v-if="!loading&&!records.length">暂无打赏记录</p>
      <article v-for="row in records" :key="row.id">
        <div class="header"><strong>¥{{ row.amount }}</strong><span>{{ statuses[row.status] || '待核对' }}</span></div>
        <p>订单号：{{ row.orderNo }}</p><p>实收 ¥{{ row.income }} · 服务费 ¥{{ row.fee }}</p>
        <p v-if="row.remark">留言：{{ row.remark }}</p>
        <el-button @click="show(row)">详情</el-button>
        <el-button v-if="canReverse(row)" :disabled="reversing" type="danger" plain @click="reverse(row)">{{ row.status==='REVERSAL_PENDING'?'重试冲正':'冲正' }}</el-button>
      </article>
    </section>
    <el-table v-else :data="records" v-loading="loading">
      <el-table-column prop="rewardNo" label="打赏编号" min-width="220" />
      <el-table-column prop="orderNo" label="来源订单" min-width="190" />
      <el-table-column prop="userId" label="客户ID" width="85" /><el-table-column prop="playerId" label="打手ID" width="85" />
      <el-table-column prop="amount" label="打赏金额" width="100" /><el-table-column label="支付方式" width="105"><template #default="{row}"><el-tag size="small" :type="isWechatMethod(row.paymentMethod)?'success':'info'">{{ payMethodText(row.paymentMethod) }}</el-tag></template></el-table-column><el-table-column prop="fee" label="服务费" width="90" /><el-table-column prop="income" label="打手实收" width="100" />
      <el-table-column prop="remark" label="留言" min-width="150" show-overflow-tooltip />
      <el-table-column label="状态" width="125"><template #default="{row}"><el-tag :type="statusTag(row.status)">{{ statuses[row.status] || '待核对' }}</el-tag></template></el-table-column>
      <el-table-column prop="pendingRecovery" label="待追回" width="100" /><el-table-column prop="createdAt" label="时间" min-width="170" />
      <el-table-column label="操作" width="100" :fixed="isCompact ? false : 'right'"><template #default="{row}"><el-button link @click="show(row)">详情</el-button><el-button v-if="canReverse(row)" link type="danger" :disabled="reversing" @click="reverse(row)">{{ row.status==='REVERSAL_PENDING'?'重试冲正':'冲正' }}</el-button></template></el-table-column>
    </el-table>
    <el-pagination v-model:current-page="query.pageNum" :page-size="20" :total="total" :pager-count="isCompact ? 5 : 7" :layout="isCompact?'total, prev, pager, next, jumper':'total, prev, pager, next, jumper'" @current-change="load" style="margin-top:20px" />
  </el-card><el-dialog v-model="visible" title="打赏详情" :width="isCompact?'94%':'680px'" destroy-on-close><el-descriptions v-if="selected" :column="1" border><el-descriptions-item v-for="(label,key) in detailFields" :key="key" :label="label">{{ selected[key] ?? '-' }}</el-descriptions-item></el-descriptions><p>以上余额为操作时的账目快照；管理操作记录可在系统操作日志中查询。</p></el-dialog></div>
</template>
<script setup>
import { useResponsive } from '@/utils/responsive'
import {ref,reactive,onMounted} from 'vue'
import {ElMessage,ElMessageBox} from '@/utils/confirmation-service'
import {getRewards,reverseReward} from '@/api/reward'
import {can,isDemoSession} from '@/utils/staff-permissions'
import {getToken} from '@/utils/auth'
import {sameStaffSession} from '@/utils/staff-session'
const reversing=ref(false)
let sequence=0
const { isCompact } = useResponsive()

const query=reactive({pageNum:1,pageSize:20,userId:'',playerId:'',orderNo:'',status:''}),dates=ref([]),records=ref([]),total=ref(0),loading=ref(false),visible=ref(false),selected=ref(null)
const statuses={PAID:'已到账',REVERSAL_PENDING:'待追回',REVERSAL_REFUNDING:'原路退款中',REVERSAL_REFUND_FAILED:'退款失败',REVERSED:'已冲正'}
const isWechatMethod=m=>!!m&&String(m).toUpperCase()!=='BALANCE'
const payMethodText=m=>isWechatMethod(m)?'微信支付':'余额支付'
const statusTag=s=>s==='REVERSAL_PENDING'||s==='REVERSAL_REFUNDING'?'warning':s==='REVERSAL_REFUND_FAILED'?'danger':s==='REVERSED'?'info':'success'
const detailFields={rewardNo:'打赏编号',orderNo:'来源订单',paymentMethod:'支付方式',userId:'客户ID',playerId:'打手ID',amount:'打赏金额',feePercent:'服务费比例（%）',fee:'服务费',income:'打手实收',remark:'打赏留言',userBalanceBefore:'客户打赏前余额',userBalanceAfter:'客户打赏后余额',playerBalanceBefore:'打手到账前余额',playerBalanceAfter:'打手到账后余额',reversalUserBalanceBefore:'客户冲正前余额',reversalUserBalanceAfter:'客户冲正后余额',reversalPlayerBalanceBefore:'打手冲正前余额',reversalPlayerBalanceAfter:'打手冲正后余额',pendingRecovery:'待追回金额',reversalReason:'冲正原因',reversalAdminId:'冲正管理员',reversedAt:'冲正完成时间',createdAt:'打赏时间'}
onMounted(load)
function search(){query.pageNum=1;load()}
async function load(){
  const seq=++sequence,token=getToken();loading.value=true
  try{const {data}=await getRewards({...query,startDate:dates.value?.[0],endDate:dates.value?.[1]})
    if(seq===sequence&&sameStaffSession(token,getToken())){records.value=data.records;total.value=data.total}
  }finally{if(seq===sequence)loading.value=false}
}
function show(row){selected.value=row;visible.value=true}
const canReverse=row=>can('finance.manage')&&!isDemoSession()&&['PAID','REVERSAL_PENDING','REVERSAL_REFUND_FAILED'].includes(row.status)
// 冲正确认后再次核对操作会话和资金权限；待追回不视为已扣回打手收益。
async function reverse(row){
  if(reversing.value||!canReverse(row))return
  const token=getToken();reversing.value=true
  try{
    let reason
    try{const result=await ElMessageBox.prompt(`退回客户 ¥${row.amount}，扣回打手实收 ¥${row.income}。请输入原因。`,'异常打赏冲正',{inputType:'textarea',inputValidator:v=>!!v?.trim()&&v.trim().length<=200||'请输入1～200字原因',confirmButtonText:'确认冲正'});reason=result.value.trim()}catch{return}
    if(!sameStaffSession(token,getToken())||!can('finance.manage')||isDemoSession())return
    const {data}=await reverseReward(row.id,reason)
    if(!sameStaffSession(token,getToken()))return
    if(data.status==='REVERSAL_PENDING')ElMessage.warning('已记录待追回，未发生扣款')
    else if(data.status==='REVERSAL_REFUNDING')ElMessage.success('已扣回打手收益，正在发起微信原路退款')
    else if(data.status==='REVERSED')ElMessage.success('冲正完成')
    else ElMessage.warning('冲正结果待核对')
    await load()
  }finally{reversing.value=false}
}
</script>
<style scoped>.header{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px}
.compact-records{display:grid;gap:12px;min-width:0}
.compact-records article{padding:12px;border:1px solid var(--el-border-color);border-radius:var(--el-border-radius-base);overflow-wrap:anywhere}
.compact-records p{margin:6px 0}
:deep(.el-descriptions__content){overflow-wrap:anywhere}
@media(max-width:768px){.search-form :deep(.el-form-item){display:flex;margin-right:0}.search-form :deep(.el-form-item__content),.search-form :deep(.el-range-editor){min-width:0;max-width:100%}}
</style>
