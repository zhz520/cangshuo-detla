<template>
  <div class="module-directory">
    <label class="search"><H5Icon name="search" /><input v-model.trim="query" type="search" placeholder="搜索功能" aria-label="搜索功能" /></label>
    <section v-for="group in visible" :key="group.key">
      <h2>{{ group.title }} <i v-if="group.items.some(item => item.badge > 0)" class="group-dot" role="img" aria-label="有待办提醒" /></h2>
      <div class="module-grid"><RouterLink v-for="item in group.items" :key="item.route" :to="h5Path(item.route)">
        <H5Icon :name="iconFor(item)" animated /><span>{{ item.label }}</span><b v-if="item.badge">{{ item.badge > 99 ? '99+' : item.badge }}</b>
      </RouterLink></div>
    </section>
    <H5EmptyState v-if="!visible.length" label="没有匹配的功能" />
  </div>
</template>
<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useWorkbenchStore } from '@/stores/workbench'
import { buildNavigation } from '@/utils/navigation'
import { buildMobileNavigationSections } from '@/utils/mobile-navigation'
import { platformFeatureAllowed } from '@/utils/platform-feature-visibility'
import { can, isDemoSession } from '@/utils/staff-permissions'
import { h5Path } from '@/utils/h5-route'
import H5Icon from '@/components/h5/H5Icon.vue'
import H5EmptyState from '@/components/h5/H5EmptyState.vue'
const router = useRouter(), user = useUserStore(), workbench = useWorkbenchStore(), query = ref('')
const groups = computed(() => buildMobileNavigationSections(buildNavigation(router.options.routes, user.role, can, platformFeatureAllowed), [], isDemoSession() ? {} : workbench.badges.menu))
const visible = computed(() => groups.value.map(group => ({ ...group, items:group.items.filter(i => (group.title + i.label).includes(query.value)) })).filter(group => group.items.length))
const icons = { ChatDotRound:'messages', List:'orders', Tickets:'orders', CircleCheck:'tasks', Goods:'box', DataAnalysis:'analytics', Menu:'grid', Setting:'settings', Picture:'picture', User:'user', Avatar:'users', Present:'gift', Money:'wallet', Wallet:'wallet', Lock:'lock', Medal:'trophy', Link:'link', Clock:'clock', Box:'box', Warning:'alert' }
function iconFor(item) { return icons[item.icon] || 'grid' }
</script>
<style scoped>
.module-directory { display:grid; gap:16px; }
.search,.module-directory section { background:var(--h5-surface); border-radius:18px; }
.search { display:flex; gap:10px; align-items:center; padding:0 14px; border-radius:12px; color:var(--h5-muted); }
.search input { width:100%; min-width:0; min-height:44px; border:0; color:var(--h5-text); background:transparent; font:inherit; }
.module-directory section { padding:16px; }
.module-directory h2 { margin:0 0 10px; font-size:17px; }
.group-dot { display:inline-block; width:7px; height:7px; vertical-align:middle; margin-inline-start:4px; border-radius:50%; background:var(--h5-red); }
.module-grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:6px 12px; }
.module-grid a { position:relative; display:flex; gap:9px; align-items:center; min-height:48px; color:var(--h5-text); font-size:14px; text-decoration:none; overflow-wrap:anywhere; }
.module-grid svg { flex:none; }.module-grid b { margin-inline-start:auto; font-size:11px; color:var(--h5-red); }
</style>
