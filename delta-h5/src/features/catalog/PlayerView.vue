<script setup lang="ts">
import { computed,nextTick,onScopeDispose,ref,watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import { positiveId,request } from '../../integrations/http'
import { useSession } from '../../integrations/session'
import { safeImage } from '../../shared/media'
import { imageList } from '../../shared/publicImage'
import PublicReviews from './PublicReviews.vue'
import { getPlayer } from './api'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MediaImage from '../../shared/MediaImage.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import UiIcon from '../../shared/UiIcon.vue'
import { useStorefrontSite } from '../../app/site'
import PlayerFollow from './PlayerFollow.vue'
import PlayerAlbum from './PlayerAlbum.vue'
import PlayerServicePicker from './PlayerServicePicker.vue'
import { canBookPlayer } from './player-booking'
import { playerLabels } from './player-labels'
import CustomerServiceButton from '../chat/CustomerServiceButton.vue'
import { contactURL } from '../order/checkout'
const route=useRoute(),router=useRouter(),session=useSession()
const {data:site}=useStorefrontSite()
const externalService=computed(()=>contactURL(site.value))
const id=computed(()=>route.name==='player'?String(route.params.id):'')
const booking=computed(()=>route.query.book==='1')
const {data,pending,error,reload:refresh}=useScopedResource(()=>id.value?JSON.stringify([id.value,booking.value]):'',async signal=>{
  const p=await getPlayer(id.value,signal)
  if(String(p.id)!==id.value)throw new Error('打手资料不匹配，请重新读取')
  return p
})
const available=computed(()=>canBookPlayer(data.value,site.value?.order_purchase_enabled))
const state=computed(()=>data.value?.isOnline==null?'':Number(data.value.isOnline)!==1?'离线':data.value.canOrder===false?'忙碌':'在线')
const album=computed(()=>imageList(data.value?.albumImages))
// Re-use the list's existing history entry; a direct profile visit has no list to restore.
function directoryBack() {
  const from=router.options.history.state.back
  if(typeof from!=='string' || !/^\/players(?:\?|$)/.test(from)) return
  const target=router.resolve(from)
  if(target.name==='players' && !target.hash && Object.keys(target.query).every(k=>['q','level','online','sort'].includes(k))) return target.fullPath
}
function returnToList(event:MouseEvent) {
  if(!directoryBack() || event.defaultPrevented || event.button!==0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey)return
  event.preventDefault()
  router.back()
}
const expanded=ref(false),chatButton=ref<HTMLButtonElement>()
watch([id,()=>session.tokens.user],()=>{expanded.value=false})
// A login return may highlight the intended action, but a URL alone must never create a conversation.
watch(chatButton,async button=>{if(button && route.query.intent==='chat' && session.tokens.user){await nextTick();button.focus({preventScroll:true})}})
const skills=computed(()=>playerLabels(data.value?.skillTags))
const services=computed(()=>playerLabels(data.value?.serviceTypes))
const voice=computed(()=>safeImage(data.value?.voiceUrl))
const contacting=ref(false),issue=ref('')
let job:AbortController|undefined
watch([id,()=>session.tokens.user],()=>{job?.abort();contacting.value=false;issue.value=''},{flush:'sync'})
onScopeDispose(()=>job?.abort())
async function chat(){
  if(!id.value||!session.tokens.user||contacting.value)return
  const {signal}=job=new AbortController()
  contacting.value=true;issue.value=''
  try{
    const result=await request<{id:number|string}>('/app/players/'+positiveId(id.value)+'/chat',
      {role:'user',token:session.tokens.user,signal,method:'POST',body:{}})
    if(!signal.aborted)await router.push({name:'conversation',params:{id:positiveId(result.id)}})
  }catch(err){if(!signal.aborted)issue.value=err instanceof Error?err.message:'无法打开打手会话'}
  finally{if(!signal.aborted)contacting.value=false}
}
</script>
<template>
  <LoadFeedback :pending="pending" :error="error" @retry="refresh" />
  <template v-if="data">
    <PlayerServicePicker v-if="booking && available" :id="id" :player="data"/>
    <article v-else class="player-detail">
      <section class="profile-sheet" aria-label="打手资料">
        <div class="cover-stage">
          <MediaImage v-if="safeImage(data.coverImage)" class="cover" :src="data.coverImage" eager/>
          <div v-else class="cover plain" aria-hidden="true"></div>
          <p class="presence-pill" :class="{ online: state === '在线' }">
            <i class="presence" :class="{ online: state === '在线' }" aria-hidden="true"></i>
            <span>{{ state || '状态未知' }}</span>
            <span v-if="data.levelName" class="presence-sep">· {{ data.levelName }}</span>
          </p>
        </div>
        <div class="profile-head">
          <AvatarImage class="hero-avatar" :src="data.avatar" eager :data-shared-media="'player:'+id" data-shared-end="hero"/>
          <div class="identity">
            <div class="name-row">
              <h2>{{data.nickname}}</h2>
              <PlayerFollow :id="id" :count="data.followerCount"/>
            </div>
            <p v-if="services.length" class="service-line">{{services.join(' · ')}}</p>
          </div>
        </div>
        <div class="profile-body">
          <p v-if="data.introduction" class="introduction">{{data.introduction}}</p>
          <div v-if="data.gameLevel || skills.length" class="skill-line"><UiIcon name="svc-tag" :size="17"/><span v-if="data.gameLevel" class="level-tag">{{data.gameLevel}}</span><span v-for="skill in skills" :key="skill" class="skill-tag">{{skill}}</span></div>
          <p v-if="Number(data.priceIncreaseRate)>0" class="price-note"><UiIcon name="svc-star" :size="15"/>指定此打手加价 {{data.priceIncreaseRate}}%</p>
        </div>
        <dl v-if="data.avgRating!=null || data.orderCount!=null || data.completeRate!=null" class="profile-stats">
          <div v-if="data.avgRating!=null"><dt>服务评分</dt><dd>{{data.avgRating}}</dd></div>
          <div v-if="data.orderCount!=null"><dt>累计接单</dt><dd>{{data.orderCount}}</dd></div>
          <div v-if="data.completeRate!=null"><dt>完成率</dt><dd>{{data.completeRate}}%</dd></div>
        </dl>
      </section>
      <section v-if="voice || data.story || album.length" class="profile-content">
        <div v-if="data.story" class="content-block">
          <header class="content-heading"><UiIcon name="svc-heart" :size="19"/><h3>TA 的故事</h3></header>
          <p class="prose" :class="{clamped:data.story.length>160 && !expanded}">{{data.story}}</p>
          <button v-if="data.story.length>160" class="text-action" :aria-expanded="expanded" @click="expanded=!expanded">{{expanded?'收起故事':'展开故事'}}<UiIcon name="ui-next" :size="15" :class="{open:expanded}"/></button>
        </div>
        <div v-if="voice" class="content-block voice-block">
          <header class="content-heading"><UiIcon name="header-headset" :size="19"/><h3>语音介绍<small v-if="Number(data.voiceDuration)>0">{{data.voiceDuration}} 秒</small></h3></header>
          <div class="voice-shell">
            <audio :src="voice" controls preload="none" aria-label="打手语音介绍"/>
          </div>
        </div>
        <PlayerAlbum v-if="album.length" :urls="album" flat/>
      </section>
      <PublicReviews :id="id" subject="player"/>
      <RouterLink class="back-list-link" :to="directoryBack() || '/players'" @click.capture="returnToList"><UiIcon name="header-back" :size="16"/>返回打手列表</RouterLink>
      <footer class="profile-actions" aria-label="联系与预约">
        <p v-if="issue" role="alert">{{issue}}</p>
        <RouterLink v-if="!session.tokens.user" class="button" :to="{name:'login',query:{redirect:router.resolve({name:'player',params:{id},query:{intent:'chat'}}).fullPath}}">登录后联系打手</RouterLink>
        <button v-else ref="chatButton" class="button" :disabled="contacting" @click="chat">联系打手</button>
        <RouterLink v-if="available" class="button primary" :to="{name:'player',params:{id},query:{book:'1'}}"><UiIcon name="svc-gamepad" :size="19"/>指定此打手购买</RouterLink>
        <template v-else-if="site?.order_purchase_enabled==='false' && site.order_contact_purchase_enabled==='true'">
          <a v-if="externalService" class="button primary" :href="externalService" rel="noreferrer">联系客服购买</a>
          <CustomerServiceButton v-else label="联系客服购买"/>
        </template>
        <span v-else-if="data.orderUnavailableReason" class="muted">{{data.orderUnavailableReason}}</span>
        <span v-else-if="site?.order_purchase_enabled==='false'" class="muted">购买已暂停</span>
      </footer>
    </article>
  </template>
</template>
<style scoped>
.player-detail{min-width:0;overflow-wrap:anywhere;display:grid;gap:var(--ui-space-4)}
.profile-sheet{border-radius:22px;overflow:hidden;background:var(--surface);box-shadow:var(--theme-elevation,var(--ui-shadow))}
.cover-stage{position:relative;overflow:hidden}
.cover{display:block;width:100%;aspect-ratio:2.35}
.plain{background:linear-gradient(135deg,var(--ui-subtle),var(--line))}
.cover-stage::after{content:'';position:absolute;inset:auto 0 0;height:44%;background:linear-gradient(to top,rgb(0 0 0 / .22),transparent);pointer-events:none}
.presence-pill{position:absolute;top:12px;left:12px;z-index:1;display:inline-flex;align-items:center;gap:6px;padding:5px 11px;border-radius:var(--ui-radius-pill);background:color-mix(in srgb,var(--surface) 88%,transparent);backdrop-filter:blur(12px);-webkit-backdrop-filter:blur(12px);color:var(--text);font-size:.75rem;font-weight:600;box-shadow:0 2px 8px rgb(0 0 0 / .08)}
.presence{width:7px;height:7px;border-radius:50%;border:1.5px solid var(--muted);background:transparent;flex:none}
.presence.online{background:var(--accent);border-color:var(--accent);box-shadow:0 0 0 3px color-mix(in srgb,var(--accent) 18%,transparent)}
.presence-sep{color:var(--muted);font-weight:500}
.profile-head{display:grid;grid-template-columns:84px minmax(0,1fr);gap:var(--ui-space-3);align-items:start;padding:0 var(--ui-space-4);position:relative;z-index:1}
.hero-avatar{width:84px;height:84px;aspect-ratio:1;margin-block-start:-34px;border-radius:50%;border:4px solid var(--surface);box-shadow:0 6px 18px rgb(0 0 0 / .12)}
.identity{min-width:0;padding-block-start:10px;display:grid;gap:4px}
.name-row{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:6px 10px}
.identity h2{font-size:1.3rem;font-weight:750;letter-spacing:-.02em;overflow-wrap:anywhere}
.service-line{color:var(--muted);font-size:.8125rem;line-height:1.4}
.profile-body{padding:var(--ui-space-4) var(--ui-space-4) 0;display:grid;gap:var(--ui-space-3)}
.introduction{font-size:.9375rem;line-height:1.68;white-space:pre-wrap;color:var(--text)}
.skill-line{display:flex;flex-wrap:wrap;align-items:center;gap:6px;color:var(--text)}
.skill-line .level-tag,.skill-tag{padding:4px 11px;border-radius:var(--ui-radius-pill);background:var(--ui-subtle);color:var(--text);font-size:.78rem;line-height:1.4}
.skill-line .level-tag{background:var(--accent);color:var(--on-accent);font-weight:650}
.price-note{justify-self:start;display:inline-flex;align-items:center;gap:6px;padding:5px 12px;border-radius:var(--ui-radius-pill);background:var(--ui-subtle);color:var(--text);font-size:.8125rem;font-weight:550}
.profile-stats{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:4px;margin:var(--ui-space-4);padding:14px 8px;border-radius:16px;background:var(--ui-subtle)}
.profile-stats div{display:flex;flex-direction:column-reverse;text-align:center}
.profile-stats dd{margin:0;font-weight:750;font-size:1.2rem;font-variant-numeric:tabular-nums}
.profile-stats dt{font-size:.75rem;color:var(--muted);margin-block-start:3px}
.profile-content{border-radius:20px;background:var(--surface);box-shadow:var(--theme-elevation,var(--ui-shadow));padding:var(--ui-space-4);display:grid;gap:var(--ui-space-5)}
.content-block{display:grid;gap:var(--ui-space-2)}
.content-heading{display:flex;align-items:center;gap:var(--ui-space-2);color:var(--text)}
.content-heading h3{font-size:1rem;font-weight:650;display:flex;align-items:baseline;gap:8px}
.content-heading small{font-size:.78rem;font-weight:400;color:var(--muted)}
.text-action{justify-self:start;display:inline-flex;align-items:center;gap:4px;min-height:var(--ui-touch);padding:0;border:0;background:none;color:var(--muted);font:inherit;font-size:.8125rem}
.text-action .ui-icon{transform:rotate(90deg);transition:transform var(--ui-motion-fast) ease}.text-action .ui-icon.open{transform:rotate(-90deg)}
.prose{white-space:pre-wrap;line-height:1.7}.clamped{display:-webkit-box;-webkit-line-clamp:4;-webkit-box-orient:vertical;overflow:hidden}
.voice-shell{padding:10px 12px;border-radius:14px;background:var(--ui-subtle)}
.player-detail audio{width:100%;max-width:100%;display:block}
.back-list-link{justify-self:center;display:inline-flex;align-items:center;gap:4px;min-height:var(--ui-touch);padding:0 16px;border-radius:var(--ui-radius-pill);color:var(--muted);font-size:.875rem;font-weight:550}
.profile-actions{position:sticky;bottom:0;z-index:2;display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1.15fr);align-items:center;gap:var(--ui-space-2);margin-inline:calc(-1 * var(--ui-gutter));padding:var(--ui-space-2) var(--ui-gutter) max(env(safe-area-inset-bottom),var(--ui-space-2));background:color-mix(in srgb,var(--surface) 94%,transparent);backdrop-filter:blur(16px);-webkit-backdrop-filter:blur(16px)}
.profile-actions p{grid-column:1/-1}.profile-actions .button{border-radius:var(--ui-radius-pill);min-height:46px}
.profile-content :deep(.album-grid .media){border-radius:12px}
</style>
