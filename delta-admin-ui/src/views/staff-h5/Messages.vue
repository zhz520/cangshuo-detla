<template>
  <section class="staff-inbox" aria-label="消息入口">
    <div class="inbox-list">
      <RouterLink v-if="chatAllowed" class="inbox-menu-row" to="/h5/chat/service">
        <H5Icon name="headset" /><strong>客服会话</strong>
        <b v-if="chatCount" class="inbox-count" :aria-label="chatCount + ' 个未读会话'">{{ badge(chatCount) }}</b><H5Icon name="chevron" />
      </RouterLink>
      <RouterLink class="inbox-menu-row" to="/h5/notices">
        <H5Icon name="bell" /><strong>系统通知</strong>
        <b v-if="noticeCount" class="inbox-count" :aria-label="noticeCount + ' 条未读通知'">{{ badge(noticeCount) }}</b><H5Icon name="chevron" />
      </RouterLink>
    </div>
    <H5EmptyState v-if="workbench.error" type="error" :label="workbench.error" @retry="workbench.refresh" />
    <ChatSessionPanel v-if="chatAllowed" mobile preview :sessions="sessions" :loading="loading" :error="error"
      @select="openSession" @refresh="load" />
  </section>
</template>

<script setup>
import { computed, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useWorkbenchStore } from '@/stores/workbench'
import { useChatStore } from '@/stores/chat'
import { csChatSessionList } from '@/api/chat'
import { can } from '@/utils/staff-permissions'
import { useLoadTask } from '@/composables/useLoadTask'
import H5Icon from '@/components/h5/H5Icon.vue'
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
import ChatSessionPanel from '@/views/chat/ChatSessionPanel.vue'
import './parts/inbox.css'

const router = useRouter(), workbench = useWorkbenchStore(), chat = useChatStore()
const chatAllowed = computed(() => can('chat.manage'))
const chatCount = computed(() => workbench.summary?.chatUnreadSessions)
const noticeCount = computed(() => workbench.summary?.systemUnread)
const badge = n => n > 99 ? '99+' : n
const { data: sessions, loading, error, run: load } = useLoadTask(async () => {
  if (!chatAllowed.value) return []
  const { data } = await csChatSessionList({ pageNum:1, pageSize:10, type:'USER_CS' }, { silent:true, loading:false })
  return data?.records || data || []
}, [])
watch([chatAllowed, () => chat.newMessage, () => chat.badgeSignal], load, { immediate:true })
function openSession(session) {
  router.push({ path:'/h5/chat/service', query:{ sessionId:String(session.id) } })
}
</script>
