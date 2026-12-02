<template>
  <form class="biz-search" role="search" @submit.prevent="$emit('search')">
    <label class="biz-searchbox">
      <H5Icon name="search" :size="19" aria-hidden="true" />
      <input v-model="keyword" type="search" placeholder="搜索订单号" aria-label="订单号" enterkeyhint="search" />
    </label>
    <button type="button" class="biz-tool" aria-haspopup="dialog" @click="openSheet">
      <H5Icon name="filter" :size="19" aria-hidden="true" />筛选<span v-if="advanced" class="biz-dot" aria-label="已启用" />
    </button>
  </form>
  <div class="biz-chips" role="group" aria-label="订单状态">
    <button v-for="key in quickStates" :key="key" type="button" :aria-pressed="(query.status || '') === key"
      @click="$emit('apply', {status:key})">{{ statuses[key] || '全部' }}</button>
  </div>
  <H5BottomSheet v-model="open" title="筛选订单">
    <div class="biz-sheet-fields">
      <label>订单状态<select v-model="draft.status"><option value="">全部状态</option>
        <option v-for="(label, key) in statuses" :key="key" :value="key">{{ label }}</option></select></label>
      <label>订单异常<select v-model="draft.exceptionType"><option value="">不限</option><option value="ANY">全部异常</option>
        <option v-for="(label, key) in exceptions" :key="key" :value="key">{{ label }}</option></select></label>
      <label v-if="admin">归属客服<select v-model="draft.csId"><option :value="null">不限</option><option :value="0">公共池（未分配）</option>
        <option v-for="person in staff" :key="person.id" :value="person.id">{{ person.nickname || person.username }}</option></select></label>
    </div>
    <template #footer><div class="biz-footer">
      <el-button @click="reset">重置</el-button><el-button type="primary" @click="apply">应用筛选</el-button>
    </div></template>
  </H5BottomSheet>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import H5BottomSheet from '@/components/h5/H5BottomSheet.vue'
import H5Icon from '@/components/h5/H5Icon.vue'
const keyword = defineModel('keyword', { type: String })
const props = defineProps({ query: Object, statuses: Object, exceptions: Object, staff: Array, admin: Boolean })
const emit = defineEmits(['search', 'apply', 'reset'])
const open = ref(false)
const draft = reactive({ status: '', exceptionType: '', csId: null })
const quickStates = computed(() => [...new Set(['', 'PAID', 'IN_PROGRESS', 'COMPLETED', 'CONFIRMED', props.query.status || ''])])
const advanced = computed(() => props.query.csId != null || !!props.query.exceptionType)
function openSheet() {
  Object.assign(draft, { status: props.query.status || '', exceptionType: props.query.exceptionType || '', csId: props.query.csId ?? null })
  open.value = true
}
function apply() {
  emit('apply', { status: draft.status, exceptionType: draft.exceptionType, ...(props.admin ? { csId: draft.csId } : {}) })
  open.value = false
}
function reset() { emit('reset'); open.value = false }
</script>
