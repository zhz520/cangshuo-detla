<script setup lang="ts">
import { ref,watch,onScopeDispose } from 'vue'
import MediaImage from '../../shared/MediaImage.vue'
import UiIcon from '../../shared/UiIcon.vue'
import { getProducts,records,type CatalogItem } from './api'
import { loadHistory,saveTerm,clearHistory } from './searchHistory'
import type { PublicBootstrap } from '../../../../contracts/api-types'
const props=defineProps<{search:string;categories?:PublicBootstrap['categories']}>()
const emit=defineEmits<{pick:[term:string]; submit:[]}>()
const recentTerms=ref(loadHistory())
function clearTerms(){clearHistory();recentTerms.value=[]}
const liveResults=ref<CatalogItem[]>([]),livePending=ref(false),liveError=ref(''),liveQueried=ref('')
let searchTimer:ReturnType<typeof setTimeout>|undefined, searchJob:AbortController|undefined
function stopLiveSearch(){
  clearTimeout(searchTimer); searchJob?.abort(); searchJob=undefined; livePending.value=false
}
onScopeDispose(stopLiveSearch)
watch(()=>props.search,val=>{
  const q=val.trim().slice(0,50)
  clearTimeout(searchTimer); searchJob?.abort(); liveError.value=''
  if(!q){ liveResults.value=[]; liveQueried.value=''; livePending.value=false; return }
  livePending.value=true
  searchTimer=setTimeout(()=>void runLiveSearch(q), 240)
},{immediate:true})
async function runLiveSearch(q:string){
  searchJob?.abort()
  const ctrl=searchJob=new AbortController()
  livePending.value=true; liveError.value=''
  try{
    const res=await getProducts({keyword:q},1,ctrl.signal)
    if(ctrl.signal.aborted)return
    liveResults.value=records(res).slice(0,6)
    liveQueried.value=q
  }catch(err){
    if(!ctrl.signal.aborted){ liveResults.value=[]; liveError.value=err instanceof Error?err.message:'搜索暂不可用' }
  }finally{
    if(!ctrl.signal.aborted)livePending.value=false
  }
}
function priceText(item:CatalogItem){
  const v=(item.skuRequired ? item.skuStartingPrice : item.currentPrice)??item.minPrice??item.price
  return v!=null&&Number.isFinite(Number(v))?'¥'+Number(v).toFixed(2):''
}
</script>
<template>
<div class="search-panel" role="region" aria-label="快速搜索推荐">
        <template v-if="!search.trim()">
          <div v-if="recentTerms.length" class="search-group">
            <div class="search-group-head"><span>最近搜索</span><button type="button" @click="clearTerms">清空</button></div>
            <div class="search-chips">
              <button v-for="term in recentTerms" :key="term" type="button" class="search-chip" @click="emit('pick',term)">{{ term }}</button>
            </div>
          </div>
          <div v-if="categories?.length" class="search-group">
            <div class="search-group-head"><span>热门分类</span></div>
            <div class="search-chips">
              <RouterLink v-for="cat in categories.slice(0, 6)" :key="cat.id" class="search-chip"
                :to="{ name: 'catalog', query: cat.hasChildren ? { parent: cat.id } : { category: cat.id } }">{{ cat.name }}</RouterLink>
            </div>
          </div>
        </template>
        <template v-else>
          <p v-if="livePending && !liveResults.length" class="search-hint" role="status">正在查找「{{ search.trim() }}」…</p>
          <div v-else-if="liveError" class="search-hint">
            <span>{{ liveError }}</span>
            <button type="button" class="search-retry" @click="runLiveSearch(search.trim())">重试</button>
          </div>
          <div v-else-if="liveResults.length" class="live-list">
            <RouterLink v-for="item in liveResults" :key="item.id" class="live-row" :to="{ name: 'product', params: { id: item.id } }" @click="saveTerm(search)">
              <MediaImage :src="item.coverImage" class="live-thumb" />
              <span class="live-meta">
                <strong>{{ item.name }}</strong>
                <small v-if="priceText(item)">{{ priceText(item) }}</small>
              </span>
              <UiIcon class="live-next" name="ui-next" :size="15"/>
            </RouterLink>
          </div>
          <p v-else-if="liveQueried===search.trim()" class="search-hint">未找到与「{{ liveQueried }}」相关的服务</p>
          <button type="button" class="search-all" @click="emit('submit')">
            <span>查看「{{ search.trim() }}」全部结果</span>
            <UiIcon name="ui-next" :size="15"/>
          </button>
        </template>
      </div>
</template>
<style scoped>
.search-panel{display:grid;gap:var(--ui-space-3);padding:var(--ui-space-3);border-radius:16px;background:var(--ui-subtle);animation:panel-fade var(--ui-motion-fast) var(--ease)}
@keyframes panel-fade{from{opacity:0;transform:translateY(-4px)}}
.search-group{display:grid;gap:var(--ui-space-2)}
.search-group-head{display:flex;align-items:center;justify-content:space-between;font-size:.75rem;font-weight:600;color:var(--muted)}
.search-group-head button{border:0;background:none;padding:0;font-size:.75rem;color:var(--muted)}
.search-chips{display:flex;flex-wrap:wrap;gap:6px}
.search-chip{display:inline-flex;align-items:center;min-height:32px;padding:4px 12px;border:0;border-radius:var(--ui-radius-pill);background:var(--surface);color:var(--text);font-size:.8125rem;font-weight:500}
.live-list{display:grid;gap:6px}
.live-row{display:grid;grid-template-columns:52px minmax(0,1fr) auto;align-items:center;gap:10px;padding:6px 8px;border-radius:12px;background:var(--surface);color:var(--text)}
.live-thumb{width:52px;height:36px;border-radius:8px;overflow:hidden;background:var(--tab-active)}
.live-meta{display:grid;gap:2px;min-width:0}
.live-meta strong{font-size:.875rem;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.live-meta small{font-size:.78rem;font-weight:700;font-variant-numeric:tabular-nums;color:var(--muted)}
.live-next{color:var(--muted);opacity:.7}
.search-hint{display:flex;align-items:center;justify-content:center;gap:var(--ui-space-2);padding:var(--ui-space-2);font-size:.8125rem;color:var(--muted)}
.search-retry{border:0;border-radius:var(--ui-radius-pill);padding:4px 10px;background:var(--surface);color:var(--text);font-size:.75rem}
.search-all{display:flex;align-items:center;justify-content:space-between;min-height:40px;padding:0 12px;border:0;border-radius:12px;background:var(--surface);color:var(--text);font-size:.8125rem;font-weight:600}
</style>
