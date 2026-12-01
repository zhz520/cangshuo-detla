<script setup lang="ts">
import UiIcon from '../../shared/UiIcon.vue'
import { computed,nextTick,ref } from 'vue'
import GalleryPreview from '../../shared/GalleryPreview.vue'
import { usePagedList } from '../../shared/usePagedList'
import { positiveId,request } from '../../integrations/http'
import { imageList } from '../../shared/publicImage'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MediaImage from '../../shared/MediaImage.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import PublicUserLink from '../../shared/PublicUserLink.vue'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import { isHiddenIdentity, publicUserHome, type PublicUserIdentity } from '../../shared/publicUser'
type Review=PublicUserIdentity & {id:string|number;userNickname?:string;userAvatar?:string;rating?:number;content?:string;createdAt?:string;images?:string;productName?:string}
const props=defineProps<{subject:'player'|'product';id:string;count?:number}>()
const {rows,pending,error,more,load}=usePagedList<Review>(()=>props.subject+':'+props.id,(pageNum,signal)=>
  request((props.subject==='player'?'/app/players/'+positiveId(props.id)+'/reviews':'/order/review/product/'+positiveId(props.id)),
    {signal,query:{pageNum,pageSize:10}}),10)
const expanded=ref(false),gallery=ref<InstanceType<typeof GalleryPreview>>(),pictures=ref<string[]>([])
const visible=computed(()=>(props.subject==='player'||expanded.value?rows.value:rows.value.slice(0,1))
  .map(row=>({row,author:publicAuthor(row)})))

function publicAuthor(row:Review){
  // Historic reviews are explicitly public after migration; never infer consent from a user ID alone.
  if ((row.anonymous!==false && row.anonymous!==0 && row.anonymous!=='0') || isHiddenIdentity(row.isGuest)) return
  const identity={userId:row.userId}
  return {
    identity, hasHome:Boolean(publicUserHome(identity)), nickname:row.userNickname || '用户',
    avatar:row.userAvatar, membership:row.customerMembership,
  }
}
async function preview(urls:string[],at:number,trigger:EventTarget|null){
  pictures.value=urls
  await nextTick()
  gallery.value?.open(at,trigger)
}
</script>
<template>
  <section class="card stack" aria-label="服务评价">
    <div class="heading"><h2>服务评价 <small v-if="count">({{count}})</small></h2><button v-if="subject==='product'&&(rows.length>1||more)" class="review-more" @click="expanded=!expanded">{{expanded?'收起':'查看全部'}}<UiIcon v-if="!expanded" name="ui-next" :size="14"/></button></div>
    <article class="review-entry" v-for="{row,author} in visible" :key="row.id">
      <PublicUserLink class="review-portrait" :identity="author?.identity"
        :aria-label="author?.hasHome ? '查看'+author.nickname+'的主页' : undefined">
        <AvatarImage class="review-avatar" :src="author?.avatar"/>
      </PublicUserLink>
      <div class="review-copy"><div class="heading">
        <PublicUserLink :identity="author?.identity">
          <strong>{{ author?.nickname ?? '匿名用户' }}</strong>
        </PublicUserLink>
        <MembershipBadge v-if="author" :tier="author.membership" show-name />
        <time v-if="author && row.createdAt">{{row.createdAt.slice(0,10)}}</time>
      </div>
        <p v-if="row.rating && Number.isFinite(Number(row.rating))" class="rating" :aria-label="row.rating+' 分'"><UiIcon v-for="n in Math.max(0,Math.min(5,Math.round(row.rating)))" :key="n" name="svc-star" :size="14"/>　{{row.rating}}</p>
        <p>{{row.content}}</p>
        <p v-if="subject==='player' && row.productName" class="muted">{{row.productName}}</p>
        <div v-if="row.images" class="review-pics"><button v-for="(url,i) in imageList(row.images)" :key="url" type="button" aria-haspopup="dialog" @click="preview(imageList(row.images),i,$event.currentTarget)" :aria-label="'预览评价图片 '+(i+1)"><MediaImage :src="url" alt="评价图片"/></button></div>
      </div>
    </article>
    <GalleryPreview label="评价图片" :urls="pictures" ref="gallery"/>
    <LoadFeedback :pending="pending&&!rows.length" :error="error" :empty="!pending&&!rows.length" @retry="load" />
    <button v-if="more&&(subject==='player'||expanded)" class="button" :disabled="pending" @click="load">加载更多评价</button>
  </section>
</template>

<style scoped>
h2 { font-size: 1.0625rem; }
h2 small, time, .review-more { font-weight: 400; color: var(--muted); font-size: .8125rem; }
.review-more, .review-pics button { background: none; border: 0; }
.review-more { min-height: 44px; color: var(--text); }
.feedback-error { border-radius: 0; box-shadow: none; }
.review-entry { display: grid; grid-template-columns: 36px minmax(0,1fr); gap: var(--ui-space-3); padding-block-start: var(--ui-space-2); }
.review-portrait { align-self:start; inline-size:100%; }
.review-avatar { width:100%; aspect-ratio:1; border-radius:var(--ui-radius-pill); }
.review-copy { min-width: 0; font-size: .875rem; overflow-wrap: anywhere; }
.review-copy .heading { flex-wrap: wrap; gap: var(--ui-space-1); }
.review-copy p { margin-block-start: var(--ui-space-1); }
.rating { font-size: .8125rem; }
.review-pics { display: grid; grid-template-columns: repeat(3,minmax(0,1fr)); gap: var(--ui-space-1); margin-block-start: var(--ui-space-2); }
.review-pics button { padding: 0; }
.review-pics .media { aspect-ratio: 1.75; border-radius: var(--ui-radius-sm); }
</style>
