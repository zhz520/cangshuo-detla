<script setup lang="ts">
import { onScopeDispose,ref,shallowRef,watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import AccessEntry from '../../shared/AccessEntry.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MediaImage from '../../shared/MediaImage.vue'
import { positiveId } from '../../integrations/http'
import { getWheelRecords,wheelPageSize,wheelResultLabel,type WheelRecord } from './luckyWheel'

const session=useSession(),route=useRoute()
const scope=()=>route.name==='lucky-wheel-records'?session.tokens.user:''
const records=shallowRef<WheelRecord[]>([]),pending=ref(false),error=ref(''),more=ref(true)
let job:AbortController|undefined
async function load() {
  const token=scope()
  if (!token || pending.value || !more.value) return
  const {signal}=job=new AbortController()
  pending.value=true;error.value=''
  try {
    const cursor=records.value.at(-1)?.recordId
    const page=await getWheelRecords(token,signal,cursor===undefined?undefined:positiveId(cursor))
    if(signal.aborted)return
    if(!Array.isArray(page))throw new Error('未能读取中奖记录')
    const seen=new Set(records.value.map(row=>positiveId(row.recordId)))
    const additions=page.filter(row=>!seen.has(positiveId(row.recordId))&&seen.add(positiveId(row.recordId)))
    more.value=page.length>=wheelPageSize && additions.length>0
    records.value=[...records.value,...additions]
  } catch(e) { if(!signal.aborted)error.value=e instanceof Error?e.message:'中奖记录暂不可用' }
  finally { if(!signal.aborted)pending.value=false }
}
watch(scope,()=>{
  job?.abort();pending.value=false;records.value=[];more.value=true;error.value=''
  void load()
},{immediate:true,flush:'sync'})
onScopeDispose(()=>job?.abort())
</script>

<template>
  <AccessEntry v-if="!scope()" :to="{ name:'login',query:{redirect:route.path} }">登录查看中奖记录</AccessEntry>
  <template v-else>
    <ul v-if="records.length" class="wheel-records stack">
      <li v-for="row in records" :key="row.recordId" class="card prize-record">
        <MediaImage v-if="row.prizeIcon" :src="row.prizeIcon" alt="" class="record-icon" />
        <div class="record-copy">
          <strong>{{ row.prizeName }}</strong>
          <span class="muted">{{ wheelResultLabel(row) }}</span>
          <time v-if="row.createdAt" class="muted" :datetime="row.createdAt">{{ row.createdAt.replace('T',' ') }}</time>
        </div>
        <RouterLink class="button" :to="{name:'order',params:{id:row.orderId}}">查看订单</RouterLink>
      </li>
    </ul>
    <LoadFeedback :pending="pending && !records.length" :error="error" :empty="!pending && !error && !records.length" @retry="load" />
    <button v-if="records.length && more && !error" type="button" class="button" :disabled="pending" @click="load">{{ pending?'读取中…':'加载更多' }}</button>
  </template>
</template>

<style scoped>
.wheel-records { padding:0;margin:0;list-style:none; }
.prize-record { display:flex;align-items:center;gap:var(--ui-space-3);flex-wrap:wrap; }
.record-icon { flex:none;inline-size:2.5rem;block-size:2.5rem;border-radius:var(--ui-radius-sm); }
.record-copy { display:grid;gap:var(--ui-space-1);flex:1 1 8rem;min-inline-size:0;overflow-wrap:anywhere; }
.record-copy .muted { font-size:var(--ui-font-caption); }
.prize-record .button { min-height:var(--ui-touch); }
</style>
