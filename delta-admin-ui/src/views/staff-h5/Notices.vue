<template>
  <section class="staff-inbox" aria-label="通知收件箱">
    <WorkbenchCenter inline mode="notices" v-slot="inbox">
      <div class="inbox-line">
        <h2>{{ inbox.unread == null ? '收件箱' : inbox.unread + ' 条未读' }}</h2>
        <button type="button" class="inbox-link" :disabled="inbox.saving || !(inbox.unread || inbox.rows.some(n => !n.isRead))" @click="inbox.readAll">全部已读</button>
      </div>
      <div class="inbox-segments" role="group" aria-label="筛选本页通知">
        <button v-for="tab in tabs" :key="tab.key" type="button" :aria-pressed="tab.key === filter" @click="filter = tab.key">{{ tab.label }}</button>
      </div>
      <H5EmptyState v-if="inbox.error" type="error" :label="inbox.error" @retry="inbox.load" />
      <H5PageSkeleton v-else-if="inbox.loading && !inbox.rows.length" />
      <ul v-if="filtered(inbox.rows).length" class="inbox-list" :aria-busy="inbox.loading">
        <li v-for="item in filtered(inbox.rows)" :key="item.id" class="inbox-item">
          <div class="inbox-line"><h3>{{ item.title }}</h3><span class="inbox-status" :class="{ unread: !item.isRead }">{{ item.isRead ? '已读' : '未读' }}</span></div>
          <p class="notice-body">{{ item.content }}</p>
          <div class="inbox-line"><time :datetime="item.createdAt">{{ item.createdAt?.replace('T', ' ').slice(0, 16) }}</time>
            <button v-if="!item.isRead" class="inbox-link" type="button" :disabled="inbox.saving" @click="inbox.mark(item)">标为已读</button>
          </div>
        </li>
      </ul>
      <H5EmptyState v-else-if="!inbox.error && !inbox.loading" :label="filter === 'all' ? '暂无通知' : '本页没有符合条件的通知'" />
      <InboxPager :page="inbox.page" :has-more="inbox.hasMore" :busy="inbox.loading || inbox.saving" @change="inbox.changePage" />
    </WorkbenchCenter>
  </section>
</template>
<script setup>
import { ref } from 'vue'
import WorkbenchCenter from '@/components/WorkbenchCenter.vue'
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
import H5PageSkeleton from '@/components/h5/H5PageSkeleton.vue'
import InboxPager from './parts/InboxPager.vue'
import './parts/inbox.css'

const filter = ref('all')
const tabs = [{ key:'all', label:'全部' }, { key:'unread', label:'本页未读' }, { key:'read', label:'本页已读' }]
const filtered = rows => filter.value === 'all' ? rows : rows.filter(n => Boolean(n.isRead) === (filter.value === 'read'))
</script>
<style scoped>
.notice-body { padding:8px 0; font-size:14px; line-height:1.65; white-space:pre-wrap; overflow-wrap:anywhere; }
</style>
