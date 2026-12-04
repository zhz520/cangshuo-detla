<script setup lang="ts">
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import PublicUserLink from '../../shared/PublicUserLink.vue'
import { orderStatusLabel } from '../order/order-tabs'
import { memberStatusLabel } from './member-status'
import UiIcon from '../../shared/UiIcon.vue'
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed, onScopeDispose, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import { useStorefrontSite } from '../../app/site'
import { useScopedResource } from '../../shared/useScopedResource'
import RewardRecords from '../order/RewardRecords.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MediaImage from '../../shared/MediaImage.vue'
import { profile,workOrder,progress,actOrder,actMember,type Member,type OrderAction } from './api'
import PlayerAcceptControl from './PlayerAcceptControl.vue'
import { uploadPlayerImage } from './finance'
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'
const route=useRoute(), session=useSession(), {data:site}=useStorefrontSite()
onScopeDispose(session.observeAccount('player'))
const cooperationEnabled=computed(()=>site.value?.order_cooperation_enabled!=='false')
const id=String(route.params.id)
const scope=()=>session.tokens.player && ['player-order','player-progress'].includes(String(route.name)) && String(route.params.id)===id ? session.tokens.player : ''
const {data,pending,error,reload}=useScopedResource(scope,async signal=>{
  const token=session.tokens.player
  const [order,player]=await Promise.all([workOrder(token,id,signal),profile(token,signal)])
  const isPrimary=player.id!=null && order.playerId!=null && String(order.playerId)===String(player.id)
  const held=isPrimary || order.teammates?.some(m=>String(m.playerId)===String(player.id)&&m.status==='ACCEPTED')
  return {order,player,isPrimary,held}
})
const offer=computed(()=> data.value?.order.status==='PAID' || (data.value?.isPrimary && data.value.order.status==='ASSIGNED'))
const lifecycleIndex=computed(()=>{
  const s=data.value?.order.status
  if(s==='IN_PROGRESS')return 2
  if(s==='COMPLETED'||s==='CONFIRMED'||s==='REVIEWED')return 3
  if(s==='ACCEPTED'||s==='WAITING_TEAMMATE')return 1
  return 0
})
const lifecycleSteps=['接单确认','服务准备','服务进行','订单完结'] as const
// 仅在已归属的履约视图展示客户下单资料；大厅和待接指派不展示这些字段。
const displayedFields=computed(()=>{
  if(!data.value?.held||offer.value)return []
  let value=data.value.order.extraFields
  if(typeof value==='string'){try{value=JSON.parse(value)}catch{return []}}
  return value && typeof value==='object' && !Array.isArray(value)
    ?Object.entries(value).filter(([key,entry])=>key.length<=64&&typeof entry==='string').slice(0,50) as Array<[string,string]>
    :[]
})
const copyNotice=ref(''), copiedKey=ref('')
let copyTimer:ReturnType<typeof setTimeout>|undefined
async function copy(value:string,label:string,key=''){
  clearTimeout(copyTimer)
  try {
    await navigator.clipboard.writeText(value)
    copyNotice.value=label+'已复制'
    copiedKey.value=key||label
    copyTimer=setTimeout(()=>{copiedKey.value='';copyNotice.value=''},2200)
  }
  catch { copyNotice.value='无法访问剪贴板，请长按内容复制' }
}
const canManageTeam=computed(()=>data.value?.isPrimary && ['ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS'].includes(data.value.order.status))
const teamHasRoom=computed(()=>{
  const team=data.value?.order.teammates ?? []
  return team.filter(m=>m.status==='ACCEPTED'||(m.status==='INVITED'&&!m.replacesParticipantId)).length <
    Math.max(1,Number(data.value?.order.requiredPlayerCount ?? 1)-1)
})
const history=useScopedResource(()=>data.value?.held && !offer.value ? scope() : '', s=>progress(session.tokens.player,id,s))
type DecisionAction = 'start'|'complete'|'reject-assign'|'replace-self'|'replace-all'
const busy=ref(false), issue=ref(''), confirmed=ref<DecisionAction>(), member=ref<{ item:Member; action:'remove'|'revoke' }>()
const actionTrigger=ref<HTMLElement|null>(null)
const note=ref(''), reason=ref('')
const progressImages=ref<string[]>([]), completeImages=ref<string[]>([]),uploading=ref(false)
const quickProgress=['已上号准备开打','进度过半，顺利推进中','即将完单，请准备确认'] as const
const quickRejectReasons=['时间冲突','暂无法上号','排期已满'] as const
let generation=0
watch(scope,()=>{generation++;note.value='';reason.value='';confirmed.value=undefined;member.value=undefined;issue.value='';copyNotice.value='';copiedKey.value='';progressImages.value=[];completeImages.value=[];busy.value=false;uploading.value=false},{flush:'sync'})
onScopeDispose(()=>{generation++;clearTimeout(copyTimer)})
async function accepted(success:boolean,message:string){
  if(!scope())return
  if(!success)issue.value=message
  await reload()
}
async function mutate(action:OrderAction, body:object={}) {
  if(uploading.value || (action==='progress' && !note.value.trim() && !progressImages.value.length) || (action==='complete'&&!completeImages.value.length)) return
  await run(token=>actOrder(token,id,action,body))
}
function images(value?:string){
  return (value??'').split(',').filter(url=>/^\/file\/[a-zA-Z0-9/_\-.]+$/.test(url)&&!url.includes('..')).slice(0,9)
}
async function upload(dest:'progress'|'complete',event:Event){
  const input=event.target as HTMLInputElement,files=Array.from(input.files??[]),token=scope()
  input.value=''
  if(!token || uploading.value || busy.value || !files.length || !data.value?.isPrimary || data.value.order.status!=='IN_PROGRESS')return
  const target=dest==='progress'?progressImages:completeImages, mine=generation
  uploading.value=true;issue.value=''
  try{
    for(const f of files.slice(0,6-target.value.length)){
      const url=await uploadPlayerImage(token,f)
      if(generation!==mine||scope()!==token)return
      if(images(url).length!==1 || images(url)[0]!==url)throw new Error('证明图片地址无效')
      target.value.push(url)
    }
  }catch(err){if(generation===mine)issue.value=err instanceof Error?err.message:'上传未确认'}
  finally{if(generation===mine)uploading.value=false}
}
async function run(fn:(token:string)=>Promise<unknown>) {
  const token=scope(), mine=generation
  if(!token || busy.value)return
  busy.value=true;issue.value=''
  try { await fn(token); if(generation===mine){confirmed.value=undefined;member.value=undefined;note.value='';reason.value='';progressImages.value=[];completeImages.value=[]} }
  catch(err){if(generation===mine)issue.value=err instanceof Error?err.message:'操作结果未确认'}
  finally{
    if(generation===mine)await reload()
    if(generation===mine&&data.value?.held&&!offer.value)await history.reload()
    if(generation===mine)busy.value=false
  }
}
const labels:Record<DecisionAction,string>={'reject-assign':'拒绝指派',start:'开始服务',complete:'提交完单','replace-self':'申请替换自己','replace-all':'申请替换全队'}
// 按主打手或已接邀队友的身份及当前状态决定可确认的动作，不能替代后端履约校验。
function canDecide(action:DecisionAction){
  const row=data.value
  if(!row||!scope())return false
  const status=row.order.status
  switch(action){
    case 'start':return row.isPrimary && ['ACCEPTED','WAITING_TEAMMATE'].includes(status)
    case 'complete':return row.isPrimary && status==='IN_PROGRESS'
    case 'reject-assign':return row.isPrimary && status==='ASSIGNED'
    case 'replace-self':return !!row.held && ['ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS'].includes(status)
    case 'replace-all':return canManageTeam.value===true
  }
}
function eligibleMember(item:Member,action:'remove'|'revoke'){
  return canManageTeam.value && data.value?.order.teammates?.some(m=>String(m.id)===String(item.id) &&
    String(m.playerId)===String(item.playerId) && m.status===(action==='remove'?'ACCEPTED':'INVITED'))
}
// A lost write response can still mean success. Reconcile against the fresh read before offering a retry.
watch(data,()=>{
  if((confirmed.value&&!canDecide(confirmed.value))||(member.value&&!eligibleMember(member.value.item,member.value.action))){
    confirmed.value=undefined;member.value=undefined;reason.value='';completeImages.value=[]
    if(data.value)issue.value='订单或队友状态已更新，请核对当前详情。'
  }
},{flush:'sync'})
const promptOpen=computed(()=>!!confirmed.value||!!member.value)
const promptDescription=computed(()=>[
  '订单：'+(data.value?.order.orderNo||id),data.value?.order.productName||'服务订单',
  ...(member.value?[member.value.item.nickname||'协同队友',memberStatusLabel(member.value.item.status)]:[]),
].join(' · '))
const promptTitle=computed(()=>{
  if(member.value)return (member.value.action==='remove'?'移除队友':'撤回邀请')+'？'
  return (labels[confirmed.value!]??'确认操作')+'？'
})
const promptActionLabel=computed(()=>{
  if(member.value)return member.value.action==='remove'?'确认移除':'确认撤回'
  return '确认'+(labels[confirmed.value!]??'操作')
})
const promptActionDisabled=computed(()=>{
  if(confirmed.value==='reject-assign'||member.value?.action==='remove')return !reason.value.trim()
  if(confirmed.value==='complete')return !completeImages.value.length
  return !confirmed.value&&!member.value
})
function openAction(action:DecisionAction,event:MouseEvent){
  if(busy.value||!canDecide(action))return
  actionTrigger.value=event.currentTarget instanceof HTMLElement?event.currentTarget:null
  member.value=undefined;confirmed.value=action;issue.value=''
}
function openMember(item:Member,action:'remove'|'revoke',event:MouseEvent){
  if(busy.value||!eligibleMember(item,action))return
  actionTrigger.value=event.currentTarget instanceof HTMLElement?event.currentTarget:null
  confirmed.value=undefined;member.value={item,action};issue.value='';reason.value=''
}
function dismissPrompt(){
  if(busy.value)return
  confirmed.value=undefined;member.value=undefined;issue.value=''
}
async function submitPrompt(){
  if(promptActionDisabled.value || busy.value || uploading.value || pending.value)return
  if(confirmed.value){
    const action=confirmed.value
    if(!canDecide(action))return
    const body=action==='reject-assign'?{reason:reason.value}:action==='complete'?{images:completeImages.value.join(',')}:{}
    await mutate(action,body)
    return
  }
  const choice=member.value
  const token=scope()
  if(choice&&token&&eligibleMember(choice.item,choice.action))await run(t=>actMember(t,id,choice.item.id,choice.action,reason.value))
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <LoadFeedback :pending="pending" :error="error" @retry="reload" />
  <template v-if="data && session.tokens.player">
    <header v-if="route.name==='player-progress' && data.held && !offer" class="card progress-banner">
      <div class="progress-banner-top">
        <strong>{{ data.order.productName || '服务订单' }}</strong>
        <span class="status-badge">{{ orderStatusLabel(data.order.status) }}</span>
      </div>
      <RouterLink class="button back-detail-btn" :to="{name:'player-order',params:{id}}">查看接单详情</RouterLink>
    </header>

    <article v-else class="card stack order-hero">
      <div v-if="!offer" class="stepper" role="list" aria-label="订单进度阶段">
        <div v-for="(label, idx) in lifecycleSteps" :key="label" class="step-node" :class="{ done: idx < lifecycleIndex, current: idx === lifecycleIndex }" role="listitem">
          <span class="step-dot"><UiIcon v-if="idx < lifecycleIndex" name="ui-check" :size="12"/><span v-else>{{ idx + 1 }}</span></span>
          <small>{{ label }}</small>
        </div>
      </div>

      <header class="order-head">
        <div class="order-title-row">
          <h2 class="title">{{ data.order.productName || '服务订单' }}</h2>
          <span class="status-badge">状态 · {{ orderStatusLabel(data.order.status) }}</span>
        </div>
        <div v-if="data.order.orderNo" class="order-no-row">
          <span class="muted">{{ data.order.orderNo }}</span>
          <button type="button" class="mini-copy" @click="copy(data.order.orderNo,'订单号','orderNo')">
            <UiIcon :name="copiedKey==='orderNo'?'ui-check':'svc-copy'" :size="13"/>
            <span>复制单号</span>
          </button>
        </div>
        <span v-if="data.order.specInfo" class="spec-pill">{{ data.order.specInfo }}</span>
        <MembershipBadge :tier="data.order.customerMembership" show-name />
      </header>

      <div v-if="data.order.amount!=null || data.order.settleAmount!=null" class="money-grid">
        <div v-if="data.order.amount!=null" class="money-cell">
          <small>订单金额</small>
          <strong class="price">¥{{ data.order.amount }}</strong>
        </div>
        <div v-if="data.order.settleAmount!=null" class="money-cell highlight">
          <small>预计结算</small>
          <strong class="price">¥{{ data.order.settleAmount }}</strong>
        </div>
      </div>

      <div v-if="data.held && !offer" class="buyer-card">
        <div class="buyer-head">
          <PublicUserLink v-if="data.order.userNickname || data.order.userId" class="buyer-id" :identity="data.order">
            <AvatarImage :src="data.order.userAvatar" class="buyer-avatar" /><span>{{ data.order.userNickname ? '下单用户：'+data.order.userNickname : '下单用户' }}</span>
          </PublicUserLink>
          <span v-else class="buyer-id"><UiIcon name="svc-user" :size="17"/>客户交付信息</span>
          <RouterLink v-if="data.isPrimary" class="button chat-user-btn" :to="{name:'player-conversation-by-order',params:{id}}">
            <UiIcon name="ui-chat" :size="15"/>联系下单用户
          </RouterLink>
        </div>
        <div class="field-rows" v-if="displayedFields.length">
          <div class="field-row" v-for="[name,value] in displayedFields" :key="name">
            <div class="field-copy"><small>{{ name }}</small><strong>{{ value }}</strong></div>
            <button type="button" class="mini-copy" @click="copy(value,name,name)">
              <UiIcon :name="copiedKey===name?'ui-check':'svc-copy'" :size="13"/>
              <span>复制 {{ name }}</span>
            </button>
          </div>
        </div>
        <div class="field-rows" v-else-if="data.order.gameAccount || data.order.contact || data.order.remark">
          <div v-if="data.order.gameAccount" class="field-row">
            <div class="field-copy"><small>游戏账号</small><strong>{{ data.order.gameAccount }}</strong></div>
          </div>
          <div v-if="data.order.contact" class="field-row">
            <div class="field-copy"><small>联系信息</small><strong>{{ data.order.contact }}</strong></div>
          </div>
          <div v-if="data.order.remark" class="field-row">
            <div class="field-copy"><small>备注</small><strong>{{ data.order.remark }}</strong></div>
          </div>
        </div>
      </div>

      <div class="action-hub">
        <PlayerAcceptControl v-if="offer" :id="id" :token="session.tokens.player" :disabled="busy"
          @busy="busy=$event" @resolved="accepted" />
        <button v-if="canDecide('start')" aria-haspopup="dialog" class="button primary hub-main" :disabled="busy" @click="openAction('start',$event)">开始服务</button>
        <button v-if="canDecide('complete')" aria-haspopup="dialog" class="button primary hub-main" :disabled="busy" @click="openAction('complete',$event)">提交完单</button>
        <div v-if="canDecide('reject-assign') || canDecide('replace-self') || canManageTeam" class="hub-sub">
          <button v-if="canDecide('reject-assign')" aria-haspopup="dialog" class="button" :disabled="busy" @click="openAction('reject-assign',$event)">拒绝指派</button>
          <button v-if="canDecide('replace-self')" aria-haspopup="dialog" class="button" :disabled="busy" @click="openAction('replace-self',$event)">申请替换自己</button>
          <button v-if="canDecide('replace-all')" aria-haspopup="dialog" class="button" :disabled="busy" @click="openAction('replace-all',$event)">申请替换全队</button>
        </div>
      </div>
      <ConfirmPrompt :open="promptOpen" :title="promptTitle" :description="promptDescription" :action-label="promptActionLabel"
        :action-disabled="pending || promptActionDisabled" :busy="busy || uploading" :error="issue"
        :return-focus="actionTrigger" @confirm="submitPrompt" @dismiss="dismissPrompt">
        <template v-if="member">
          <label v-if="member.action==='remove'" class="control">移除原因<input v-model.trim="reason" maxlength="200"></label>
        </template>
        <template v-else-if="confirmed==='reject-assign'">
          <label class="control">拒绝原因<input v-model.trim="reason" placeholder="填写拒绝原因" maxlength="200"></label>
          <div class="chip-rail">
            <button v-for="chip in quickRejectReasons" :key="chip" type="button" class="quick-chip" @click="reason=chip">{{ chip }}</button>
          </div>
        </template>
        <template v-else-if="confirmed==='complete'">
          <label class="upload-tile">
            <UiIcon name="ui-image" :size="20"/>
            <span>完单凭证（{{ completeImages.length }}/6）</span>
            <input type="file" multiple accept="image/jpeg,image/png,image/webp" :disabled="busy||uploading||completeImages.length>=6" @change="upload('complete',$event)">
          </label>
          <div v-if="completeImages.length" class="thumb-grid">
            <div v-for="(url,i) in completeImages" :key="i" class="thumb-item">
              <MediaImage :src="url" alt="完单凭证" class="thumb-img"/>
              <button type="button" class="button thumb-del" :disabled="busy||uploading" @click="completeImages.splice(i,1)">移除完单凭证 {{ i+1 }}</button>
            </div>
          </div>
        </template>
      </ConfirmPrompt>
    </article>

    <section v-if="route.name!=='player-progress' && ((canManageTeam && cooperationEnabled) || data.order.teammates?.length)" class="card stack team-card">
      <div class="heading">
        <h2>协同打手</h2>
        <RouterLink v-if="canManageTeam && cooperationEnabled && teamHasRoom" class="button invite-btn" :to="{name:'team-candidates',params:{id}}"><UiIcon name="svc-users" :size="16"/>邀请队友</RouterLink>
      </div>
      <div v-for="item in data.order.teammates" :key="item.id" class="member-row">
        <p class="member-label">{{ item.nickname || '队友' }} · {{ memberStatusLabel(item.status) }}</p>
        <div class="member-ops" v-if="canManageTeam && (item.status==='ACCEPTED' || item.status==='INVITED')">
          <RouterLink v-if="item.status==='ACCEPTED' && cooperationEnabled" class="button pill-op" :to="{name:'team-candidates',params:{id},query:{ replace:item.playerId, member:item.id }}">更换队友</RouterLink>
          <button v-if="eligibleMember(item,'remove')" aria-haspopup="dialog" class="button pill-op" :disabled="busy" @click="openMember(item,'remove',$event)">移除队友</button>
          <button v-if="eligibleMember(item,'revoke')" aria-haspopup="dialog" class="button pill-op" :disabled="busy" @click="openMember(item,'revoke',$event)">撤回邀请</button>
        </div>
      </div>
    </section>

    <RewardRecords v-if="data.isPrimary&&route.name==='player-order'&&['CONFIRMED','COMPLETED','REVIEWED','REFUNDED','ARBITRATED'].includes(data.order.status)" role="player" :token="session.tokens.player" :order-id="id"/>
    <section v-if="data.held && !offer" class="card stack progress-card">
      <div class="heading">
        <h2>服务进度</h2>
        <RouterLink v-if="route.name==='player-order'" class="button pill-op" :to="{name:'player-progress',params:{id}}">查看进度<UiIcon name="ui-next" :size="14"/></RouterLink>
      </div>
      <form v-if="data.isPrimary && data.order.status==='IN_PROGRESS'" class="stack progress-composer" @submit.prevent="mutate('progress',{content:note.trim(),images:progressImages.join(',')})">
        <label class="control">进度说明<input v-model="note" placeholder="输入服务进度或点选下方快捷模版" maxlength="2000"></label>
        <div class="chip-rail">
          <button v-for="tpl in quickProgress" :key="tpl" type="button" class="quick-chip" @click="note=tpl">{{ tpl }}</button>
        </div>
        <label class="upload-tile">
          <UiIcon name="ui-image" :size="19"/>
          <span>进度图片（{{ progressImages.length }}/6）</span>
          <input type="file" multiple accept="image/jpeg,image/png,image/webp" :disabled="busy||uploading||progressImages.length>=6" @change="upload('progress',$event)">
        </label>
        <div v-if="progressImages.length" class="thumb-grid">
          <div v-for="(url,i) in progressImages" :key="i" class="thumb-item">
            <MediaImage :src="url" alt="待上传进度图片" class="thumb-img"/>
            <button type="button" class="button thumb-del" :disabled="busy||uploading" @click="progressImages.splice(i,1)">移除进度图片 {{ i+1 }}</button>
          </div>
        </div>
        <button class="button primary update-btn" type="submit" :disabled="busy || uploading || (!note.trim() && !progressImages.length)">更新进度</button>
      </form>
      <LoadFeedback :pending="history.pending.value" :error="history.error.value" :empty="history.data.value?.length===0" @retry="history.reload" />
      <div v-if="history.data.value?.length" class="timeline">
        <article v-for="item in history.data.value" :key="item.id" class="timeline-item">
          <span class="tl-dot" aria-hidden="true"></span>
          <div class="tl-body">
            <p class="tl-text">{{ item.content || item.type }}</p>
            <p v-if="item.createdAt" class="muted tl-time">{{ item.createdAt }}</p>
            <div v-if="images(item.images).length" class="tl-photos">
              <MediaImage v-for="url in images(item.images)" :key="url" :src="url" alt="服务进度图片" class="tl-img" />
            </div>
          </div>
        </article>
      </div>
    </section>
  </template>
  <p v-if="copyNotice" class="copy-toast" role="status">{{ copyNotice }}</p>
  <p v-if="issue && !promptOpen" role="alert">{{ issue }}</p>
</template>
<style scoped>
.card { overflow-wrap: anywhere; border-radius: var(--ui-radius-lg); }
.progress-banner { display: grid; gap: var(--ui-space-3); }
.progress-banner-top { display: flex; align-items: center; justify-content: space-between; gap: var(--ui-space-2); }
.back-detail-btn { border-radius: var(--ui-radius-pill); }
.stepper { display: grid; grid-template-columns: repeat(4,minmax(0,1fr)); gap: 6px; padding: 10px 8px; border-radius: 14px; background: var(--ui-subtle); }
.step-node { display: grid; justify-items: center; gap: 5px; text-align: center; color: var(--muted); }
.step-node.done, .step-node.current { color: var(--text); font-weight: 600; }
.step-dot { width: 22px; height: 22px; border-radius: 50%; display: grid; place-items: center; background: var(--surface); font-size: .72rem; font-weight: 700; color: var(--muted); }
.step-node.current .step-dot { background: var(--accent); color: var(--on-accent); box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 16%, transparent); }
.step-node.done .step-dot { background: var(--accent); color: var(--on-accent); }
.step-node small { font-size: .72rem; line-height: 1.2; }
.order-head { display: grid; gap: 6px; }
.order-title-row { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; }
.order-title-row h2 { font-size: 1.15rem; font-weight: 700; }
.status-badge { flex: none; padding: 4px 10px; border-radius: var(--ui-radius-pill); background: var(--accent); color: var(--on-accent); font-size: .75rem; font-weight: 600; }
.order-no-row { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; font-size: .8125rem; }
.mini-copy {
  display: inline-flex; align-items: center; gap: 4px; min-height: 28px; padding: 3px 10px;
  border: 0; border-radius: var(--ui-radius-pill); background: var(--ui-subtle); color: var(--text);
  font-size: .75rem; font-weight: 550;
}
.spec-pill { justify-self: start; padding: 4px 10px; border-radius: var(--ui-radius-pill); background: var(--ui-subtle); color: var(--text); font-size: .78rem; }
.money-grid { display: grid; grid-template-columns: repeat(auto-fit,minmax(120px,1fr)); gap: var(--ui-space-2); }
.money-cell { display: grid; gap: 3px; padding: 12px 14px; border-radius: 14px; background: var(--ui-subtle); }
.money-cell.highlight { background: var(--accent); color: var(--on-accent); }
.money-cell small { font-size: .75rem; opacity: .75; }
.money-cell .price { font-size: 1.2rem; font-weight: 750; }
.buyer-card { display: grid; gap: var(--ui-space-2); padding: 12px 14px; border-radius: 14px; background: var(--ui-subtle); }
.buyer-head { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.buyer-id { display: inline-flex; align-items: center; gap: 6px; font-size: .875rem; font-weight: 600; }
.buyer-avatar { width: 2rem; aspect-ratio: 1; flex: none; border-radius: var(--ui-radius-pill); }
.chat-user-btn { min-height: 36px; padding: 5px 12px; border-radius: var(--ui-radius-pill); background: var(--surface); font-size: .8125rem; }
.field-rows { display: grid; gap: 8px; }
.field-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; padding: 8px 10px; border-radius: 10px; background: var(--surface); }
.field-copy { display: grid; gap: 1px; min-width: 0; }
.field-copy small { font-size: .72rem; color: var(--muted); }
.field-copy strong { font-size: .875rem; font-weight: 600; overflow-wrap: anywhere; }
.action-hub { display: grid; gap: var(--ui-space-2); }
.hub-main, .action-hub :deep(> button.primary) { width: 100%; border-radius: var(--ui-radius-pill); min-height: 46px; }
.hub-sub { display: grid; grid-template-columns: repeat(auto-fit,minmax(120px,1fr)); gap: var(--ui-space-2); }
.hub-sub .button { min-height: 40px; border-radius: var(--ui-radius-pill); font-size: .8125rem; }
.chip-rail { display: flex; flex-wrap: wrap; gap: 6px; }
.quick-chip { border: 0; border-radius: var(--ui-radius-pill); padding: 6px 12px; background: var(--surface); color: var(--text); font-size: .78rem; font-weight: 500; }
.upload-tile {
  position: relative; overflow: hidden; display: flex; align-items: center; justify-content: center; gap: 8px;
  min-height: 48px; padding: 8px 12px; border-radius: 14px; border: 1.5px dashed var(--line);
  background: var(--surface); color: var(--text); font-size: .875rem; font-weight: 550; cursor: pointer;
}
.upload-tile input { position: absolute; inset: 0; opacity: 0; width: 100%; cursor: pointer; }
.thumb-grid { display: grid; grid-template-columns: repeat(3,minmax(0,1fr)); gap: 8px; }
.thumb-item { display: grid; gap: 4px; }
.thumb-img { width: 100%; aspect-ratio: 1; border-radius: 10px; overflow: hidden; }
.thumb-del { min-height: 32px; padding: 2px 6px; font-size: .72rem; border-radius: var(--ui-radius-pill); }
.invite-btn, .pill-op { min-height: 34px; padding: 4px 12px; border-radius: var(--ui-radius-pill); font-size: .8125rem; }
.member-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; padding: 10px 12px; border-radius: 12px; background: var(--ui-subtle); }
.member-label { font-size: .875rem; font-weight: 600; }
.member-ops { display: flex; flex-wrap: wrap; gap: 6px; }
.member-ops .pill-op, .progress-composer input { background: var(--surface); }
.progress-composer { padding: 12px; border-radius: 14px; background: var(--ui-subtle); }
.update-btn { border-radius: var(--ui-radius-pill); min-height: 44px; }
.timeline { display: grid; gap: var(--ui-space-3); padding-inline-start: 4px; }
.timeline-item { display: grid; grid-template-columns: 14px minmax(0,1fr); gap: 10px; align-items: start; position: relative; }
.tl-dot { width: 9px; height: 9px; margin-top: 6px; border-radius: 50%; background: var(--accent); justify-self: center; }
.tl-body { display: grid; gap: 4px; min-width: 0; padding: 10px 12px; border-radius: 12px; background: var(--ui-subtle); }
.tl-text { font-size: .875rem; white-space: pre-wrap; }
.tl-time { font-size: .75rem; }
.tl-photos { display: grid; grid-template-columns: repeat(3,minmax(0,1fr)); gap: 6px; padding-top: 4px; }
.tl-img { width: 100%; aspect-ratio: 1; border-radius: 8px; overflow: hidden; }
.copy-toast { text-align: center; font-size: .8125rem; color: var(--muted); }
</style>
