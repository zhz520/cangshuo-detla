<script setup lang="ts">
import GridListToggle from '../../../../contracts/GridListToggle.vue'
import GooeySearchBar from '../../shared/GooeySearchBar.vue'
import { usePullRefresh } from '../../shared/usePullRefresh'
import { useLayoutView } from '../../shared/useLayoutView'
import { choice as vChoice } from "../../shared/choice"
import { computed,nextTick,ref,watch } from 'vue'
import { onBeforeRouteLeave,useRoute,useRouter } from 'vue-router'
import { getCategories,getProducts } from './api'
import { usePagedList } from '../../shared/usePagedList'
import { usePublicResource } from '../../shared/useResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import ListPager from '../../shared/ListPager.vue'
import ProductCards from './ProductCards.vue'
import ProductCart from './ProductCart.vue'
import CategoryIcon from './CategoryIcon.vue'
import {useStorefrontSite} from '../../app/site'
const site=useStorefrontSite()
const {container,mode,select}=useLayoutView(()=>'catalog',()=>'list')
const route=useRoute(),router=useRouter()
const cleanId=(value:unknown)=>typeof value==='string' && /^[1-9]\d{0,18}$/.test(value)?value:''
const parent=computed(()=>cleanId(route.query.parent))
const player=computed(()=>cleanId(route.query.player))
const keyword=ref(''), sort=ref('sort')
const currentKeyword=computed(()=>typeof route.query.q==='string'?route.query.q.trim().slice(0,50):'')
const searchField=ref<InstanceType<typeof GooeySearchBar>>()
const showSearch=computed(()=>!!currentKeyword.value||route.query.search==='1'||route.query.focus==='1')
watch(()=>[route.query.search,route.query.focus],async()=>{
  if(route.query.search==='1'||route.query.focus==='1'){await nextTick();searchField.value?.focus()}
})
const currentSort=computed(()=>['price_asc','price_desc','sales','newest'].includes(String(route.query.sort))?String(route.query.sort):'sort')
watch([currentKeyword,currentSort],()=>{keyword.value=currentKeyword.value;sort.value=currentSort.value},{immediate:true})
function filter(query:Record<string,string>){return { name:'catalog',query:{...(player.value?{player:player.value}:{}),...(currentKeyword.value?{q:currentKeyword.value}:{}),...(currentSort.value!=='sort'?{sort:currentSort.value}:{}),...query} }}
function apply(){void router.push(filter({category:category.value,parent:parent.value,q:keyword.value.trim(),sort:sort.value}))}
function selectSort(){void router.push(filter({category:category.value,parent:parent.value,sort:sort.value}))}
const category = computed(() => typeof route.query.category === 'string' && /^[1-9]\d{0,18}$/.test(route.query.category) ? route.query.category : '')
const { data: categories, pending: categoryPending, error: categoryError, refresh: refreshCategories } =
  usePublicResource(() => 'public:category-tree', getCategories)
const roots=computed(()=>Array.isArray(categories.value)?categories.value:[])
const activeParent=computed(()=>{
  const matchingChild=roots.value.find(root=>root.children?.some(child=>String(child.id)===category.value))
  return matchingChild?.id?String(matchingChild.id):(parent.value||category.value)
})
const children=computed(()=>roots.value.find(root=>String(root.id)===activeParent.value)?.children??[])
// Restore the active option inside its own rail without scrolling the page/header.
const rootRail=ref<HTMLElement>(),childRail=ref<HTMLElement>()
watch([roots,activeParent,category], async()=>{
  await nextTick()
  for(const [rail,axis] of [[rootRail.value,'y'],[childRail.value,'x']] as const){
    const active=rail?.querySelector<HTMLElement>('[aria-current="true"]')
    if(!rail || !active)continue
    const r=rail.getBoundingClientRect(),a=active.getBoundingClientRect()
    if(axis==='y')rail.scrollTop+=Math.min(0,a.top-r.top)+Math.max(0,a.bottom-r.bottom)
    else rail.scrollLeft+=Math.min(0,a.left-r.left)+Math.max(0,a.right-r.right)
  }
},{immediate:true})
const rootLink=(id:number,hasChildren:boolean)=>filter(hasChildren?{parent:String(id)}:{category:String(id)})
const selectChild=(id:number)=>filter({parent:activeParent.value,category:String(id)})
const loadedPages=ref(0)
const {rows:items,pending,error,more,currentPage,totalPages,total,load,goToPage,refresh:refreshCatalog}=usePagedList(
  ()=>JSON.stringify([category.value,parent.value,currentKeyword.value,currentSort.value]),
  async(page,signal)=>{
    if(page===1)loadedPages.value=0
    const result=await getProducts({categoryId:category.value||undefined,parentCategoryId:parent.value||undefined,
      keyword:currentKeyword.value,orderBy:currentSort.value},page,signal)
    if(!signal.aborted)loadedPages.value=page
    return result
  },24)
