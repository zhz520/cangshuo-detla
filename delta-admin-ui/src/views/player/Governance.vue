<template><el-card :aria-busy="busy"><template #header><div class="toolbar"><strong>{{title}}</strong><el-button @click="load">刷新</el-button><el-button v-if="kind==='invitations'" type="primary" @click="inviteVisible=true">新增邀请链接</el-button></div></template>
<LoadFeedback :shape="rows.length ? undefined : 'list'" :loading="busy" label="记录" />
<template v-if="kind==='invitations'"><el-alert title="链接绑定创建人作为推荐人。设备限制以浏览器设备标识为依据；清理存储或更换浏览器会改变标识，疑似重复注册仍需人工审核。" :closable="false"/><el-table :data="rows"><el-table-column prop="name" label="链接名称" min-width="160"/><el-table-column prop="referrer_id" label="推荐人ID"/><el-table-column prop="registrations" label="注册数"/><el-table-column label="一机限制"><template #default="{row}">{{row.one_device?'开启':'关闭'}}</template></el-table-column><el-table-column prop="expires_at" label="有效期至" min-width="180"/><el-table-column label="操作" min-width="240"><template #default="{row}"><el-button link @click="copyInvite(row)">获取注册链接</el-button><el-button link @click="toggle(row)">{{row.enabled?'停用':'启用'}}</el-button></template></el-table-column></el-table></template>
<div v-if="route.query.taskId" style="margin-bottom:10px">已定位待办 <el-button link @click="router.replace({query:{}})">查看全部记录</el-button></div>
<template v-if="kind==='revisions'"><el-alert title="文本违规规则始终生效。图片/语音可自动检测或直接人工审核；自动服务未配置或不可用时转人工。人工审核通过前，公开资料保持原样。" :closable="false"/><el-table :data="rows"><el-table-column prop="nickname" label="打手" min-width="140"/><el-table-column label="状态" min-width="130"><template #default="{row}">{{status[row.status]||row.status}}</template></el-table-column><el-table-column prop="risk_reason" label="检测/审核状态" min-width="250"/><el-table-column prop="review_note" label="审核备注" min-width="150"/><el-table-column label="操作" min-width="180"><template #default="{row}"><el-button link @click="preview(row)">查看资料</el-button><el-button v-if="row.status==='PENDING_SYSTEM'" link @click="recheck(row)">重新检测</el-button><el-button v-if="row.status==='PENDING_REVIEW'" link type="primary" @click="review(row)">审核</el-button></template></el-table-column></el-table></template>
<template v-if="kind==='privacy'"><el-table :data="rows"><el-table-column prop="user_id" label="用户ID"/><el-table-column prop="nickname" label="用户"/><el-table-column label="申请类型"><template #default="{row}">{{row.kind==='CLOSE_ACCOUNT'?'注销账号':'删除实名资料'}}</template></el-table-column><el-table-column prop="status" label="状态"/><el-table-column prop="note" label="申请说明" min-width="160"/><el-table-column prop="review_note" label="审核说明" min-width="160"/><el-table-column label="操作"><template #default="{row}"><el-button v-if="row.status==='PENDING'" link @click="privacyReview(row)">处理申请</el-button></template></el-table-column></el-table></template>
<template v-if="kind==='shifts'"><el-alert title="客服可以操作自己的上下班，并在打手管理中让打手下班；不能替打手上班。" :closable="false"/><el-table :data="rows"><el-table-column prop="nickname" label="员工"/><el-table-column label="状态"><template #default="{row}">{{row.online?'上班中':'已下班'}}</template></el-table-column><el-table-column label="操作"><template #default="{row}"><el-button v-if="Number(row.id)===Number(me.adminId)||me.role==='admin'" link @click="shift(row)">{{row.online?'下班':'上班'}}</el-button></template></el-table-column></el-table></template>
<el-dialog v-model="inviteVisible" title="创建入驻邀请" width="560px"><el-form label-position="top"><el-form-item label="链接名称"><el-input v-model="invite.name" maxlength="100"/></el-form-item><el-form-item label="有效期至（可留空）"><el-date-picker v-model="invite.expiresAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss"/></el-form-item><el-checkbox v-model="invite.oneDevice">每个设备仅允许一个入驻账号</el-checkbox></el-form><template #footer><el-button type="primary" :loading="saving" @click="createInvite">创建</el-button></template></el-dialog>
<el-dialog v-model="reviewVisible" title="审核主页资料" width="740px"><template v-if="selected"><div class="media-preview"><el-image v-for="url in images" :key="url" :src="url" :preview-src-list="images" fit="contain"/><audio v-if="payload.voiceUrl" :src="payload.voiceUrl" controls/></div><p><strong>{{payload.nickname}}</strong></p><p>{{payload.introduction}}</p><p class="story">{{payload.story}}</p><p>检测/审核状态：{{selected.risk_reason}}</p><el-form v-if="selected.status==='PENDING_REVIEW'" label-position="top"><el-radio-group v-model="decision.approved"><el-radio :value="true">通过并生效</el-radio><el-radio :value="false">驳回</el-radio></el-radio-group><el-form-item label="审核说明"><el-input v-model="decision.note" type="textarea" maxlength="500"/></el-form-item><el-checkbox v-if="!decision.approved" v-model="decision.violation">确认为违规内容，计入冻结阈值</el-checkbox></el-form></template><template #footer><el-button @click="reviewVisible=false">关闭</el-button><el-button v-if="selected?.status==='PENDING_REVIEW'" type="primary" :loading="saving" @click="submitReview">确认审核</el-button></template></el-dialog>
</el-card></template>
<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import {ref,reactive,computed,watch,onMounted} from 'vue'
import {useRoute,useRouter} from 'vue-router'
const router=useRouter()
import request from '@/utils/request'
import {getUserInfo} from '@/utils/auth'
import {ElMessage,ElMessageBox} from '@/utils/confirmation-service'
const props=defineProps({fixedKind:String})
const route=useRoute(),kind=computed(()=>props.fixedKind||route.meta.governance),title=computed(()=>props.fixedKind==='invitations'?'邀请链接':route.meta.title),rows=ref([]),busy=ref(false),saving=ref(false),inviteVisible=ref(false),reviewVisible=ref(false),selected=ref(null),payload=ref({}),me=getUserInfo()||{}
const invite=reactive({name:'',oneDevice:true,expiresAt:null}),decision=reactive({approved:true,note:'',violation:false})
const status={PENDING_SYSTEM:'待系统检测',PENDING_REVIEW:'待人工审核',APPROVED:'已通过',REJECTED:'已驳回'}
const images=computed(()=>[payload.value.avatar,payload.value.coverImage,...(payload.value.albumImages||[])].filter(Boolean))
let latestRead = 0
async function load() {
  const seq = ++latestRead
  busy.value = true
  try {
    const { data } = await request.get(kind.value === 'privacy' ? '/admin/privacy/requests' : '/cs/governance/' + kind.value, {params:{taskId:route.query.taskId}})
    if (seq === latestRead) rows.value = data
  } catch { /* The layout owns the read error and retry. */ }
  finally { if (seq === latestRead) busy.value = false }
}
async function createInvite(){saving.value=true;try{await request.post('/cs/governance/invitations',invite);inviteVisible.value=false;await load()}finally{saving.value=false}}
async function copyInvite(row){const {value}=await ElMessageBox.prompt('填写该客户的H5首页地址。','生成注册链接',{inputPlaceholder:'https://客户H5域名/'});let url;try{url=new URL(value);if(!['https:','http:'].includes(url.protocol))throw new Error()}catch{ElMessage.error('请输入正确的H5地址');return}const link=url.origin+url.pathname.replace(/\/$/,'')+'/#/pages-player/apply/index?invite='+row.token;try{await navigator.clipboard.writeText(link);ElMessage.success('注册链接已复制')}catch{await ElMessageBox.prompt('请复制注册链接','注册链接',{inputValue:link})}}
async function toggle(row){await request.put('/cs/governance/invitations/'+row.token,{enabled:!row.enabled});await load()}
function preview(row){selected.value=row;try{payload.value=JSON.parse(row.payload)}catch{payload.value={}};Object.assign(decision,{approved:true,note:'',violation:false});reviewVisible.value=true}
function review(row){preview(row)}
async function submitReview(){saving.value=true;try{await request.put('/cs/governance/revisions/'+selected.value.id,decision);reviewVisible.value=false;await load()}finally{saving.value=false}}
async function recheck(row){await request.post('/cs/governance/revisions/'+row.id+'/recheck');await load()}
// 区分驳回和关闭弹窗；批准注销须由服务端判断未完成业务和余额等阻断条件。
async function privacyReview(row){const {value}=await ElMessageBox.prompt('填写处理说明。批准注销将清除个人资料并撤销登录；未完成业务或余额会阻止注销。','处理隐私申请',{inputPattern:/.+/,inputErrorMessage:'请填写说明'});let approved=true;try{await ElMessageBox.confirm('批准此申请？','审核决定',{confirmButtonText:'批准',cancelButtonText:'驳回',distinguishCancelAndClose:true})}catch(action){if(action==='close')return;approved=false}await request.put('/admin/privacy/requests/'+row.id,{approved,note:value});await load()}
async function shift(row){await request.put('/cs/governance/shifts/'+row.id,{online:!row.online});await load()}
watch([kind,()=>route.query.taskId],load,{immediate:true})
</script>
<style scoped>.toolbar{display:flex;align-items:center;gap:12px;flex-wrap:wrap}.toolbar strong{margin-right:auto}.el-alert{margin-bottom:18px}.media-preview{display:flex;gap:12px;flex-wrap:wrap}.media-preview .el-image{width:130px;height:130px}.media-preview audio{max-width:100%}.story{white-space:pre-wrap}.el-date-editor{max-width:100%}</style>
