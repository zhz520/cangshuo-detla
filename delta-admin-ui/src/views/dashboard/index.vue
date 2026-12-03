<template>
  <div class="dashboard" :aria-busy="loading">
    <MobileDashboard v-if="h5Shell" :stats="stats" :is-admin="isAdmin" :loading="loading" :error="dashboardError" @refresh="refreshOverview" />
    <DesktopDashboard v-else :stats="stats" :is-admin="isAdmin" :loading="loading" :dashboard-error="dashboardError" @refresh="refreshOverview" @retry="fetchDashboard" />
    <SystemResourceStats v-if="isAdmin" />
  </div>
</template>

<script setup>
import { computed, defineAsyncComponent, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { useWorkbenchStore } from '@/stores/workbench'
import { useUserStore } from '@/stores/user'
import { useLoadTask } from '@/composables/useLoadTask'
import { isH5Path } from '@/utils/h5-route'
import { getAdminDashboard, getCsDashboard } from '@/api/dashboard'
import SystemResourceStats from './SystemResourceStats.vue'

const MobileDashboard = defineAsyncComponent(() => import('./MobileDashboard.vue'))
const DesktopDashboard = defineAsyncComponent(() => import('./DesktopDashboard.vue'))
const route = useRoute()
const h5Shell = computed(() => isH5Path(route.path))
const userStore = useUserStore()
const workbench = useWorkbenchStore()
const isAdmin = computed(() => userStore.role === 'admin')
const { data: stats, loading, error: dashboardError, run: fetchDashboard } = useLoadTask(async () => {
  const fn = isAdmin.value ? getAdminDashboard : getCsDashboard
  return (await fn({ silent: true })).data || {}
}, {})
function refreshOverview() { workbench.refresh(); fetchDashboard() }
onMounted(() => fetchDashboard())
</script>

<style scoped>
.dashboard { min-height: 100%; }
</style>
