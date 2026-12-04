<script setup lang="ts">
import { ref,watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../integrations/session'
import { request } from '../../integrations/http'
import { useScopedResource } from '../../shared/useScopedResource'
import { usePublicResource } from '../../shared/useResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import AvatarImage from '../../shared/AvatarImage.vue'
import PublicUserLink from '../../shared/PublicUserLink.vue'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import { isHiddenIdentity, type PublicUserIdentity } from '../../shared/publicUser'
const route=useRoute(),session=useSession(),tab=ref<'rank'|'feed'>(route.query.tab==='feed'?'feed':'rank')
type Privacy={spendRankVisible:boolean;spendRankPublicProfile:boolean;purchaseFeedConsent:boolean}
type DisplayRow=PublicUserIdentity & {avatar?:string;nickname?:string;spend?:string|number;product_name?:string}
const endpoint='/user/display/privacy'
const publicRows=usePublicResource(()=>tab.value==='rank'?'public:spend-ranking':'public:purchase-feed',
  key=>request<{enabled:boolean;items:DisplayRow[]}>('/app/display/'+key.split(':')[1]))
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.user,
  signal=>request<Privacy>(endpoint,{role:'user',token:session.tokens.user,signal}))
const form=ref<Privacy>(),busy=ref(false),notice=ref(''),issue=ref('')
watch(data,settings=>{form.value=settings?{
  spendRankVisible:settings.spendRankVisible,
  spendRankPublicProfile:settings.spendRankVisible&&settings.spendRankPublicProfile===true,
  purchaseFeedConsent:settings.purchaseFeedConsent,
}:undefined})
// 关闭消费榜展示时一并关闭榜单主页入口，保存后回读个人设置和公开榜单。
async function save(){
  const token=session.tokens.user, payload=form.value
  if(!token||!payload||pending.value||busy.value)return
  busy.value=true;notice.value='';issue.value=''
  try{
    await request(endpoint,{method:'PUT',role:'user',token,body:{...payload,spendRankPublicProfile:payload.spendRankVisible&&payload.spendRankPublicProfile}})
    if(token===session.tokens.user){await Promise.all([reload(),publicRows.refresh()]);if(data.value)notice.value='已保存展示设置'}
  }catch(err){if(token===session.tokens.user)issue.value=err instanceof Error?err.message:'设置结果未确认'}
  finally{busy.value=false}
}
const publicRankUser = (item:DisplayRow) => item.anonymous===false && !isHiddenIdentity(item.isGuest)
</script>
<template>
  <nav class="choice-tabs" aria-label="消费动态"><button class="button" :aria-pressed="tab==='rank'" :class="{primary:tab==='rank'}" @click="tab='rank'">消费排行</button><button class="button" :aria-pressed="tab==='feed'" :class="{primary:tab==='feed'}" @click="tab='feed'">最近购买</button></nav>
  <LoadFeedback v-if="session.tokens.user" :pending="pending&&!data" :error="error" @retry="reload" />
  <form v-if="form" class="card stack" @submit.prevent="save">
    <h2>展示设置</h2>
    <label class="check"><input v-model="form.spendRankVisible" type="checkbox" :disabled="busy||pending" @change="!form.spendRankVisible && (form.spendRankPublicProfile=false)">在消费排行展示脱敏昵称和月净消费</label>
    <label class="check"><input v-model="form.spendRankPublicProfile" type="checkbox" :disabled="busy||pending||!form.spendRankVisible">在消费排行公开昵称与主页</label>
    <label class="check"><input v-model="form.purchaseFeedConsent" type="checkbox" :disabled="busy||pending">在购买动态展示脱敏昵称和商品</label>
    <button class="button" :disabled="busy||pending">保存展示设置</button><p v-if="notice" role="status">{{ notice }}</p><p v-if="issue" role="alert">{{ issue }}</p>
  </form>
  <LoadFeedback :pending="publicRows.pending.value" :error="publicRows.error.value" :empty="publicRows.data.value?.enabled!==false && publicRows.data.value?.items.length===0" @retry="publicRows.refresh" />
  <p v-if="publicRows.data.value?.enabled===false && !publicRows.error.value" class="empty">本站未开启{{ tab==='rank'?'消费排行':'最近购买' }}</p>
  <ol v-if="publicRows.data.value?.enabled && publicRows.data.value.items.length" class="card public-list" :aria-label="tab==='rank'?'消费排名':'购买动态'">
    <li v-for="(item,index) in publicRows.data.value.items" :key="index" class="row">
      <span v-if="tab==='rank'" class="position" aria-hidden="true">{{index+1}}</span>
      <PublicUserLink v-if="tab==='rank'" :identity="publicRankUser(item) ? item : undefined"
        :aria-label="publicRankUser(item) ? '查看'+(item.nickname || '用户')+'的主页' : undefined">
        <AvatarImage :src="isHiddenIdentity(item.anonymous) ? undefined : item.avatar" class="avatar" />
      </PublicUserLink>
      <div>
        <h2><PublicUserLink :identity="tab==='rank' && publicRankUser(item) ? item : undefined">{{ item.nickname || '匿名玩家' }}</PublicUserLink></h2>
        <MembershipBadge v-if="tab==='rank' && publicRankUser(item)" :tier="item.customerMembership" show-name />
        <p>{{ tab==='rank'?'本月净消费 ¥'+(item.spend??'—'):'购买了 '+(item.product_name||'服务') }}</p>
      </div>
    </li>
  </ol>
</template>
<style scoped>
.public-list { list-style:none; display:grid; gap:var(--ui-space-1); padding-block:var(--ui-space-2); }
.row { display:flex; align-items:center; gap:var(--ui-space-3); padding-block:var(--ui-space-2); overflow-wrap:anywhere; }
.position { min-width:2ch; color:var(--muted); font-variant-numeric:tabular-nums; }
.avatar { flex:none; width:40px; aspect-ratio:1; border-radius:50%; }
</style>
<style scoped src="./choice-tabs.css"></style>
