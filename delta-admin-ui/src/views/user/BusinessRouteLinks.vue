<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { visibleNavigationRoutes } from '@/utils/navigation'
import { can } from '@/utils/staff-permissions'
import { platformFeatureAllowed } from '@/utils/platform-feature-visibility'
import { useUserStore } from '@/stores/user'
import { h5Path } from '@/utils/h5-route'
import H5Icon from '@/components/h5/H5Icon.vue'
const props = defineProps({ group: { type: String, required: true } })
const user = useUserStore(), router = useRouter()
const groups = {
  people: [['/player','打手','users'], ['/user/list','用户','user']],
  finance: [['/withdraw','提现审核','wallet'], ['/settlements','分账台账','paper'],
    ['/deposit-refunds','押金退款','refund'], ['/statistics/income-daily','收益日报','analytics']]
}
const links = computed(() => {
  const allowed = visibleNavigationRoutes(router.options.routes, user.role, can, platformFeatureAllowed)
  return groups[props.group].filter(([path]) => allowed.has(path))
})
</script>

<template>
  <nav v-if="links.length > 1" class="biz-route-links" :aria-label="group === 'finance' ? '财务办理' : '人员分类'">
    <RouterLink v-for="[path,label,icon] in links" :key="path" :to="h5Path(path)">
      <H5Icon :name="icon" :size="20" aria-hidden="true" />{{ label }}
    </RouterLink>
  </nav>
</template>
