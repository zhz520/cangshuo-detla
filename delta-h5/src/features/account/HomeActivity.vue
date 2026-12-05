<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import { computed, nextTick, ref } from 'vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import GalleryPreview from '../../shared/GalleryPreview.vue'
import MediaImage from '../../shared/MediaImage.vue'
import { imageList } from '../../shared/publicImage'
import { usePagedList } from '../../shared/usePagedList'
import HomePlayerCard from './HomePlayerCard.vue'
import { getHomeFollows, getHomeReviews, homePageSize, type HomeReview, type PublicPlayerCard } from './api'

const props=defineProps<{ id:string; showReviews:boolean; showFollows:boolean; owner:boolean }>()
const section=ref<'reviews'|'follows'>('reviews')
const isReviews=computed(()=>section.value==='reviews')
const reviews=usePagedList<HomeReview>(()=>isReviews.value && props.showReviews ? props.id : '',
  (page,signal)=>getHomeReviews(props.id,page,signal),homePageSize)
const follows=usePagedList<PublicPlayerCard & {id:string}>(()=>!isReviews.value && props.showFollows ? props.id : '',
  async (page,signal)=>{
    const result=await getHomeFollows(props.id,page,signal)
    return { ...result, records:result.records.map(player=>({...player,id:player.playerId})) }
  },homePageSize)
const active=computed(()=>isReviews.value ? reviews : follows)
const visible=computed(()=>isReviews.value ? props.showReviews : props.showFollows)
const gallery=ref<InstanceType<typeof GalleryPreview>>(), pictures=ref<string[]>([])
async function preview(row:HomeReview, i:number, trigger:EventTarget|null){
  pictures.value=imageList(row.images)
  await nextTick()
  gallery.value?.open(i,trigger)
}
</script>
<template>
  <section class="card activity" aria-label="主页动态">
    <div class="segments" role="group" aria-label="动态分类">
      <button type="button" :aria-pressed="isReviews" @click="section='reviews'">{{ owner ? '我的评价' : 'TA 的评价' }}</button>
      <button type="button" :aria-pressed="!isReviews" @click="section='follows'">关注的打手</button>
    </div>
    <p v-if="!visible" class="empty-state" role="status">{{ isReviews ? '评价未公开' : '关注列表未公开' }}</p>
    <template v-else>
      <template v-if="isReviews">
        <article v-for="row in reviews.rows.value" :key="row.id" class="entry">
          <header>
            <strong v-if="row.rating != null" class="rating">{{ row.rating }} 分</strong>
            <time v-if="row.createdAt" :datetime="row.createdAt">{{ row.createdAt.slice(0,10) }}</time>
          </header>
          <p v-if="row.content">{{ row.content }}</p>
          <div v-if="imageList(row.images).length" class="photos">
            <button v-for="(url,i) in imageList(row.images)" :key="i" type="button" :aria-label="'预览评价图片 '+(i+1)"
              aria-haspopup="dialog" @click="preview(row,i,$event.currentTarget)"><MediaImage :src="url" alt="评价图片"/></button>
          </div>
          <footer>
            <RouterLink v-if="row.productId" :to="{ name:'product', params:{id:row.productId} }">{{ row.productName || '服务详情' }} ›</RouterLink>
            <RouterLink v-if="row.playerId" :to="{ name:'player', params:{id:row.playerId} }">{{ row.playerNickname || '打手详情' }}<VerifiedPlayerBadge/> ›</RouterLink>
          </footer>
        </article>
      </template>
      <template v-else><HomePlayerCard v-for="player in follows.rows.value" :key="player.playerId" :player="player"/></template>
      <LoadFeedback :pending="active.pending.value && !active.rows.value.length" :error="active.error.value" @retry="active.load"/>
      <p v-if="!active.error.value && !active.pending.value && !active.rows.value.length" class="empty-state" role="status">
        {{ isReviews ? '暂无公开评价' : '暂无关注的打手' }}
      </p>
      <button v-if="active.more.value && !active.error.value" type="button" class="button" :disabled="active.pending.value" @click="active.load">加载更多</button>
    </template>
    <GalleryPreview ref="gallery" label="评价图片" :urls="pictures"/>
  </section>
</template>
<style scoped>
.activity { display:grid; gap:12px; min-width:0; }
.segments { display:flex; gap:4px; background:var(--ui-subtle); border-radius:var(--ui-radius-pill); padding:3px; }
.segments button { flex:1; min-height:44px; padding:4px; border:0; border-radius:inherit; background:transparent; color:var(--muted); font-weight:550; }
.segments button[aria-pressed="true"] { color:var(--text); background:var(--surface); box-shadow:0 1px 4px rgb(0 0 0 /.1); font-weight:700; }
.empty-state { padding:18px 0; text-align:center; font-size:.875rem; color:var(--muted); }
.entry { min-width:0; overflow-wrap:anywhere; padding-block:4px; }
.entry + .entry { border-top:1px solid var(--line); padding-block-start:12px; }
.entry header,.entry footer { display:flex; flex-wrap:wrap; align-items:center; gap:8px; }
.entry header { justify-content:space-between; color:var(--muted); font-size:.8125rem; }
.rating { color:var(--text); }
.entry p { white-space:pre-line; margin-block:8px; }
.entry footer a { display:inline-flex; align-items:center; min-height:44px; font-size:.875rem; font-weight:600; }
.photos { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:4px; }
.photos button { border:0; padding:0; background:none; }
.photos .media { aspect-ratio:1; border-radius:8px; }
</style>
