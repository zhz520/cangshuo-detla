<script setup lang="ts">
import { choice as vChoice } from "../../shared/choice"
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,ref } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { useSession } from '../../integrations/session'
import { useStorefrontSite } from '../../app/site'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { actOrder,candidates,type Candidate } from './api'
const route=useRoute(),router=useRouter(),session=useSession(),{data:site}=useStorefrontSite()
const cooperationDisabled=computed(()=>site.value?.order_cooperation_enabled==='false')
const id=String(route.params.id), keyword=ref(''), query=ref(''),page=ref(1)
const replacement=computed(()=>typeof route.query.replace==='string'&&/^[1-9]\d{0,18}$/.test(route.query.replace)?route.query.replace:undefined)
const valid=computed(()=>!Object.hasOwn(route.query,'replace') || !!replacement.value)
const {data,pending,error,reload}=useScopedResource(()=>route.name==='team-candidates' && valid.value && !cooperationDisabled.value && session.tokens.player && String(route.params.id)===id
  ? JSON.stringify([session.tokens.player,page.value,query.value]) : '',
  signal=>candidates(session.tokens.player,id,page.value,query.value,signal))
const chosen=ref<Candidate>(), split=ref('FIFTY_FIFTY'), amount=ref(''),busy=ref(false),issue=ref('')
function search(){page.value=1;query.value=keyword.value.trim().slice(0,50);chosen.value=undefined}
const limit=computed(()=>data.value?.maxConcurrent ?? 3)
const full=(item:Candidate)=>Number(item.activeOrders ?? 0)>=limit.value
function pick(item:Candidate){chosen.value=item;split.value='FIFTY_FIFTY';amount.value='';issue.value=''}
async function send(){
  const member=chosen.value, token=session.tokens.player
  if(!member || full(member) || !token || busy.value || !valid.value || !data.value?.players.records.some(c=>c.id===member.id))return
  if(split.value==='CUSTOM' && (!/^(?:0|[1-9]\d{0,6})(?:\.\d{1,2})?$/.test(amount.value)||Number(amount.value)<=0)) {
    issue.value='请输入大于 0、最多两位小数的金额';return
  }
  busy.value=true;issue.value=''
  try{
    await actOrder(token,id,'invite-teammate',{inviteePlayerId:member.id,replacedTeammateId:replacement.value,replacedMemberId:replacement.value ? route.query.member : undefined,splitType:split.value,
      customAmount:split.value==='CUSTOM'?amount.value:undefined})
    if(token===session.tokens.player && route.name==='team-candidates')await router.replace({name:'player-order',params:{id}})
  }catch(err){issue.value=err instanceof Error?err.message:'邀请结果未确认';chosen.value=undefined;await reload()}
  finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.player" to="/work/player" workspace>进入打手工作台</AccessEntry>
  <p v-else-if="cooperationDisabled" class="card" role="status">协同打单功能已关闭，暂不支持邀请或更换队友。</p>
  <p v-else-if="!valid" role="alert">更换队友参数无效，请从订单重新进入。</p>
  <template v-else>
    <form class="card candidate-search" @submit.prevent="search">
      <label class="control">队友昵称<input v-model="keyword" maxlength="50"></label><button class="button" :disabled="busy">搜索</button>
    </form>
    <LoadFeedback :pending="pending" :error="error" :empty="data?.players.records.length===0" @retry="reload" />
    <p v-if="data?.requiredLevelName" class="muted">订单等级：{{ data.requiredLevelName }}</p>
    <article v-for="item in data?.players.records" :key="item.id" class="card stack candidate-row">
    <button :aria-expanded="chosen?.id===item.id" class="button candidate" type="button" :disabled="busy || full(item)" @click="pick(item)">
      <strong class="title">{{ item.nickname }}</strong>
      <span class="muted">{{ item.levelName ? item.levelName + ' · ' : '' }}进行中 {{ item.activeOrders ?? 0 }} / {{ limit }}{{ full(item) ? ' · 已满单' : '' }}</span>
    </button>
    <form v-if="chosen && chosen.id===item.id" class="stack" @submit.prevent="send">
      <h2>{{ replacement?'更换队友':'邀请队友' }}：{{ chosen.nickname }}</h2>
      <p v-if="replacement">新队友接受后，原队友才退出本单。</p>
      <label class="control">分成方式<select v-choice v-model="split" :disabled="busy">
        <option value="FIFTY_FIFTY">五五开</option><option value="FORTY_SIXTY">队友四成</option><option value="THIRTY_SEVENTY">队友三成</option><option value="CUSTOM">自定义</option>
      </select></label>
      <label v-if="split==='CUSTOM'" class="control">队友金额<input v-model.trim="amount" inputmode="decimal" required></label>
      <button class="button primary" :disabled="busy">确认发送邀请</button>
      <button class="button" type="button" :disabled="busy" @click="chosen=undefined">取消</button>
    </form>
    </article>
    <div v-if="page>1 || Number(data?.players.pages)>1" class="heading">
      <button class="button" :disabled="page<=1||pending||busy" @click="page--;chosen=undefined">上一页</button>
      <button class="button" :disabled="page>=Number(data?.players.pages??page)||pending||busy" @click="page++;chosen=undefined">下一页</button>
    </div>
    <p v-if="issue" role="alert">{{ issue }}</p>
  </template>
</template>
<style scoped>
.candidate-row{padding:var(--ui-space-2)}
.candidate-row form{padding:var(--ui-space-2)}
.candidate-search{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:end;gap:var(--ui-space-3)}
.candidate{display:grid;justify-items:start;justify-content:stretch;text-align:start;background:var(--surface);padding:var(--ui-space-3) var(--ui-space-4)}
.candidate .muted{font-size:var(--ui-font-caption)}
</style>
