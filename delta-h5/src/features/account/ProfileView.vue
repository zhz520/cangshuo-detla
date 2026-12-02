<script setup lang="ts">
import UiIcon from '../../shared/UiIcon.vue'
import AccessEntry from '../../shared/AccessEntry.vue'
import { computed,ref,watch } from 'vue'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import { uploadPublicImage } from '../../shared/publicImage'
import AvatarImage from '../../shared/AvatarImage.vue'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import AccountUid from './AccountUid.vue'
import MembershipBadge from '../../components/membership/MembershipBadge.vue'
import { membership } from './accountSummary'
import { membershipPresentation } from './membershipPresentation'
import { getProfile, updateProfile, type ProfileEdits } from './api'
const session=useSession()
const {data,pending,error,reload}=useScopedResource(()=>session.tokens.user,
  signal=>getProfile(session.tokens.user,signal))
const member=useScopedResource(()=>session.tokens.user,s=>membership(session.tokens.user,s))
const details=computed(()=>member.data.value && membershipPresentation(member.data.value))
const nickname=ref(''),avatar=ref(''),busy=ref(false),issue=ref(''),notice=ref('')
const bio=ref(''), publicShowReviews=ref(false), publicShowFollows=ref(false)
watch(data,value=>{
  nickname.value=value?.nickname??''; avatar.value=value?.avatar??''; bio.value=value?.bio??''
  publicShowReviews.value=value?.publicShowReviews===true; publicShowFollows.value=value?.publicShowFollows===true
})
const bioLength=computed(()=>Array.from(bio.value.trim().replace(/\s+/gu,' ')).length)
function phoneLabel(phone:string|undefined){return !phone?'未绑定':/^1\d{10}$/.test(phone)?phone.slice(0,3)+'****'+phone.slice(-4):phone}
async function image(e:Event){
  const el=e.target as HTMLInputElement,file=el.files?.item(0),token=session.tokens.user
  el.value=''
  if(!token||!file||busy.value||!data.value)return
  busy.value=true;issue.value='';notice.value=''
  try{const url=await uploadPublicImage('user',token,file);if(token===session.tokens.user){avatar.value=url;notice.value='头像已更新，记得保存资料'}}
  catch(err){issue.value=err instanceof Error?err.message:'头像上传未确认'}
  finally{busy.value=false}
}
async function save(){
  const token=session.tokens.user
  if(!token||busy.value||pending.value||!nickname.value.trim()||bioLength.value>160||!data.value)return
  busy.value=true;issue.value='';notice.value=''
  try{
    const before=data.value, edits:Partial<ProfileEdits>={}
    const signature=bio.value.trim().replace(/\s+/gu,' ')
    if(nickname.value.trim() !== before.nickname)edits.nickname=nickname.value.trim()
    if(avatar.value !== (before.avatar??''))edits.avatar=avatar.value
    if(signature !== (before.bio??''))edits.bio=signature
    if(publicShowReviews.value !== (before.publicShowReviews===true))edits.publicShowReviews=publicShowReviews.value
    if(publicShowFollows.value !== (before.publicShowFollows===true))edits.publicShowFollows=publicShowFollows.value
    if(Object.keys(edits).length)await updateProfile(token,edits)
    if(token===session.tokens.user){await reload();if(token===session.tokens.user && !error.value)notice.value='资料已保存'}
  }catch(err){issue.value=err instanceof Error?err.message:'保存未确认'}finally{busy.value=false}
}
</script>
<template>
  <AccessEntry v-if="!session.tokens.user" to="/login?redirect=/account/profile">登录后编辑资料</AccessEntry>
  <LoadFeedback v-else :pending="pending&&!data" :error="error" @retry="reload" />
  <form v-if="data" class="profile-form" @submit.prevent="save">
    <section class="card avatar-stage account-tier-tone" :data-tier-tone="details?.tone" aria-label="头像设置">
      <div class="avatar-ring">
        <AvatarImage :src="avatar" alt="当前头像" class="avatar account-tier-avatar" />
        <span class="camera-badge" aria-hidden="true"><UiIcon name="ui-camera" :size="15"/></span>
      </div>
      <MembershipBadge v-if="details" :tier="details.tier" show-name/>
      <label class="button avatar-upload">
        <UiIcon name="ui-camera" :size="17"/>
        <span>更换头像</span>
        <input type="file" accept="image/jpeg,image/png,image/webp" :disabled="busy||pending" @change="image">
      </label>
    </section>

    <section class="card field-card" aria-label="基本信息">
      <label class="control">
        <span class="field-label"><span>昵称</span><small>{{ nickname.length }}/30</small></span>
        <span class="nick-wrap">
          <input v-model="nickname" maxlength="30" placeholder="输入昵称" :disabled="busy||pending" required>
          <button v-if="nickname" type="button" class="clear-nick" aria-label="清空昵称" @click="nickname=''"><UiIcon name="ui-close" :size="15"/></button>
        </span>
      </label>
    </section>

    <section class="card field-card" aria-label="主页设置">
      <label class="control">
        <span class="field-label"><span>个性签名</span><small>{{ bioLength }}/160</small></span>
        <textarea v-model="bio" rows="3" :aria-invalid="bioLength>160" :disabled="busy||pending" placeholder="写下想展示在主页的一句话"></textarea>
      </label>
      <p v-if="bioLength>160" class="status-msg" role="alert">个性签名不能超过 160 字</p>
      <fieldset class="privacy-options" :disabled="busy||pending">
        <legend>主页公开范围</legend>
        <label><span>公开我的非匿名评价</span><input type="checkbox" v-model="publicShowReviews"></label>
        <label><span>公开我关注的打手</span><input type="checkbox" v-model="publicShowFollows"></label>
      </fieldset>
    </section>
    <section class="card info-card" aria-label="账号信息">
      <div class="info-row">
        <span class="info-key">手机号</span>
        <strong>{{ phoneLabel(data.phone) }}</strong>
      </div>
      <div class="info-row">
        <span class="info-key">用户编号</span>
        <AccountUid :id="data.uid ?? data.id"/>
      </div>
    </section>

    <button class="button primary save-btn" :disabled="busy||pending||!nickname.trim()||bioLength>160">保存资料</button>
    <p v-if="issue" class="status-msg" role="alert">{{ issue }}</p>
    <p v-if="notice" class="status-msg ok" role="status">{{ notice }}</p>
  </form>
