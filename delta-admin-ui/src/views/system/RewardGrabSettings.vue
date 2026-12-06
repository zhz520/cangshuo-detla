<template>
  <div class="page-container"><el-card v-loading="loading">
    <template #header><div class="header"><span>打赏与抢单设置</span><el-button type="primary" :loading="saving" :disabled="!form||loading||!canEdit" @click="save">保存设置</el-button></div></template>
    <el-form v-if="form" :disabled="saving||!canEdit" :label-position="isCompact?'top':'right'" label-width="210px" class="rules-form">
      <h3>打赏规则</h3>
      <el-form-item label="开启打赏"><el-switch v-model="form.rewardEnabled" /></el-form-item>
      <el-form-item label="允许打赏支付方式">
        <el-checkbox-group v-model="form.paymentMethods">
          <el-checkbox value="BALANCE">余额支付</el-checkbox>
          <el-checkbox value="WECHAT">微信支付</el-checkbox>
        </el-checkbox-group>
        <div class="tip" style="margin-left:0;width:100%">至少勾选一项；开启微信支付后，需确保站点已配置微信支付渠道（公众号/H5）。</div>
      </el-form-item>
      <el-form-item label="最低打赏金额（元）"><el-input-number v-model="form.minAmount" :min="0.01" :max="10000" :precision="2" /></el-form-item>
      <el-form-item label="最高打赏金额（元）"><el-input-number v-model="form.maxAmount" :min="0.01" :max="10000" :precision="2" /></el-form-item>
      <el-form-item v-for="field in limits" :key="field.key" :label="field.label"><el-input-number v-elastic-count v-model="form[field.key]" :min="1" :max="field.max" :precision="0" /></el-form-item>
      <el-form-item label="平台打赏服务费（%）"><el-input-number v-model="form.feePercent" :min="0" :max="100" :precision="2" /><span class="tip">0 表示全额归打手</span></el-form-item>
      <h3>抢单图形验证码</h3>
      <el-form-item label="验证码有效期（秒）"><el-input-number v-elastic-count v-model="form.captchaSeconds" :min="30" :max="600" :precision="0" /></el-form-item>
      <el-form-item label="单个验证码最多错误次数"><el-input-number v-elastic-count v-model="form.captchaAttempts" :min="1" :max="10" :precision="0" /></el-form-item>
      <el-form-item label="刷新间隔（秒）"><el-input-number v-elastic-count v-model="form.captchaRefreshSeconds" :min="3" :max="120" :precision="0" /></el-form-item>
      <el-alert title="在打手等级分类中设置是否验证；在打手管理中设置个人例外。保存后对新请求生效。" type="info" :closable="false" />
    </el-form>
    <el-button v-else-if="!loading" @click="read">重新读取设置</el-button>
  </el-card></div>
</template>
<script setup>
import { vElasticCount } from '@/utils/elastic-count.js'
import {ref,onMounted,computed} from 'vue'
import {useResponsive} from '@/utils/responsive'
import {can,isDemoSession} from '@/utils/staff-permissions'
import {getToken} from '@/utils/auth'
import {sameStaffSession} from '@/utils/staff-session'
const {isCompact}=useResponsive()
const canEdit=computed(()=>can('system.manage')&&!isDemoSession())
import {ElMessage} from 'element-plus'
import {getRewardGrabSettings,saveRewardGrabSettings} from '@/api/reward'
const loading=ref(false),saving=ref(false),form=ref(null)
const limits=[{key:'validDays',label:'完成后可打赏天数',max:365},{key:'userDailyLimit',label:'每客户每日打赏次数',max:1000},{key:'playerDailyLimit',label:'每打手每日接收次数',max:1000},{key:'pairDailyLimit',label:'同客户对同打手每日次数',max:1000}]
onMounted(read)
async function read(){
  const token=getToken();loading.value=true
  try{const {data}=await getRewardGrabSettings();if(sameStaffSession(token,getToken()))form.value={...data,paymentMethods:Array.isArray(data?.paymentMethods)&&data.paymentMethods.length?data.paymentMethods:['BALANCE']}}
  finally{loading.value=false}
}
// 写入打赏与接单风控配置后，只在原会话回读成功时确认保存完成。
async function save(){
  if(!form.value||saving.value||loading.value||!canEdit.value)return
  const value={...form.value},token=getToken()
  if(![value.minAmount,value.maxAmount,value.feePercent,value.captchaSeconds,value.captchaAttempts,value.captchaRefreshSeconds,...limits.map(f=>value[f.key])].every(Number.isFinite))
    return ElMessage.warning('请填全金额、次数与验证码设置')
  if(value.minAmount>value.maxAmount)return ElMessage.warning('最低金额不能高于最高金额')
  if(value.rewardEnabled&&(!Array.isArray(value.paymentMethods)||!value.paymentMethods.length))return ElMessage.warning('请至少选择一种打赏支付方式')
  saving.value=true
  try{
    await saveRewardGrabSettings(value)
    if(!sameStaffSession(token,getToken()))return
    form.value=null;await read()
    if(sameStaffSession(token,getToken())&&form.value)ElMessage.success('设置已保存并回读')
  }finally{saving.value=false}
}
</script>
<style scoped>.header{display:flex;align-items:center;justify-content:space-between}.rules-form{max-width:780px}.tip{margin-left:14px;color:var(--el-text-color-secondary)}h3{margin:20px 0 24px}</style>
