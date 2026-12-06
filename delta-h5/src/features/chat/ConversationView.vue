<script setup lang="ts">
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import PublicUserLink from '../../shared/PublicUserLink.vue'
import UiIcon from '../../shared/UiIcon.vue'
import SpringStarRating from '../../shared/SpringStarRating.vue'
import SendPlaneButton from '../../shared/SendPlaneButton.vue'
import { choice as vChoice } from "../../shared/choice"
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed, nextTick, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useStorefrontSite } from '../../app/site'
import { useSession } from '../../integrations/session'
import { ApiError, positiveId } from '../../integrations/http'
import MediaImage from '../../shared/MediaImage.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { uploadPublicImage } from '../../shared/publicImage'
import { chatPublicUser, chatTargetType, endConversation, getConversation, getMessages, getOrderConversation, markRead, rateConversation, remindBySms, sendMessage, type Conversation, type Message } from './api'
import { useChatLive } from './realtime'
import { getProducts,records } from '../catalog/api'
import { getOrderList } from '../order/api'

const route=useRoute(), session=useSession()
const roomRoute=String(route.name), role=roomRoute.startsWith('player-')?'player':'user'
const byOrder=roomRoute.endsWith('-by-order')
const id=computed(() => route.name === roomRoute ? String(route.params.id) : '')
const token=()=>session.tokens[role]
import { useShellUnread } from './shellUnread'
const counts=useShellUnread(role,token)
async function readRoom(){
  if(await action((r,t,s)=>markRead(r,t,s,role),'已标记为已读'))void counts.reload()
}
const conversation=shallowRef<Conversation>(), messages=shallowRef<Message[]>([])
const ordered=computed(()=>[...messages.value].reverse())
function parseMsgTime(raw?:string){
  if(!raw)return NaN
  return Date.parse(raw.replace(' ','T'))
}
function showTimeDivider(index:number){
  const list=ordered.value, curr=list[index]
  if(!curr?.createdAt)return false
  if(index===0)return true
  const prev=list[index-1]
  const a=parseMsgTime(curr.createdAt), b=parseMsgTime(prev?.createdAt)
  if(Number.isNaN(a)||Number.isNaN(b))return curr.createdAt!==prev?.createdAt
  return Math.abs(a-b)>=300_000
}
function formatShortTime(raw?:string){
  if(!raw)return ''
  return raw.length>=16 ? raw.slice(5,16) : raw
}
function groupedWithPrev(index:number){
  if(index<=0)return false
  const list=ordered.value, curr=list[index], prev=list[index-1]
  return !!curr && !!prev && curr.senderType===prev.senderType && curr.senderType!=='SYSTEM' && !showTimeDivider(index)
}
const page=ref(0), hasOlder=ref(false), pending=ref(false), busy=ref(false)
const error=ref(''), feedback=ref(''), text=ref(''), rating=ref(5), comment=ref('')
const history=ref<HTMLElement>()
const uncertain=ref(false), reminder=ref('CS_MESSAGE_REMINDER')
const active=computed(()=>conversation.value?.status==='ACTIVE')
const target=computed(()=>chatTargetType(conversation.value))
const site=useStorefrontSite()
const canRemind=computed(()=>site.data.value?.chat_sms_remind_enabled==='true' && !site.error.value &&
  active.value && ((role==='user' && target.value==='PLAYER') || (role==='player' && target.value==='USER')))
type Intent={kind:'close'|'sms';room:string;template:string}
const intent=shallowRef<Intent>()

type CardChoice={id:string;name:string}
const chooser=ref<'PRODUCT'|'ORDER'>(), choices=shallowRef<CardChoice[]>([]),choosing=ref(false)
let current:AbortController, resolvedId='', rerun=false, failedPage=1
let debounce:ReturnType<typeof setTimeout> | undefined

