<script setup lang="ts">
import { provide, shallowReactive, watch } from 'vue'
import { routeLocationKey, type RouteLocationNormalizedLoaded } from 'vue-router'
const props=defineProps<{route:RouteLocationNormalizedLoaded;motion:string}>()
// A detached list must not see another screen's filters, trigger GETs or move its focus.
// The parent only updates this prop while catalog is the active RouterView.
const ownRoute=shallowReactive({...props.route})
provide(routeLocationKey,ownRoute)
watch(()=>props.route,value=>Object.assign(ownRoute,value),{flush:'sync'})
</script>
<template>
  <div data-catalog-screen class="screen navigation-screen" :data-motion="motion"><slot /></div>
</template>
