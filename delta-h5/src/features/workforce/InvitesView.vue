<script setup lang="ts">
import { memberStatusLabel } from './member-status'
import AccessEntry from '../../shared/AccessEntry.vue'
import { nextTick,onScopeDispose,ref,shallowRef,watch } from 'vue'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { money } from './finance'
import { actOrder,invites,type Member } from './api'
import { useShellUnread } from '../chat/shellUnread'
import { badgeText } from '../chat/badgeSnapshot'
const {badges,reload:refreshBadges}=useShellUnread('player')
const session=useSession(), tab=ref<'received'|'sent'>('received')
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.player?JSON.stringify([session.tokens.player,tab.value]):'',
  signal=>invites(session.tokens.player,tab.value,signal))
const ratios:Record<string,string>={FIFTY_FIFTY:'五五开',FORTY_SIXTY:'四六开',THIRTY_SEVENTY:'三七开'}
function share(item:Member){
  if(item.splitType==='CUSTOM')return item.splitAmount!=null?'队友分成：'+money(item.splitAmount):'分成：自定义'
  return item.splitType && Object.hasOwn(ratios,item.splitType)?'分成：'+ratios[item.splitType]:''
}
type Choice={ member:Member; action:'accept-invite'|'reject-invite'; opener:HTMLButtonElement }
const confirm=shallowRef<Choice>(), busy=ref(false), issue=ref('')
const decision=ref<HTMLDialogElement>(),received=ref<HTMLButtonElement>()
let generation=0
function dismiss(){decision.value?.close()}
function invalidate(){
  generation++;dismiss();confirm.value=undefined;busy.value=false;issue.value=''
}
watch([()=>session.tokens.player,tab],invalidate,{flush:'sync'})
onScopeDispose(invalidate)
// Never confirm a row replaced by a list refresh. The closed dialog may keep
// its last caption through native exit; it cannot authorize a submission.
watch(data,()=>{if(decision.value?.open)dismiss()},{flush:'sync'})
async function ask(member:Member,action:Choice['action'],event:MouseEvent){
  const el=decision.value
  if(!el||el.open||busy.value||tab.value!=='received'||member.status!=='INVITED')return
  const opener=event.currentTarget
  if(!(opener instanceof HTMLButtonElement))return
  const choice={member,action,opener}
  opener.focus({preventScroll:true})
  confirm.value=choice
  await nextTick()
  if(el.isConnected&&!el.open&&confirm.value===choice&&data.value?.includes(member))el.showModal()
}
function change(to:'received'|'sent'){tab.value=to;issue.value=''}
// 只处理当前列表中的待接受邀请，操作按成员记录定位，完成后回读列表确认状态。
async function submit(){
  const chosen=confirm.value, token=session.tokens.player, mine=generation
  if(!decision.value?.open || !chosen || !token || busy.value || tab.value!=='received'
      || chosen.member.status!=='INVITED' || !data.value?.includes(chosen.member))return
  busy.value=true;issue.value='';dismiss()
  try { await actOrder(token,chosen.member.orderId,chosen.action,{memberId:chosen.member.id}); if(mine===generation)void refreshBadges() }
  catch(err){if(mine===generation)issue.value=err instanceof Error?err.message:'邀请处理未确认'}
  finally{
    if(mine===generation)await reload()
    if(mine===generation){
      busy.value=false
      await nextTick()
      if(mine===generation&&document.activeElement===document.body)
        (chosen.opener.isConnected?chosen.opener:received.value)?.focus({preventScroll:true})
    }
  }
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <template v-else>
    <div class="invite-toolbar">
      <div class="segments" role="group" aria-label="邀请方向">
      <button ref="received" class="button" :class="{primary:tab==='received'}" :aria-pressed="tab==='received'" :disabled="busy" @click="change('received')">收到的<small v-if="badges.pending('INVITE')" class="badge-count" :aria-label="'待处理邀请'+badges.pending('INVITE')+'项'">{{ badgeText(badges.pending('INVITE')) }}</small></button>
      <button class="button" :class="{primary:tab==='sent'}" :aria-pressed="tab==='sent'" :disabled="busy" @click="change('sent')">发出的</button>
      </div>
      <button class="button" :disabled="busy || pending" @click="reload">刷新</button>
    </div>
    <LoadFeedback :pending="pending && !data" :error="error" :empty="data?.length===0" @retry="reload" />
    <p v-if="issue" role="alert">{{ issue }}</p>
    <article class="card stack" v-for="item in data" :key="item.id">
      <header class="heading invite-head"><h2>{{ (tab==='received'?item.fromNickname:item.toNickname) || '协同邀请' }}</h2><strong>{{ memberStatusLabel(item.status) }}</strong></header>
      <p class="muted">订单：{{ item.orderNo || item.orderId }}</p>
      <p v-if="item.replacesParticipantId && item.status==='INVITED'">协同接替邀请</p>
      <p v-if="share(item)">{{ share(item) }}</p>
      <RouterLink v-if="tab==='sent' || item.status==='ACCEPTED'" :to="{name:'player-order',params:{id:item.orderId}}" class="button">查看订单</RouterLink>
      <div v-if="tab==='received' && item.status==='INVITED'" class="heading">
        <button class="button primary" aria-haspopup="dialog" :disabled="busy" @click="ask(item,'accept-invite',$event)">接受邀请</button>
        <button class="button" aria-haspopup="dialog" :disabled="busy" @click="ask(item,'reject-invite',$event)">拒绝邀请</button>
      </div>
    </article>
    <dialog ref="decision" class="ui-overlay-frame" data-presentation="center"
      :aria-busy="busy || undefined" aria-labelledby="invite-question" aria-describedby="invite-object">
      <template v-if="confirm">
        <header class="ui-overlay-head">
          <h2 id="invite-question" class="ui-overlay-title">{{ confirm.action==='accept-invite'?'接受邀请':'拒绝邀请' }}？</h2>
        </header>
        <div id="invite-object" class="ui-overlay-body stack">
          <p>{{ confirm.member.fromNickname || '协同邀请' }} · 订单：{{ confirm.member.orderNo || confirm.member.orderId }}</p>
          <p v-if="share(confirm.member)">{{ share(confirm.member) }}</p>
        </div>
        <footer class="ui-overlay-foot cards">
          <button type="button" class="button" autofocus @click="dismiss">取消</button>
          <button type="button" class="button primary" :disabled="busy" @click="submit">确认{{ confirm.action==='accept-invite'?'接受':'拒绝' }}</button>
        </footer>
      </template>
    </dialog>
  </template>
</template>

<style scoped>
.invite-toolbar{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:var(--ui-space-2)}
.segments{display:inline-grid;grid-template-columns:1fr 1fr;gap:var(--ui-space-1);padding:var(--ui-space-1);border-radius:var(--ui-radius-md);background:var(--surface)}
.invite-head{flex-wrap:wrap;overflow-wrap:anywhere}
.invite-head strong{font-size:.85rem}
</style>
