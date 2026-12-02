<template>
  <div class="session-panel" :class="{ 'h5-sessions': mobile }">
    <div class="panel-header">
      <span>{{ preview ? '最近会话' : '客服会话' }}</span>
      <el-button link type="primary" :disabled="loading" :loading="visible && sessions.length > 0" @click="$emit('refresh')">刷新</el-button>
    </div>
    <label v-if="mobile && !preview" class="session-search"><H5Icon name="search" :size="18" /><input v-model.trim="search" type="search" placeholder="搜索联系人或最近一条消息" aria-label="搜索当前会话列表" /></label>
    <div class="session-list" :aria-busy="loading">
      <H5EmptyState v-if="mobile && error" type="error" :label="error" @retry="$emit('refresh')" />
      <H5PageSkeleton v-else-if="mobile && loading && !sessions.length" />
      <LoadFeedback v-else-if="!mobile" shape="list" :loading="loading && !sessions.length" :error="error" label="会话列表" @retry="$emit('refresh')" />
      <div
        v-for="s in visibleSessions"
        :key="s.id"
        class="session-item"
        :class="{ active: activeId === s.id }"
        role="button"
        tabindex="0"
        @click="$emit('select', s)"
        @keydown.enter.prevent="$emit('select', s)"
        @keydown.space.prevent="$emit('select', s)"
      >
        <div class="session-row">
          <el-avatar :src="thumbnailUrl(s.avatar || '/static/images/delta-default-avatar.png',160)" :size="38" class="session-avatar">{{ (s.targetName || '')[0] || '用' }}</el-avatar>
          <div class="session-body">
            <div class="session-top">
              <span class="session-name">{{ s.targetName || '用户 #' + s.id }}</span>
              <span class="session-time">{{ stamp(s.lastMessageAt) }}</span>
            </div>
            <MembershipBadge :tier="s.customerMembership" show-name />
            <div class="session-bottom">
              <span class="session-last-msg">{{ s.lastMessage || '暂无消息' }}</span>
              <span v-if="s.unreadCount > 0 && activeId !== s.id" class="unread-badge">{{ s.unreadCount > 99 ? '99+' : s.unreadCount }}</span>
            </div>
          </div>
        </div>
      </div>
      <H5EmptyState v-if="mobile && !loading && !error && !visibleSessions.length" :label="search ? '没有匹配的会话' : '暂无会话'" />
      <div v-else-if="!mobile && !loading && !error && !visibleSessions.length" class="empty-tip">{{ search ? '没有匹配的会话' : '暂无会话' }}</div>
    </div>
  </div>
</template>

<script setup>
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
import H5PageSkeleton from '@/components/h5/H5PageSkeleton.vue'
import { computed, ref } from 'vue'
import H5Icon from '@/components/h5/H5Icon.vue'
import MembershipBadge from '@/components/membership/MembershipBadge.vue'
import LoadFeedback from '@/components/LoadFeedback.vue'
import { thumbnailUrl } from '@/utils/image'
import { useDelayedBusy } from '@/composables/useDelayedBusy'
const props = defineProps({ sessions: { type: Array, required: true }, activeId: [Number, String], loading: Boolean, error: String, mobile: Boolean, preview: Boolean })
defineEmits(['refresh', 'select'])
const search = ref('')
const visibleSessions = computed(() => !props.mobile || !search.value ? props.sessions : props.sessions.filter(row =>
  [row.targetName, row.id, row.lastMessage].some(v => String(v ?? '').toLowerCase().includes(search.value.toLowerCase()))))
function stamp(value) {
  const date = (value || '').replace('T', ' ')
  return props.mobile ? date.slice(5, 16) : date.slice(0, 19)
}
const visible = useDelayedBusy(() => props.loading)
</script>

<style scoped>
.session-panel {
  width: 280px;
  border-right: 1px solid var(--app-border);
  display: flex;
  flex-direction: column;
  flex-shrink: 0;
}
.panel-header {
  padding: 12px 16px;
  border-bottom: 1px solid var(--app-border);
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-weight: 600;
  font-size: 15px;
}
.session-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
}
.session-item {
  padding: 12px 16px;
  cursor: pointer;
  border-bottom: 1px solid var(--app-border-soft);
  transition: background var(--delta-motion-feedback) var(--delta-motion-ease);
}
.session-item:hover { background: var(--app-surface-soft); }
.session-item.active { background: var(--app-primary-soft); border-left: 3px solid var(--app-text); }
.session-row { display: flex; align-items: center; gap: 10px; width: 100%; }
.session-avatar { flex-shrink: 0; }
.session-body { flex: 1; overflow: hidden; }
.session-top { display: flex; justify-content: space-between; align-items: center; }
.session-name { font-size: 14px; font-weight: 500; color: var(--app-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1; }
.session-time { font-size: 11px; color: var(--app-text-muted); flex-shrink: 0; margin-left: 8px; }
.session-bottom { display: flex; justify-content: space-between; align-items: center; margin-top: 4px; }
.session-last-msg { font-size: 12px; color: var(--app-text-regular); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1; }
.unread-badge {
  min-width: 18px; height: 18px; line-height: 18px; padding: 0 5px;
  font-size: 11px; color: #fff; background: #c94f59; border-radius: 10px;
  text-align: center; flex-shrink: 0; margin-left: 6px;
}

.empty-tip { text-align: center; padding: 20px; color: var(--app-text-muted); font-size: 13px; }
@media (max-width: 1024px) { .session-panel { width: 100%; border-right: 0; min-height: 0; } }
.h5-sessions { width:100%; min-width:0; min-height:0; background:var(--h5-surface); color:var(--h5-text); border:0; border-radius:var(--h5-radius); overflow:hidden; }
.h5-sessions .panel-header { padding:4px 16px; min-height:48px; border-color:var(--h5-border); }
.h5-sessions .panel-header button { min-width:44px; min-height:44px; }
.h5-sessions .session-item { padding:14px 0; margin:0 16px; border-color:var(--h5-border); }
.h5-sessions .session-item:last-child { border:0; }
.h5-sessions .session-item:focus-visible { outline:2px solid var(--h5-accent); outline-offset:-2px; }
.h5-sessions .session-item:active { background:var(--h5-soft); }
.h5-sessions .session-name { color:var(--h5-text); font-weight:650; }
.h5-sessions :is(.session-time,.session-last-msg,.empty-tip) { font-size:12px; color:var(--h5-muted); }
.h5-sessions .unread-badge { background:var(--h5-accent-soft); color:var(--h5-accent); font-weight:700; }
.session-search { display:flex; flex:none; align-items:center; gap:8px; margin:10px 12px 0; padding:0 10px; border-radius:10px; background:var(--h5-soft); color:var(--h5-muted); }
.session-search input { background:transparent; border:0; width:100%; min-height:44px; min-width:0; color:var(--h5-text); font:inherit; font-size:14px; }
</style>