function reset() {
  intent.value=undefined
  current?.abort(); clearTimeout(debounce)
  current=new AbortController(); resolvedId=''; rerun=false; failedPage=1
  conversation.value=undefined; messages.value=[]; page.value=0; hasOlder.value=false
  pending.value=false; busy.value=false; error.value=''; feedback.value=''; text.value=''; uncertain.value=false
  rating.value=5; comment.value=''; reminder.value='CS_MESSAGE_REMINDER';chooser.value=undefined;choices.value=[];choosing.value=false
  if (token() && id.value) void load(1)
}
// 按订单进入时先向服务端解析可访问的会话，再用该会话编号读取消息。
async function load(targetPage:number, quiet=false) {
  const credential=token(), entryId=id.value, signal=current.signal
  if (!credential || !entryId || signal.aborted) return
  if (pending.value) { if (targetPage===1) rerun=true; return }
  const scroller=history.value
  const atEnd=!scroller || scroller.scrollHeight-scroller.scrollTop-scroller.clientHeight<90
  const previousHeight=scroller?.scrollHeight ?? 0
  const previousTop=scroller?.scrollTop ?? 0
  pending.value=true; failedPage=targetPage
  if (!quiet) error.value=''
  let roomAuthorized=false
  try {
    const info=byOrder && !resolvedId ? await getOrderConversation(entryId,credential,signal,role)
      : await getConversation(resolvedId || entryId,credential,signal,role)
    if (signal.aborted) return
    resolvedId=positiveId(info.id); roomAuthorized=true
    const result=await getMessages(resolvedId,targetPage,credential,signal,role)
    if (signal.aborted) return
    const unique=new Map<string,Message>()
    const records=targetPage===1?[...result.records,...messages.value]:[...messages.value,...result.records]
    for(const item of records) if (!unique.has(String(item.id))) unique.set(String(item.id),item)
    conversation.value=info; messages.value=[...unique.values()]
    page.value=Math.max(page.value,targetPage); hasOlder.value=page.value<Number(result.pages)
    error.value=''
    await nextTick()
    if (!signal.aborted && history.value) {
      if(targetPage>1) history.value.scrollTop=previousTop+history.value.scrollHeight-previousHeight
      else if(atEnd) history.value.scrollTop=history.value.scrollHeight
    }
  } catch(err) {
    if (!signal.aborted) {
      const inaccessible=err instanceof ApiError && [401,403,404].includes(err.code)
      if (!roomAuthorized && (!quiet || inaccessible)) {
        conversation.value=undefined; messages.value=[]; page.value=0; hasOlder.value=false; resolvedId=''; failedPage=1
      }
      if (!quiet || inaccessible || !conversation.value) error.value=err instanceof Error?err.message:'消息读取失败'
    }
  } finally {
    if (!signal.aborted) {
      pending.value=false
      if (rerun) {rerun=false; void load(1,true)}
    }
  }
}
watch([id,token],reset,{immediate:true,flush:'sync'})
const { connected,reconnectNow }=useChatLive(role,token,(hint) => {
  if (hint && hint!==resolvedId) return
  clearTimeout(debounce)
  debounce=setTimeout(()=>void load(1,true),120)
})
onScopeDispose(()=>{current?.abort();clearTimeout(debounce)})
async function action(work:(room:string,credential:string,signal:AbortSignal)=>Promise<unknown>, ok:string, reconcile=false) {
  if (!resolvedId || !token() || busy.value) return
  const signal=current.signal
  busy.value=true; feedback.value=''
  try {
    await work(resolvedId,token(),signal)
    if (signal.aborted) return
    feedback.value=ok
    if (reconcile) void load(1)
    return true
  } catch(err) {
    if (!signal.aborted) feedback.value=err instanceof Error?err.message:'操作失败，请稍后重试'
  } finally { if(!signal.aborted) busy.value=false }
}
// 发送结果不明确时先回读会话并阻止重发，避免同一条消息被提交两次。
async function send(event?:Event) {
  const input=event?.target as HTMLInputElement | undefined, file=input?.files?.[0], body=text.value.trim()
  if (input) input.value=''
  if ((!file && (event || !body)) || !active.value || uncertain.value) return
  await action(async (room,credential,signal)=>{
    const content=file?await uploadPublicImage(role,credential,file,signal):body
    if (signal.aborted) return
    try { await sendMessage(room,file?'IMAGE':'TEXT',content,credential,role,signal) }
    catch(err) {
      if (!signal.aborted && (!(err instanceof ApiError) || err.code===0 || err.code>=500)) {
        uncertain.value=true; void load(1)
        throw new Error('未能确认消息是否发出。请先核对聊天记录，不要重复发送。')
      }
      throw err
    }
    if (!file && !signal.aborted) text.value=''
  },'已发送',true)
}
function card(content:string):CardChoice|undefined{
  try{
    const data=JSON.parse(content)
    return {id:positiveId(data.id),name:String(data.name??data.productName??'').slice(0,100)}
  }catch{return undefined}
}
async function openChooser(kind:'PRODUCT'|'ORDER'){
  if(role!=='user'||choosing.value||!active.value||!token())return
  const signal=current.signal
  chooser.value=kind;choices.value=[];choosing.value=true;feedback.value=''
  try{
    const rows=kind==='PRODUCT'
      ?records(await getProducts({},1,signal)).map(item=>({id:item.id,name:item.name}))
      :(await getOrderList(1,token(),signal)).records?.map(item=>({id:item.id,name:item.productName||item.orderNo}))
    if(!signal.aborted)choices.value=(rows??[]).filter(item=>item.id&&item.name).map(item=>({id:positiveId(item.id!),name:item.name!.slice(0,100)}))
  }catch(err){if(!signal.aborted)feedback.value=err instanceof Error?err.message:'无法加载可发送内容'}
  finally{if(!signal.aborted)choosing.value=false}
}
async function sendCard(item:CardChoice){
  const kind=chooser.value
  if(!kind||!active.value||uncertain.value)return
  await action(async(r,t,s)=>{
    try {await sendMessage(r,kind,JSON.stringify(item),t,role,s)}
    catch(err){
      if(!s.aborted&&(!(err instanceof ApiError)||err.code===0||err.code>=500)){
        uncertain.value=true;void load(1)
        throw new Error('未能确认卡片是否发出。请先核对聊天记录。')
      }
      throw err
    }
    if(!s.aborted)chooser.value=undefined
  },'已发送',true)
}
function ask(kind:Intent['kind']){
  if(!resolvedId || busy.value || !active.value)return
  if(kind==='close' ? target.value!=='CS' : !canRemind.value)return
  intent.value={kind,room:resolvedId,template:reminder.value}
}
function confirmIntent(){
  const command=intent.value
  intent.value=undefined
  if(!command || command.room!==resolvedId || !active.value || busy.value)return
  if(command.kind==='close' && target.value==='CS')void action((r,t,s)=>endConversation(r,t,role,s),'会话已结束',true)
  if(command.kind==='sms' && canRemind.value)void action(async (r,t,s)=>{
    try { await remindBySms(r,command.template,t,role,s) }
    catch(err) {
      if (!s.aborted && err instanceof ApiError && err.code===403) void site.refresh()
      throw err
    }
  },'短信提醒已提交')
}
watch([active,target,canRemind],()=>{if(intent.value && (!active.value || (intent.value.kind==='close' ? target.value!=='CS' : !canRemind.value)))intent.value=undefined},{flush:'sync'})
</script>

