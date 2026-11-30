<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { staffDestination, staffSite } from './api'
const session = useSession()
onMounted(() => { session.setToken('cs','') })
const { data,pending,error,reload } = useScopedResource(() => location.origin, staffSite)
const address = computed(() => staffDestination(data.value?.staff_web_url,location.origin))
</script>
<template>
  <section class="card stack">
    <LoadFeedback :pending="pending" :error="error" @retry="reload" />
    <a v-if="address" :href="address" class="button primary" rel="noreferrer">进入工作人员后台</a>
    <template v-else-if="!pending && !error">
      <p>未配置有效的工作人员后台地址。</p>
      <RouterLink class="button" to="/account">返回我的</RouterLink>
    </template>
  </section>
</template>
