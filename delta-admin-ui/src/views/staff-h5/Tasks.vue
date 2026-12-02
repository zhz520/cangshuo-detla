<template>
  <section class="staff-inbox" aria-label="任务队列">
    <header class="inbox-hero">
      <h2>{{ handled ? '今日已处理' : '待处理任务' }}</h2>
      <strong class="inbox-number">{{ (handled ? summary?.handledToday : summary?.pending) ?? '—' }}</strong>项
      <p>{{ summary?.urgent ?? '—' }} 项紧急 · {{ summary?.unread ?? '—' }} 项未读</p>
    </header>
    <H5EmptyState v-if="store.error" type="error" :label="store.error" @retry="store.refresh" />
    <div class="inbox-segments" role="group" aria-label="任务状态">
      <button type="button" :aria-pressed="!handled" @click="selectTab(false)">待处理</button>
      <button type="button" :aria-pressed="handled" @click="selectTab(true)">已处理</button>
    </div>
    <template v-if="handled">
      <h2>业务记录</h2>
      <div v-if="recordLinks.length" class="inbox-list">
        <RouterLink v-for="link in recordLinks" :key="link.path" class="inbox-menu-row" :to="link.path">
          <H5Icon name="archive" /><strong>{{ link.title }}</strong><H5Icon name="chevron" />
        </RouterLink>
      </div>
      <p class="inbox-meta">上方为今日办结总数，明细按业务查询。</p>
    </template>
    <WorkbenchCenter v-else inline :initial-kind="initialKind" v-slot="queue">
      <div class="queue-tools">
        <select aria-label="待办分类" :value="queue.kind" @change="queue.setKind($event.target.value)">
          <option value="">全部分类</option>
          <option v-for="entry in queue.categories" :key="entry.kind" :value="entry.kind">{{ entry.label }}</option>
        </select>
        <select aria-label="待办筛选" :value="queue.filter" @change="queue.setFilter($event.target.value)">
          <option value="ALL">全部状态</option><option value="URGENT">紧急</option><option value="UNREAD">未读</option>
        </select>
        <button type="button" class="inbox-link" :disabled="!queue.unread || queue.saving" @click="queue.readAll">全部已读</button>
      </div>
      <H5EmptyState v-if="queue.error" type="error" :label="queue.error" @retry="queue.load" />
      <H5PageSkeleton v-else-if="queue.loading && !queue.rows.length" />
      <ul v-if="queue.rows.length" class="inbox-list" aria-label="待处理列表" :aria-busy="queue.loading">
        <li v-for="item in queue.rows" :key="item.kind + ':' + item.id" class="inbox-item">
          <div class="inbox-line"><h3>{{ item.title }}</h3><span class="inbox-status" :class="{ urgent: item.urgent }">{{ item.urgent ? '紧急' : '待处理' }}</span></div>
          <p class="queue-ref">{{ item.reference || '编号 ' + item.id }}</p>
          <div class="inbox-line queue-footer">
            <small>{{ item.since?.replace('T', ' ').slice(0, 16) }}{{ item.unread ? ' · 未读' : '' }}</small>
            <div class="inbox-actions">
              <button v-if="item.unread" type="button" class="inbox-link" :disabled="queue.saving" @click="queue.mark(item)">已读</button>
              <button type="button" class="queue-go" :disabled="queue.saving" @click="queue.go(item)">去处理</button>
            </div>
          </div>
        </li>
      </ul>
      <H5EmptyState v-else-if="!queue.loading && !queue.error" label="没有符合条件的待办" />
      <InboxPager :page="queue.page" :has-more="queue.hasMore" :busy="queue.loading || queue.saving" @change="queue.changePage" />
    </WorkbenchCenter>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import WorkbenchCenter from '@/components/WorkbenchCenter.vue'
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
import H5PageSkeleton from '@/components/h5/H5PageSkeleton.vue'
import H5Icon from '@/components/h5/H5Icon.vue'
import { useWorkbenchStore } from '@/stores/workbench'
import { useUserStore } from '@/stores/user'
import { visibleNavigationRoutes } from '@/utils/navigation'
import { can } from '@/utils/staff-permissions'
import { platformFeatureAllowed } from '@/utils/platform-feature-visibility'
import { taskPaths } from '@/utils/workbench-links'
import { h5Path } from '@/utils/h5-route'
import InboxPager from './parts/InboxPager.vue'
import './parts/inbox.css'

const store = useWorkbenchStore(), user = useUserStore()
const route = useRoute(), router = useRouter()
const summary = computed(() => store.summary)
const handled = computed(() => route.query.tab === 'handled')
const initialKind = computed(() => typeof route.query.kind === 'string' ? route.query.kind : '')
function selectTab(done) {
  router.replace({ path: route.path, query: { ...route.query, tab: done ? 'handled' : undefined } })
}
// 1.36 returns one completed count, not a completed-task feed. Only link to authorized source records.
const countedKinds = new Set(['ASSIGN','COMPLAINT','WITHDRAW','DEPOSIT_REFUND','GRAB_RISK','RELAY','REPLACE','MATERIAL','IDENTITY','PRIVACY','REFUND'])
const recordLinks = computed(() => {
  const allowed = visibleNavigationRoutes(router.options.routes, user.role, can, platformFeatureAllowed)
  const paths = new Set(summary.value?.categories?.filter(c => countedKinds.has(c.kind)).map(c => taskPaths[c.kind]))
  return [...paths].filter(path => allowed.has(path)).map(path => ({ path: h5Path(path), title: allowed.get(path).title }))
})
</script>
<style scoped>
.queue-tools { display:flex; flex-wrap:wrap; align-items:center; gap:8px; }
.queue-tools select { min-height:44px; min-width:0; max-width:100%; padding:0 6px; border:1px solid var(--h5-border); border-radius:10px; background:var(--h5-surface); color:var(--h5-text); font-size:14px; }
.queue-tools button { margin-left:auto; }
.queue-ref { padding:5px 0; color:var(--h5-muted); overflow-wrap:anywhere; font-variant-numeric:tabular-nums; }
.queue-footer { flex-wrap:wrap; }
.queue-footer .inbox-actions { margin-left:auto; }
.queue-go { min-height:44px; padding:0 14px; border:0; border-radius:10px; background:var(--h5-accent-soft); color:var(--h5-accent); font-weight:650; }
</style>