<template>
  <AccessEntry v-if="!token()" :to="role==='player'?{name:'player-home'}:{name:'login',query:{redirect:route.fullPath}}">登录查看聊天</AccessEntry>
  <template v-else>
    <ConfirmPrompt :open="!!intent" :title="intent?.kind==='close'?'结束这次客服会话？':'确认给对方发送短信提醒？'"
      :action-label="intent?.kind==='close'?'结束会话':'发送提醒'" @confirm="confirmIntent" @dismiss="intent=undefined" />
    <LoadFeedback :pending="pending && !conversation" :error="error" @retry="load(failedPage)" />
    <section v-if="conversation" class="thread" aria-label="聊天会话">
      <header class="chat-head">
        <div class="chat-peer">
          <span v-if="target==='CS' && !conversation.avatar" class="peer-badge" aria-hidden="true"><UiIcon name="header-headset" :size="19"/></span>
          <AvatarImage v-else class="peer-badge" :src="conversation.avatar" eager />
          <div class="peer-info">
            <h2><PublicUserLink :identity="chatPublicUser(conversation)">{{ conversation.targetName || '聊天记录' }}</PublicUserLink></h2>
            <div class="peer-sub">
              <span class="live-dot" :class="{ online: connected }" aria-hidden="true" />
              <span>{{ connected ? (active ? '在线' : '已结束') : '待重连' }}</span>
              <MembershipBadge v-if="role==='player'" :tier="conversation.customerMembership" show-name />
            </div>
          </div>
        </div>
        <div class="chat-actions">
          <button v-if="!connected" class="chat-icon-btn" type="button" aria-label="重连实时消息" title="重连实时消息" @click="reconnectNow"><UiIcon name="ui-refresh" :size="18"/></button>
          <button class="chat-icon-btn" type="button" aria-label="标为已读" title="标为已读" :disabled="busy" :aria-busy="busy || undefined" @click="readRoom"><UiIcon name="ui-check" :size="18"/></button>
          <button v-if="active && target==='CS'" class="chat-icon-btn danger" type="button" aria-label="结束会话" title="结束会话" :disabled="busy" @click="ask('close')"><UiIcon name="ui-close" :size="18"/></button>
        </div>
      </header>

      <section ref="history" class="history" aria-label="聊天记录">
        <button v-if="hasOlder" class="button history-more" type="button" :disabled="pending" @click="load(page+1)">加载更早消息</button>
        <p v-if="!messages.length" class="empty">暂无消息</p>
        <template v-for="(item, index) in ordered" :key="item.id">
          <div v-if="showTimeDivider(index)" class="time-divider"><span>{{ formatShortTime(item.createdAt) }}</span></div>
          <article class="message" :class="{ outgoing: item.senderType === role.toUpperCase(), system: item.senderType === 'SYSTEM', grouped: groupedWithPrev(index) }">
            <AvatarImage
              v-if="item.senderType !== role.toUpperCase() && item.senderType !== 'SYSTEM' && !groupedWithPrev(index)"
              class="msg-avatar"
              :src="conversation.avatar"
            />
            <span v-else-if="item.senderType !== role.toUpperCase() && item.senderType !== 'SYSTEM'" class="msg-avatar-spacer" aria-hidden="true" />
            <div class="msg-stack">
              <MediaImage v-if="item.type==='IMAGE'" class="attachment" :src="item.content" alt="聊天图片" />
              <template v-else-if="item.type==='PRODUCT'||item.type==='ORDER'">
                <RouterLink v-if="card(item.content)" class="chat-card" :to="{name:item.type==='PRODUCT'?'product':role==='player'?'player-order':'order',params:{id:card(item.content)?.id}}">
                  <span class="chat-card-icon" aria-hidden="true"><UiIcon :name="item.type==='PRODUCT'?'svc-tag':'menu-order'" :size="20"/></span>
                  <span class="chat-card-text">
                    <span class="chat-card-kind">{{ item.type==='PRODUCT'?'查看商品':'查看订单' }}</span>
                    <strong class="chat-card-name">{{ card(item.content)?.name || card(item.content)?.id }}</strong>
                    <MembershipBadge v-if="role==='player' && item.type==='ORDER'" :tier="item.customerMembership" show-name />
                  </span>
                  <UiIcon class="chat-card-next" name="ui-next" :size="16"/>
                </RouterLink>
                <p v-else class="body">{{ item.type==='PRODUCT'?'商品消息不可用':'订单消息不可用' }}</p>
              </template>
              <p v-else class="body">{{ item.content }}</p>
            </div>
          </article>
        </template>
      </section>

      <div class="chat-dock">
        <p v-if="feedback" class="dock-status" role="status">{{ feedback }}</p>
        <div v-if="uncertain" class="dock-row">
          <button class="button chat-pill" type="button" :disabled="pending" @click="load(1)">核对聊天记录</button>
          <button class="button chat-pill" type="button" @click="uncertain=false;text=''">已核对，清空输入</button>
        </div>
        <div v-if="canRemind" class="dock-row remind-row">
          <label v-if="role==='player'" class="control remind-select">短信内容
            <select v-choice v-model="reminder"><option value="CS_MESSAGE_REMINDER">消息提醒</option><option value="PLAYER_FINISH_ORDER">通知老板结单</option></select>
          </label>
          <button class="button chat-pill" type="button" :disabled="busy" @click="ask('sms')">发送短信提醒</button>
        </div>
        <form v-if="active" class="composer" @submit.prevent="send()">
          <div class="compose-line">
            <label class="control compose-field"><span class="visually-hidden">消息</span><textarea v-model="text" rows="1" placeholder="输入消息…" maxlength="4000" :disabled="busy || uncertain" /></label>
            <SendPlaneButton :disabled="busy || uncertain || !text.trim()" :busy="busy" :ready="Boolean(text.trim())" />
          </div>
          <div class="attachments" role="group" aria-label="消息附件">
            <label class="attach-icon-btn upload" title="发图片"><UiIcon name="ui-image" :size="20"/><span class="visually-hidden">发图片</span><input type="file" aria-label="发图片" accept="image/jpeg,image/png,image/webp" :disabled="busy || uncertain" @change="send($event)"></label>
            <template v-if="role==='user'">
              <button class="attach-icon-btn" type="button" aria-label="选择商品" title="选择商品" :disabled="busy||uncertain||choosing" @click="openChooser('PRODUCT')"><UiIcon name="svc-tag" :size="20"/></button>
              <button class="attach-icon-btn" type="button" aria-label="选择订单" title="选择订单" :disabled="busy||uncertain||choosing" @click="openChooser('ORDER')"><UiIcon name="menu-order" :size="20"/></button>
            </template>
          </div>
          <div v-if="chooser" class="stack chooser">
            <LoadFeedback :pending="choosing" :empty="!choosing&&!choices.length" />
            <button v-for="item in choices" :key="item.id" type="button" class="button chooser-item" :disabled="busy||uncertain" @click="sendCard(item)">发送 {{ item.name }}</button>
            <button class="button chooser-close" type="button" @click="chooser=undefined">关闭列表</button>
          </div>
        </form>
        <p v-if="conversation.status==='CLOSED' && target==='CS' && role==='user' && conversation.rating" class="closed-note">本次客服评分：{{ conversation.rating }} 星</p>
        <form v-if="conversation.status==='CLOSED' && target==='CS' && role==='user' && !conversation.rating" class="stack closed-rate"
          @submit.prevent="action((r,t,s)=>rateConversation(r,rating,comment,t,s),'评价已提交',true)">
          <div class="control"><span>客服评分</span><SpringStarRating v-model="rating" label="客服评分" :disabled="busy" /></div>
          <label class="control">留言（选填）<textarea v-model.trim="comment" rows="2" maxlength="500" /></label>
          <button class="button primary" :disabled="busy">提交评价</button>
        </form>
      </div>
    </section>
  </template>
