<template>
  <div class="profile-page">
    <div class="identity-card">
      <StaffAvatar :size="60" :thumbnail-width="160" />
      <div><strong>{{ user.nickname || '工作人员' }}</strong><span>{{ demo ? '演示账号 · 只读' : user.role === 'admin' ? '平台管理员' : '客服' }}</span></div>
    </div>
    <section v-if="!demo" class="profile-group">
      <h2>账号与通知</h2>
      <button type="button" @click="edit = true"><H5Icon name="user" /><span>编辑资料<small>个人头像、昵称</small></span><H5Icon name="chevron" /></button>
      <RouterLink to="/h5/wechat-binding"><H5Icon name="wechat" /><span>公众号消息通知</span><H5Icon name="chevron" /></RouterLink>
      <RouterLink to="/h5/notices"><H5Icon name="bell" /><span>系统通知<small v-if="workbench.summary?.systemUnread">{{ workbench.summary.systemUnread }} 条未读</small></span><H5Icon name="chevron" /></RouterLink>
      <button type="button" @click="password = true"><H5Icon name="lock" /><span>修改密码</span><H5Icon name="chevron" /></button>
    </section>
    <section class="profile-group">
      <h2>系统偏好</h2>
      <button type="button" aria-haspopup="dialog" @click="chooseTheme = true"><H5Icon :name="current.icon" /><span>主题外观</span><small>{{ current.label }}</small><H5Icon name="chevron" /></button>
      <a href="/"><H5Icon name="monitor" /><span>电脑版</span><H5Icon name="chevron" /></a>
      <button type="button" class="sign-out" :disabled="signingOut" @click="confirmExit = true"><H5Icon name="logout" /><span>退出登录</span><H5Icon name="chevron" /></button>
    </section>
    <H5BottomSheet v-model="chooseTheme" title="主题外观"><div class="theme-choices">
      <button v-for="t in h5Themes" :key="t.id" type="button" :data-theme-option="t.id" :aria-pressed="h5Theme === t.id" @click="selectTheme(t.id)">
        <H5Icon :name="t.icon" />{{ t.label }}<H5Icon v-if="t.id === h5Theme" name="check" />
      </button>
    </div></H5BottomSheet>
    <H5BottomSheet v-model="confirmExit" title="退出当前账号？"><div class="theme-choices">
      <button type="button" class="sign-out" :disabled="signingOut" @click="logout">确认退出</button>
      <button type="button" @click="confirmExit = false">取消</button>
    </div></H5BottomSheet>
    <template v-if="!demo">
      <ProfileEditDialog v-model="edit" @saved="user.updateProfile" />
      <PasswordChangeDialog v-model="password" @changed="logout" />
    </template>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { h5Theme, h5Themes, setH5Theme } from '@/utils/h5-theme'
import { useUserStore } from '@/stores/user'
import { useChatStore } from '@/stores/chat'
import { useWorkbenchStore } from '@/stores/workbench'
import { isDemoSession } from '@/utils/staff-permissions'
import { deferredOverlay } from '@/utils/deferred-overlay'
import H5Icon from '@/components/h5/H5Icon.vue'
import H5BottomSheet from '@/components/h5/H5BottomSheet.vue'
import StaffAvatar from '@/components/StaffAvatar.vue'
const ProfileEditDialog = deferredOverlay(() => import('@/components/ProfileEditDialog.vue'))
const PasswordChangeDialog = deferredOverlay(() => import('@/components/PasswordChangeDialog.vue'))
const router = useRouter(), user = useUserStore(), chat = useChatStore(), workbench = useWorkbenchStore()
const demo = computed(isDemoSession), edit = ref(false), password = ref(false), chooseTheme = ref(false)
const confirmExit = ref(false), signingOut = ref(false)
const current = computed(() => h5Themes.find(t => t.id === h5Theme.value))
function selectTheme(id) { setH5Theme(id); chooseTheme.value = false }
async function logout() {
  if (signingOut.value) return
  signingOut.value = true
  try {
    await user.logout()
    chat.stop()
    await router.replace('/h5/login')
  } finally { signingOut.value = false }
}
</script>
<style scoped>
.profile-page { display:grid; gap:16px; }
.identity-card,.profile-group { background:var(--h5-surface); border-radius:18px; padding:16px; }
.identity-card { display:flex; align-items:center; min-height:100px; gap:16px; }
.identity-card>div { display:grid; gap:4px; overflow-wrap:anywhere; }
.identity-card strong { font-size:22px; }.identity-card span:not(.staff-avatar),small { color:var(--h5-muted); font-size:13px; }
.profile-group h2 { margin:0 0 6px; font-size:17px; }
.profile-group :is(button,a),.theme-choices button { width:100%; min-height:54px; display:flex; align-items:center; gap:13px; padding:8px 0; border:0; text-decoration:none; background:none; text-align:left; color:var(--h5-text); font:inherit; font-weight:600; cursor:pointer; }
.profile-group :is(button,a)>span { flex:1; }.profile-group small { display:block; font-weight:400; }.profile-group :is(button,a)>:last-child:not(span) { width:16px; color:var(--h5-muted); }
.profile-group .sign-out> :first-child,.theme-choices .sign-out { color:var(--h5-red); }
.theme-choices button { padding-inline:12px; }.theme-choices [aria-pressed=true] { color:var(--h5-blue); }.theme-choices svg:last-child:not(:first-child){ margin-inline-start:auto; }
</style>
