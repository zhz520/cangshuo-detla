<script setup lang="ts">
import AccessEntry from '../../shared/AccessEntry.vue'
import { ref,watch } from 'vue'
import { useSession } from '../../integrations/session'
import { positiveId,request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MediaImage from '../../shared/MediaImage.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
type Row={id:number|string;name?:string;nickname?:string;coverImage?:string;avatar?:string;status?:number;price?:number|string}
const session=useSession(),tab=ref<'favorites'|'follows'>('favorites'),page=ref(1)
const remove=ref<Row>(),busy=ref(false),issue=ref('')
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.user?JSON.stringify([session.tokens.user,tab.value,page.value]):'',
  signal=>request<{records:Row[];pages:number|string}>('/user/'+tab.value,{role:'user',token:session.tokens.user,signal,query:{pageNum:page.value,pageSize:20}}))
watch(()=>session.tokens.user,()=>{remove.value=undefined;issue.value='';page.value=1},{flush:'sync'})
function pick(value:'favorites'|'follows'){tab.value=value;page.value=1;remove.value=undefined;issue.value=''}
async function unfollow(){
  const row=remove.value,kind=tab.value,token=session.tokens.user
  if(!row||!token||busy.value||pending.value)return
  busy.value=true;issue.value=''
  try{
    await request('/user/'+kind+'/'+positiveId(row.id),{method:'DELETE',role:'user',token})
    if(token===session.tokens.user&&kind===tab.value){remove.value=undefined;await reload();if(data.value?.records.length===0&&page.value>1)page.value--}
  }catch(err){if(token===session.tokens.user)issue.value=err instanceof Error?err.message:'结果未确认'}
  finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" to="/login?redirect=/account/library">登录查看收藏与关注</AccessEntry>
  <template v-else>
    <nav class="choice-tabs" aria-label="收藏与关注">
      <button class="button" :aria-pressed="tab==='favorites'" :class="{primary:tab==='favorites'}" :disabled="busy" @click="pick('favorites')">商品收藏</button>
      <button class="button" :aria-pressed="tab==='follows'" :class="{primary:tab==='follows'}" :disabled="busy" @click="pick('follows')">打手关注</button>
    </nav>
    <LoadFeedback :pending="pending" :error="error" :empty="data?.records.length===0" @retry="reload" />
    <section v-if="data?.records.length" class="card library-list" :aria-label="tab==='favorites'?'收藏列表':'关注列表'">
    <article v-for="row in data.records" :key="row.id" class="library-entry">
      <AvatarImage v-if="tab==='follows'" :src="row.coverImage || row.avatar" class="cover" />
      <MediaImage v-else :src="row.coverImage || row.avatar" class="cover" />
      <RouterLink v-if="tab==='follows' || row.status===1" class="title" :to="{name:tab==='favorites'?'product':'player',params:{id:row.id}}">{{ row.name || row.nickname }}</RouterLink>
      <h2 v-else>{{ row.name }}（已下架）</h2>
      <p v-if="row.price!=null">¥{{ row.price }}</p>
      <div v-if="remove?.id===row.id" class="remove-actions">
        <button class="button" :disabled="busy||pending" @click="remove=undefined">保留</button>
        <button class="button" :disabled="busy||pending" @click="unfollow">{{ tab==='favorites'?'确认取消收藏':'确认取消关注' }}</button>
      </div>
      <button v-else class="button" :disabled="busy||pending" @click="remove=row">{{ tab==='favorites'?'取消收藏':'取消关注' }}</button>
    </article>
    </section>
    <div v-if="page>1 || Number(data?.pages)>1" class="heading">
      <button class="button" :disabled="page<=1||pending||busy" @click="page--;remove=undefined">上一页</button>
      <button class="button" :disabled="page>=Number(data?.pages??page)||pending||busy" @click="page++;remove=undefined">下一页</button>
    </div>
    <p v-if="issue" role="alert">{{ issue }}</p>
  </template>
</template>

<style scoped>
.library-list { display:grid; gap:var(--ui-space-2); padding-block:var(--ui-space-2); }
.remove-actions { display:flex; flex-wrap:wrap; justify-content:end; gap:var(--ui-space-2); grid-column:1/-1; }
.library-entry { padding-block:var(--ui-space-2); display: grid; grid-template-columns: 72px minmax(0,1fr); align-content: center; align-items: center; gap: var(--ui-space-1) var(--ui-space-3); }
.cover { grid-row: 1 / span 2; aspect-ratio: 1; border-radius: var(--ui-radius-md); }
.library-entry h2, .library-entry .title { font-size: .9375rem; overflow-wrap: anywhere; }
.library-entry p { grid-column: 2; font-variant-numeric: tabular-nums; }
.library-entry .button { grid-column: 1 / -1; justify-self: end; margin-block-start: var(--ui-space-1); font-size: .8125rem; }
</style>
<style scoped src="./choice-tabs.css"></style>
