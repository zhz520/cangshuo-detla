<template>
    <component :is="drawerComponent" v-model="drawerOpen" :size="drawerSize" :title="scopeTitle + '打手'">
      <div class="drawer-toolbar">
        <el-input v-model="keyword" clearable placeholder="搜索昵称或打手 ID" @keyup.enter="searchPlayers" @clear="searchPlayers" />
        <el-button type="primary" @click="searchPlayers">查询</el-button>
      </div>
      <LoadFeedback :loading="playerLoading" :error="playerError" label="打手列表" @retry="loadPlayers" />
      <el-table :aria-busy="playerLoading" :data="playerRows" size="small" stripe>
        <el-table-column label="打手" min-width="180">
          <template #default="{ row }">
            <div class="player-cell">
              <el-avatar :size="34" :src="row.avatar">{{ String(row.nickname || '打').slice(0, 1) }}</el-avatar>
              <div><strong>{{ row.nickname || ('打手 ' + row.id) }}</strong><span>ID {{ row.id }}</span></div>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="levelName" label="等级" min-width="90" />
        <el-table-column prop="activeOrderCount" label="进行中订单" width="105" />
        <el-table-column label="最后在线" min-width="155">
          <template #default="{ row }">{{ row.lastOnlineAt || '—' }}</template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-if="playerTotal > playerPageSize"
        class="player-pagination"
        layout="total, prev, pager, next, jumper"
        :total="playerTotal"
        :page-size="playerPageSize"
        :current-page="playerPage"
        @current-change="changePage"
      />
    </component>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { getDashboardPlayers } from '@/api/dashboard'
import LoadFeedback from '@/components/LoadFeedback.vue'
import { useResponsive } from '@/utils/responsive'

import { defineAsyncComponent } from 'vue'
import { ElDrawer } from 'element-plus'
import 'element-plus/es/components/drawer/style/css'
import { isH5Path } from '@/utils/h5-route'
const MobileSheet = defineAsyncComponent(() => import('@/components/h5/H5BottomSheet.vue'))
import { useRoute } from 'vue-router'
const route = useRoute()
const drawerComponent = computed(() => isH5Path(route.path) ? MobileSheet : ElDrawer)
const drawerOpen = defineModel({ type: Boolean })
const props = defineProps({ scope: String })
const { isNarrow } = useResponsive()
const keyword = ref('')
const playerLoading = ref(false)
const playerError = ref('')
const playerRows = ref([])
const playerTotal = ref(0)
const playerPage = ref(1)
const playerPageSize = 20
let playerRequestVersion = 0
const drawerSize = computed(() => isNarrow.value ? '100%' : '660px')
const scopeTitle = computed(() => ({ ONLINE: '在线', OFFLINE: '离线', FROZEN: '冻结' }[props.scope] || '全部'))

async function loadPlayers() {
  const version = ++playerRequestVersion
  playerLoading.value = true
  playerError.value = ''
  try {
    const response = await getDashboardPlayers({
      scope: props.scope,
      page: playerPage.value,
      pageSize: playerPageSize,
      keyword: keyword.value.trim()
    }, { silent: true, loading: false })
    if (version !== playerRequestVersion) return
    playerRows.value = response.data?.rows || []
    playerTotal.value = response.data?.total || 0
  } catch (error) {
    if (version === playerRequestVersion) playerError.value = error?.message || '加载失败，请稍后重试'
  } finally {
    if (version === playerRequestVersion) playerLoading.value = false
  }
}

function searchPlayers() {
  playerPage.value = 1
  loadPlayers()
}

function changePage(page) {
  playerPage.value = page
  loadPlayers()
}

watch([drawerOpen, () => props.scope], ([open]) => {
  if (!open) return
  keyword.value = ''
  playerPage.value = 1
  loadPlayers()
}, { immediate: true })
</script>

<style scoped>
.drawer-toolbar { display: flex; gap: 8px; margin-bottom: 12px; }
.player-cell { display: flex; align-items: center; gap: 9px; min-width: 0; }
.player-cell > div { min-width: 0; display: grid; }
.player-cell strong { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: #24272b; }
.player-cell span { color: #858c95; font-size: 11px; }
.player-pagination { justify-content: center; margin-top: 16px; }
</style>