</template>

<style scoped>
.thread { flex: 1 1 auto; display: flex; flex-direction: column; min-width: 0; min-height: 0; gap: 0; }
.chat-head {
  display: flex; align-items: center; justify-content: space-between; gap: 10px;
  padding: 10px 14px; border-radius: var(--ui-radius-lg);
  background: var(--surface); border: 1px solid color-mix(in srgb, var(--line) 72%, transparent);
  box-shadow: 0 2px 10px rgb(0 0 0 / .03);
}
.chat-peer { display: flex; align-items: center; gap: 10px; min-width: 0; }
.peer-info { display: grid; gap: 2px; min-width: 0; }
.chat-peer h2 { font-size: .95rem; font-weight: 700; line-height: 1.25; overflow-wrap: anywhere; margin: 0; }
.peer-sub { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 6px; font-size: .74rem; color: var(--muted); }
.live-dot { width: 6px; height: 6px; border-radius: 999px; background: color-mix(in srgb, var(--muted) 55%, transparent); }
.live-dot.online { background: #16a34a; }
.peer-badge {
  display: grid; place-items: center; width: 38px; height: 38px; flex: 0 0 auto;
  border-radius: var(--ui-radius-pill); background: transparent; color: var(--text);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--line) 85%, transparent);
}
.chat-actions { display: flex; align-items: center; gap: 4px; flex: none; }
.chat-icon-btn {
  position: relative; display: grid; place-items: center; width: 36px; height: 36px; padding: 0;
  border: 0; border-radius: 999px; background: transparent; color: var(--text);
  transition: background-color .16s ease, color .16s ease, transform .14s ease;
}
.chat-icon-btn:hover:not(:disabled) { background: color-mix(in srgb, var(--accent) 7%, transparent); }
.chat-icon-btn.danger { color: var(--ui-error); }
.chat-pill {
  min-height: 32px; padding: 4px 12px; gap: 4px; border-radius: var(--ui-radius-pill);
  font-size: .78rem; font-weight: 600; white-space: nowrap;
}