usePullRefresh(() => refreshCatalog())
// Retain only the depth on the outgoing entry. Re-read catalog pages and
// prices, never restore a snapshot of a personalized result or replay a click.
onBeforeRouteLeave(to=>{
  if(to.name==='product' && loadedPages.value>1)
    history.replaceState({...history.state,catalogDepth:loadedPages.value},'')
})
const wanted=history.state?.catalogDepth
if(Number.isSafeInteger(wanted) && wanted>1){
  const state={...history.state};delete state.catalogDepth;history.replaceState(state,'')
  const entry=route.fullPath
  const stop=watch([pending,()=>route.fullPath],()=>{
    if(route.fullPath!==entry || error.value || loadedPages.value>=wanted){stop();return}
    if(!pending.value){if(more.value)void load();else stop()}
  },{flush:'post'})
}
</script>
<template>
  <section v-if="showSearch||categoryError||categoryPending" class="search-section" aria-label="商品分类">
    <GooeySearchBar
      v-if="showSearch"
      ref="searchField"
      v-model="keyword"
      class-name="catalog-search"
      placeholder="搜索服务"
      aria-label="搜索商品"
      input-aria-label="服务名称"
      input-type="text"
      submit-button
      @submit="apply"
    />
    <LoadFeedback v-if="categoryError || categoryPending" :pending="categoryPending" :error="categoryError" @retry="refreshCategories" />
  </section>
  <div class="catalog-body" :class="{'has-categories':roots.length,'with-icons':roots.some(root=>root.icon)}">
    <nav ref="rootRail" v-if="roots.length" class="category-rail" aria-label="筛选分类">
      <RouterLink :aria-current="!activeParent?'true':undefined" :to="filter({})">全部服务</RouterLink>
      <template v-for="root in roots" :key="root.id">
        <RouterLink v-if="root.id" :class="{'with-icon':root.icon}" :aria-current="String(root.id)===activeParent?'true':undefined"
          :to="rootLink(root.id,!!root.children?.length)">
          <CategoryIcon v-if="root.icon" :category="root"/><span>{{ root.name }}</span>
        </RouterLink>
      </template>
    </nav>
    <section class="section catalog-results" aria-label="商品列表">
      <nav ref="childRail" v-if="children.length" class="category-chips" aria-label="子分类">
        <RouterLink class="button" :class="{primary:!category}" :aria-current="!category?'true':undefined"
          :to="filter({parent:activeParent})">全部</RouterLink>
        <template v-for="child in children" :key="child.id">
          <RouterLink v-if="child.id" class="button" :class="{primary:category===String(child.id)}"
            :aria-current="category===String(child.id)?'true':undefined" :to="selectChild(child.id)">
            <CategoryIcon v-if="child.icon" :category="child"/>{{ child.name }}
          </RouterLink>
        </template>
      </nav>
      <div class="catalog-tools"><select v-choice v-model="sort" aria-label="排序" @change="selectSort">
        <option value="sort">综合排序</option><option value="sales">销量</option><option value="newest">最新</option>
        <option value="price_asc">价格从低到高</option><option value="price_desc">价格从高到低</option>
      </select><div class="catalog-tool-actions"><ProductCart header-action :checkout-enabled="site.data.value?.order_purchase_enabled !== 'false'" /><GridListToggle v-if="items.length" :model-value="mode" @update:model-value="select" /></div></div>
      <div v-if="items.length" ref="container"><ProductCards :items="items" :player="player" :card-media-default="site.data.value?.product_card_media" :layout="mode" /></div>
      <LoadFeedback :pending="pending&&!items.length" :error="error" :empty="!items.length" @retry="load" />
      <button v-if="more" class="button" :disabled="pending" @click="load">加载更多服务</button>
      <ListPager v-if="totalPages > 1" :page="currentPage" :total-pages="totalPages" :total="total" :disabled="pending" @change="goToPage" />
    </section>
  </div>
