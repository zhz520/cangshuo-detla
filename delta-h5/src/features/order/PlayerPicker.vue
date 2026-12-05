<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import { onScopeDispose,ref,shallowRef,watch } from 'vue'
import { getCheckoutPlayers,type SelectablePlayer } from './checkout'
import LoadFeedback from '../../shared/LoadFeedback.vue'
const props=defineProps<{token:string;disabled?:boolean}>()
const emit=defineEmits<{select:[player:SelectablePlayer]}>()
const keyword=ref(''), filter=ref(''), page=ref(1), pages=ref(1), maximum=ref(3)
const rows=shallowRef<SelectablePlayer[]>([]), pending=ref(false), error=ref('')
let job:AbortController|undefined
async function load() {
  job?.abort()
  if(!props.token)return
  const { signal }=job=new AbortController()
  pending.value=true;error.value='';rows.value=[]
  try{
    const result=await getCheckoutPlayers(props.token,filter.value,page.value,signal)
    if(signal.aborted)return
    rows.value=result.players.records.filter(row=>/^[1-9]\d{0,18}$/.test(String(row.id)))
    pages.value=Math.max(1,Number(result.players.pages))
    maximum.value=Number(result.maxConcurrent ?? 3)
  }catch(err){if(!signal.aborted)error.value=err instanceof Error?err.message:'打手加载失败'}
  finally{if(!signal.aborted)pending.value=false}
}
function search(){filter.value=keyword.value.trim();page.value=1;void load()}
watch(()=>props.token,()=>{keyword.value='';filter.value='';page.value=1;void load()},{immediate:true,flush:'sync'})
onScopeDispose(()=>job?.abort())
const full=(player:SelectablePlayer)=>maximum.value>0 && Number(player.activeOrders)>=maximum.value
const blocked=(player:SelectablePlayer)=>full(player)?'已满单':Number(player.isOnline)!==1?'未上线':''
</script>
<template>
  <div class="stack">
    <div class="picker-search">
      <label class="control">打手昵称<input v-model="keyword" maxlength="50" @keydown.enter.prevent="search"></label>
      <button class="button" type="button" :disabled="pending||disabled" @click="search">搜索打手</button>
    </div>
    <LoadFeedback :pending="pending" :error="error" :empty="!pending&&!error&&rows.length===0" @retry="load" />
    <div v-for="item in rows" :key="item.id" class="picker-row">
      <div class="stack"><strong>{{ item.nickname || '打手' }}<VerifiedPlayerBadge/></strong>
        <small v-if="item.levelName || Number(item.priceIncreaseRate)>0" class="muted">{{ item.levelName }} <template v-if="Number(item.priceIncreaseRate)>0">加价 {{ item.priceIncreaseRate }}%</template></small>
        <small v-if="item.completedOrders!=null || item.activeOrders!=null" class="muted"><template v-if="item.completedOrders!=null">已完成 {{ item.completedOrders }} 单 </template><template v-if="item.activeOrders!=null">进行中 {{ item.activeOrders }}<template v-if="maximum>0"> / {{ maximum }}</template></template></small>
      </div>
      <button class="button" type="button" :disabled="disabled || !!blocked(item)" :aria-label="(blocked(item)?blocked(item)+'：':'选择 ')+(item.nickname||'打手')"
        @click="emit('select',item)">{{ blocked(item)||'选择' }}</button>
    </div>
    <div v-if="pages>1" class="heading">
      <button class="button" type="button" :disabled="page<=1||pending||disabled" @click="page--;load()">上一页</button>
      <span>{{ page }} / {{ pages }}</span>
      <button class="button" type="button" :disabled="page>=pages||pending||disabled" @click="page++;load()">下一页</button>
    </div>
  </div>
</template>
<style scoped>
.picker-row{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;gap:var(--ui-space-2);border-block-start:1px solid var(--line);padding-block-start:var(--ui-space-2);overflow-wrap:anywhere}
.picker-row .stack{gap:var(--ui-space-1)}
.picker-search{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:var(--ui-space-2);align-items:end}
</style>