.history {
  flex: 1 1 0; min-height: 120px; overflow-y: auto; overscroll-behavior: contain;
  display: flex; flex-direction: column; gap: 10px; padding: 14px 4px 18px;
}
.history-more { align-self: center; min-height: 32px; padding-inline: 14px; border-radius: var(--ui-radius-pill); font-size: .78rem; background: var(--surface); border: 1px solid var(--line); }
.empty { margin: auto; font-size: .875rem; color: var(--muted); }
.time-divider {
  display: flex; justify-content: center; padding-block: 4px 2px;
}
.time-divider span {
  padding: 2px 10px; border-radius: 999px; font-size: .72rem; color: var(--muted);
  background: color-mix(in srgb, var(--line) 45%, transparent); font-variant-numeric: tabular-nums;
}
.message {
  display: flex; align-items: flex-end; gap: 8px; max-width: 84%; min-width: 0;
  align-self: flex-start;
}
.message.grouped { margin-top: -5px; }
.message.outgoing { align-self: flex-end; flex-direction: row-reverse; }
.message.system { align-self: center; justify-content: center; max-width: 92%; }
.msg-avatar, .msg-avatar-spacer { width: 30px; height: 30px; flex: none; border-radius: 50%; }
.msg-stack { display: grid; gap: 4px; min-width: 0; justify-items: start; }
.message.outgoing .msg-stack { justify-items: end; }
.body {
  padding: 10px 14px; border-radius: 18px 18px 18px 6px;
  background: var(--surface); color: var(--text);
  border: 1px solid color-mix(in srgb, var(--line) 68%, transparent);
  box-shadow: 0 1px 3px rgb(0 0 0 / .04);
  white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.5; font-size: .9375rem;
}
.message.outgoing .body {
  background: var(--accent); color: var(--on-accent); border-color: transparent;
  border-radius: 18px 18px 6px 18px; box-shadow: 0 3px 10px color-mix(in srgb, var(--accent) 18%, transparent);
}
.message.system .body {
  background: color-mix(in srgb, var(--line) 42%, transparent); color: var(--muted); border-color: transparent;
  border-radius: var(--ui-radius-pill); padding: 5px 12px; font-size: .78rem; box-shadow: none;
}
.attachment {
  width: min(210px,56vw); max-width: 100%; aspect-ratio: 4/3;
  border-radius: 16px; overflow: hidden; box-shadow: 0 3px 12px rgb(0 0 0 / .08);
}
.chat-card {
  display: inline-grid; grid-template-columns: auto minmax(0,1fr) auto; align-items: center; gap: 10px;
  min-width: min(230px,72vw); max-width: 100%; padding: 12px 14px; border-radius: 16px;
  background: var(--surface); color: var(--text); border: 1px solid color-mix(in srgb, var(--line) 80%, transparent);
  box-shadow: 0 2px 8px rgb(0 0 0 / .04); text-align: start;
}
.chat-card-icon {
  display: inline-flex; align-items: center; justify-content: center; width: 28px; height: 28px;
  background: transparent; color: var(--text); flex: none;
}
.chat-card-text { display: grid; gap: 2px; min-width: 0; }
.chat-card-kind { font-size: .72rem; color: var(--muted); line-height: 1.25; }
.chat-card-name { font-size: .9rem; font-weight: 650; overflow-wrap: anywhere; line-height: 1.35; }
.chat-card-next { color: var(--muted); opacity: .75; }