</template>
<style scoped>
.profile-form { display: grid; gap: var(--ui-space-4); }
.avatar-stage { display: grid; justify-items: center; gap: var(--ui-space-3); padding: var(--ui-space-6) var(--ui-space-4); border-radius: var(--ui-radius-lg); }
.avatar-stage { background-image:linear-gradient(138deg,color-mix(in srgb,var(--tier-accent) 18%,transparent),transparent 65%); }
.avatar-ring { position: relative; width: 88px; height: 88px; }
.avatar { width: 88px; height: 88px; aspect-ratio: 1; border-radius: 50%; }
.camera-badge {
  position: absolute; right: 0; bottom: 0; width: 28px; height: 28px; border-radius: 50%;
  display: grid; place-items: center; background: var(--accent); color: var(--on-accent);
  box-shadow: 0 0 0 2.5px var(--surface);
}
.avatar-upload {
  position: relative; overflow: hidden; min-height: 38px; padding: 6px 16px;
  border-radius: var(--ui-radius-pill); background: var(--ui-subtle); color: var(--text);
  font-size: .875rem; font-weight: 600;
}
.avatar-upload input { position: absolute; inset: 0; opacity: 0; width: 100%; cursor: pointer; }
.avatar-upload:focus-within { outline: 2px solid color-mix(in srgb, var(--focus) 28%, transparent); outline-offset: 2px; }
.field-card textarea { resize:vertical; }
.privacy-options { border:0; min-width:0; margin:16px 0 0; padding:0; }
.privacy-options legend { font-size:.875rem; font-weight:600; margin-bottom:4px; }
.privacy-options label { display:flex; align-items:center; justify-content:space-between; gap:12px; min-height:44px; font-size:.9375rem; }
.privacy-options input { width:20px; height:20px; accent-color:var(--accent); }
.field-card { padding: var(--ui-space-4); border-radius: var(--ui-radius-lg); }
.field-label { display: flex; justify-content: space-between; align-items: center; font-size: .875rem; font-weight: 600; }
.field-label small { color: var(--muted); font-weight: 500; font-variant-numeric: tabular-nums; }
.nick-wrap { position: relative; display: flex; align-items: center; }
.nick-wrap input { padding-inline-end: 40px; border-radius: var(--ui-radius-md); }
.clear-nick {
  position: absolute; right: 4px; width: 34px; height: 34px; display: grid; place-items: center;
  border: 0; border-radius: 50%; background: transparent; color: var(--muted);
}
.info-card { display: grid; gap: var(--ui-space-3); padding: var(--ui-space-4); border-radius: var(--ui-radius-lg); }
.info-row { display: flex; align-items: center; justify-content: space-between; gap: var(--ui-space-3); min-height: 36px; font-size: .9375rem; }
.info-key { color: var(--muted); font-size: .875rem; }
.save-btn { min-height: 48px; border-radius: var(--ui-radius-pill); font-size: 1rem; }
.status-msg { text-align: center; font-size: .875rem; color: var(--ui-error); }
.status-msg.ok { color: var(--muted); }
</style>