</template>

<style scoped>
.catalog-body { display: grid; align-items: start; gap: var(--ui-space-3); min-width: 0; }
.catalog-body.has-categories { grid-template-columns: minmax(5em,21%) minmax(0,1fr); }
.catalog-results { min-width: 0; gap: var(--ui-space-3); margin: 0; }
.catalog-tools { display:grid; grid-template-columns:minmax(0,1fr) auto; align-items:center; gap:var(--ui-space-1); }
.catalog-tool-actions { display: inline-flex; align-items: center; gap: 4px; }
.catalog-results select { min-width: 0; min-height: 44px; font-size: .875rem; border-radius: var(--ui-radius-md); }
.category-rail { position: sticky; top: var(--ui-space-2); display: grid; align-content: start; gap: var(--ui-space-1); max-height: calc(100dvh - var(--tab-height) - var(--ui-topbar-height) - env(safe-area-inset-bottom) - var(--ui-space-4)); overflow-y: auto; overscroll-behavior: contain; scrollbar-width: thin; }
.category-rail a {
  display: grid; position: relative; align-content: center; min-height: 48px; padding: var(--ui-space-2) var(--ui-space-3);
  font-size: .875rem; line-height: 1.4; overflow-wrap: anywhere;
}
.catalog-body.has-categories.with-icons { grid-template-columns: minmax(108px,21%) minmax(0,1fr); }
.category-rail .with-icon { justify-items:center; gap:var(--ui-space-1); padding-inline:var(--ui-space-1); text-align:center; }
.category-rail a::before { content:''; position:absolute; inset: 27% auto 27% 0; width:3px; border-radius:var(--ui-radius-pill); background:var(--accent); transform:scaleY(0); }
.category-rail a[aria-current=true] { font-weight:700; color:var(--text); }
.category-rail a[aria-current=true]::before { transform:scaleY(1); }
@media (prefers-reduced-motion:no-preference) {
  .category-rail a::before { transition:transform var(--ui-motion-fast) ease; }
  .catalog-results :deep(.result-list) { animation: show-results var(--ui-motion-fast) ease-out; }
  @keyframes show-results { from { opacity:.7; } to { opacity:1; } }
}
.category-chips { display: flex; gap: var(--ui-space-2); overflow-x: auto; scrollbar-width: none; padding: var(--ui-space-1); scroll-padding-inline: var(--ui-space-1); }
.category-chips a { min-height: var(--ui-touch); border-radius: var(--ui-radius-pill); padding-inline: var(--ui-space-3); font-size: .8125rem; white-space: nowrap; }
[data-theme=neumorphism] .catalog-body.has-categories.with-icons, [data-theme=neumorphism] .catalog-body.has-categories { grid-template-columns: minmax(0,1fr); }
[data-theme=neumorphism] .category-rail { position: static; display: flex; overflow-x: auto; }
[data-theme=neumorphism] .category-rail a { flex:none; white-space: nowrap; background: var(--surface); }
[data-theme=neumorphism] .category-rail a[aria-current] { background: var(--tab-active); }
</style>