.chat-dock {
  margin-block-start: auto; position: sticky; bottom: 0; z-index: 2;
  margin-inline: calc(-1 * var(--ui-gutter));
  padding: 10px var(--ui-gutter) calc(12px + env(safe-area-inset-bottom));
  background: color-mix(in srgb, var(--surface) 96%, transparent);
  backdrop-filter: blur(12px);
  border-top: 1px solid color-mix(in srgb, var(--line) 75%, transparent);
  display: grid; gap: 8px; min-width: 0;
}
.dock-status { font-size: .78rem; color: var(--muted); text-align: center; }
.dock-row { display: flex; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: var(--ui-space-2); }
.remind-select { flex: 1 1 160px; }
.composer { display: grid; gap: 8px; min-width: 0; }
.compose-line { display: grid; grid-template-columns: minmax(0,1fr) auto; align-items: center; gap: 8px; }
.compose-field { gap: 0; }
.compose-field textarea {
  width: 100%; min-height: 42px; max-height: 104px; padding: 10px 15px;
  border-radius: 21px; background: var(--surface); color: var(--text);
  border: 1px solid color-mix(in srgb, var(--text) 14%, var(--line)); resize: none; line-height: 1.4;
  box-shadow: 0 1px 2px rgb(0 0 0 / .02);
}
.compose-field textarea:focus,
.compose-field textarea:focus-visible {
  outline: none;
  background: var(--surface);
  border-color: color-mix(in srgb, var(--accent) 52%, var(--line));
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 10%, transparent);
}
.send-btn {
  min-height: 42px; padding: 0 16px; border-radius: var(--ui-radius-pill);
  font-size: .875rem; white-space: nowrap;
}
.attachments { display: flex; align-items: center; gap: 6px; padding-inline: 2px; }
.attach-icon-btn {
  position: relative; display: inline-grid; place-items: center; width: 40px; height: 38px;
  padding: 0; border: 0; border-radius: 12px; background: transparent; color: var(--text);
  cursor: pointer; transition: background-color .16s ease, color .16s ease, transform .14s ease;
}
.attach-icon-btn:hover:not(:disabled) { background: color-mix(in srgb, var(--accent) 7%, transparent); }
.attach-icon-btn:active { transform: scale(.94); }
.attach-icon-btn:disabled { opacity: .45; cursor: default; }
.upload { position: relative; overflow: hidden; }
.upload input { position: absolute; inset: 0; opacity: 0; width: 100%; cursor: pointer; }
.upload:focus-within { outline: 2px solid var(--focus); outline-offset: 2px; }
.chooser { max-height: 220px; overflow-y: auto; padding-block-start: var(--ui-space-1); }
.chooser-item { justify-content: flex-start; text-align: start; min-height: 40px; font-size: .875rem; }
.chooser-close { min-height: 38px; background: transparent; color: var(--muted); font-size: .8125rem; }
.closed-note { font-size: .875rem; color: var(--muted); text-align: center; padding-block: var(--ui-space-1); }
.closed-rate textarea { min-height: 72px; resize: none; }
</style>
