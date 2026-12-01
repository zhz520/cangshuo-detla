<script setup lang="ts">
import { computed,onMounted,ref,watch } from 'vue'
import TechSupportFooter from './TechSupportFooter.vue'
import { useTheme } from '../../app/theme'
import { useRoute } from 'vue-router'
import { useNoticeCounts } from '../chat/useNoticeCounts'
import { useSession } from '../../integrations/session'
import SettingsGroup from './SettingsGroup.vue'
import SettingsRow from './SettingsRow.vue'
import ConfirmPrompt from '../../shared/ConfirmPrompt.vue'
import { useStorefrontSite } from '../../app/site'
import { staffDestination } from '../workforce/api'
import { revokeSession } from './api'
import UiIcon from '../../shared/UiIcon.vue'
const session=useSession(),busy=ref(false),message=ref('')
const { options,selection,set,refreshTheme }=useTheme()
const appearances=computed(()=>['',...options.value])
function stepTheme(e:KeyboardEvent){
  if(e.metaKey||e.altKey||e.ctrlKey||!(e.currentTarget instanceof HTMLElement))return
  const choices=appearances.value, i=choices.indexOf(selection.value)
  let next:number
  if(e.key==='Home')next=0
  else if(e.key==='End')next=choices.length-1
  else if(e.key==='ArrowRight'||e.key==='ArrowDown')next=(i+1)%choices.length
  else if(e.key==='ArrowLeft'||e.key==='ArrowUp')next=(i-1+choices.length)%choices.length
  else return
  e.preventDefault()
  set(choices[next])
  e.currentTarget.querySelectorAll<HTMLButtonElement>('[role=radio]')[next]?.focus({preventScroll:true})
}
const route=useRoute(),{system:unread}=useNoticeCounts('user',()=>route.name==='services'?session.tokens.user:'')
onMounted(()=>void refreshTheme(true))
const confirming=ref(false),{data:site}=useStorefrontSite()
const staffLogin=computed(()=>staffDestination(site.value?.staff_web_url,location.origin))
watch(()=>[session.tokens.user,session.tokens.guest],()=>{confirming.value=false},{flush:'sync'})
const accountItems=[['编辑资料','/account/profile','svc-user'],['账号与安全','/account/security','ui-shield'],['实名认证','/account/identity','svc-identity'],['隐私与注销','/account/privacy','ui-lock']] as const
const sections=[
  {title:'权益与资产',items:[['余额与流水','/wallet','svc-wallet'],['会员等级','/account/membership','svc-member'],['优惠券','/account/coupons','menu-coupon'],['邀请好友','/account/invites','svc-share'],['消费排行','/display','category-challenge']]},
  {title:'通知设置',items:[['通知','/inbox','header-bell'],['公众号通知','/account/wechat-notifications','svc-wechat']]},
  {title:'服务与记录',items:[['收藏与关注','/account/library','menu-heart'],['投诉记录','/complaints','menu-review'],['游客订单','/orders/lookup','menu-order'],['入驻申请与进度','/work/player/apply','svc-player']]},
  {title:'关于',items:[['用户协议','/legal/terms','ui-doc'],['隐私政策','/legal/privacy','ui-lock'],['关于我们','/legal/about','svc-info']]},
] as const
async function out(){
  if(!confirming.value||busy.value)return
  confirming.value=false
  const role=session.tokens.user?'user':'guest',token=session.tokens[role]
  if(!token||busy.value)return
  busy.value=true;message.value=''
  try{await revokeSession(role,token)}
  catch{message.value='服务端退出未确认，本机已退出。'}
  finally{if(session.tokens[role]===token)session.setToken(role,'');busy.value=false}
}
</script>
<template>
  <div class="settings-page">
    <SettingsGroup title="账号与安全">
      <SettingsRow v-for="[label,url,icon] in accountItems" :key="url" :icon="icon" :label="label" :to="url"/>
    </SettingsGroup>
    <SettingsGroup v-if="options.length" title="外观与偏好">
      <div class="appearance-row">
        <span class="appearance-label">显示主题</span>
        <div class="theme-switch" role="radiogroup" aria-label="显示主题" @keydown="stepTheme">
          <button v-for="theme in appearances" :key="theme" type="button" role="radio" :aria-checked="selection===theme" :tabindex="selection===theme?0:-1" @click="set(theme)">
            <UiIcon :name="!theme?'ui-auto':theme==='dark'?'ui-moon':'ui-sun'" :size="24"/><span>{{!theme?'跟随站点':theme==='dark'?'深色':'浅色'}}</span>
          </button>
        </div>
      </div>
    </SettingsGroup>
    <SettingsGroup v-for="group in sections" :key="group.title" :title="group.title">
      <SettingsRow v-for="[label,url,icon] in group.items" :key="url" :icon="icon" :label="label" :to="url" :value="url==='/inbox' && unread ? (unread>99?'99+':String(unread)):undefined"/>
      <SettingsRow v-if="group.title==='服务与记录' && session.tokens.user" icon="menu-order" label="待办事项" to="/work/tasks"/>
      <SettingsRow v-if="group.title==='关于' && staffLogin" icon="svc-identity" label="工作人员登录" to="/work/staff"/>
    </SettingsGroup>
    <button v-if="session.tokens.user||session.tokens.guest" class="button sign-out" :disabled="busy" @click="confirming=true">{{session.tokens.user?'退出登录':'退出游客会话'}}</button>
    <ConfirmPrompt :open="confirming" :title="session.tokens.user?'退出当前账号？':'退出游客会话？'" action-label="确认退出" @dismiss="confirming=false" @confirm="out"/>
  <p v-if="message" role="status">{{ message }}</p>
  <TechSupportFooter />
  </div>
</template>

<style scoped>
.settings-page { display:grid; gap:var(--ui-space-5); }
.appearance-row { display:grid; gap:var(--ui-space-3); padding-block:var(--ui-space-2); }
.appearance-label { font-size:.9375rem; font-weight:600; color:var(--text); }
.theme-switch { display:grid; grid-auto-flow:column; grid-auto-columns:minmax(0,1fr); gap:var(--ui-space-2); }
.theme-switch button {display:grid;justify-items:center;align-content:center;gap:var(--ui-space-1);min-height:64px;min-inline-size:0;padding:var(--ui-space-1);border:0;border-radius:var(--ui-radius-sm);background:transparent;color:var(--muted);font-size:var(--ui-font-caption);font-weight:550}
.theme-switch button[aria-checked=true] {color:var(--text);font-weight:650}
.theme-switch button::after {content:"";inline-size:1.25rem;block-size:3px;border-radius:var(--ui-radius-pill);background:currentColor;transform:scaleX(.5);opacity:0;transition:opacity var(--ui-motion-fast),transform var(--ui-motion-normal) var(--ease)}
.theme-switch button[aria-checked=true]::after {transform:none;opacity:1}
.theme-switch button:focus-visible {outline:2px solid var(--focus);outline-offset:-2px}
.sign-out { width:100%; min-height:50px; border-radius:var(--ui-radius-md); color:var(--ui-error); background:var(--surface); font-weight:600; box-shadow:var(--theme-elevation,var(--ui-shadow)); }
</style>
