<script setup lang="ts">
import UiIcon from '../../shared/UiIcon.vue'
import type { membershipPresentation } from './membershipPresentation'

defineProps<{ enabled:boolean; details:ReturnType<typeof membershipPresentation> }>()
</script>

<template>
  <section class="card member-card" aria-label="等级权益">
    <header class="member-top">
      <h2>等级权益</h2>
      <RouterLink class="member-link" to="/account/membership">会员中心<UiIcon name="ui-next" :size="16"/></RouterLink>
    </header>
    <template v-if="details">
      <div v-if="details.discount" class="member-summary">
        <span>当前折扣</span><strong>{{ details.discount }}</strong>
      </div>
      <div v-if="details.nextTier" class="member-next">
        <p>下一等级：<strong>{{ details.nextTier.name }}</strong></p>
        <progress v-if="details.progress != null" :value="details.progress" max="100" aria-label="会员升级进度"/>
        <p v-if="details.remaining != null">再消费 <strong>¥{{ details.remaining }}</strong> 升级</p>
      </div>
      <p v-else>已达最高等级</p>
    </template>
    <p v-else>{{ enabled ? '暂无等级信息' : '会员等级未启用' }}</p>
  </section>
</template>

<style scoped>
.member-card { display:grid; gap:var(--ui-space-2); }
.member-top, .member-summary { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; column-gap:var(--ui-space-3); }
.member-top h2 { margin:0; font-size:var(--ui-font-section); }
.member-link { display:inline-flex; align-items:center; gap:var(--ui-space-1); min-height:var(--ui-touch); font-size:var(--ui-font-caption); color:inherit; }
.member-link:focus-visible { outline:2px solid currentColor; }
.member-next { display:grid; gap:var(--ui-space-2); margin-block-start:var(--ui-space-1); }
.member-card p, .member-summary { margin:0; font-size:var(--ui-font-caption); overflow-wrap:anywhere; }
.member-next strong { font-variant-numeric:tabular-nums; }
progress { width:100%; height:.5rem; appearance:none; border:0; border-radius:var(--ui-radius-pill); background:var(--line); }
progress::-webkit-progress-bar { border-radius:inherit; background:var(--line); }
progress::-webkit-progress-value { border-radius:inherit; background:var(--text); }
progress::-moz-progress-bar { border-radius:inherit; background:var(--text); }
@media (forced-colors:active) { progress { appearance:auto; } }
</style>
