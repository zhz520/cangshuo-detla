<template>
  <form ref="form" class="topic-filters" @submit.prevent="apply">
    <label>开始日期<input v-model="draft.startDate" type="date" required></label>
    <label>结束日期<input v-model="draft.endDate" type="date" required></label>
    <div class="quick-dates" role="group" aria-label="快捷日期">
      <el-button v-for="n in [7,30,90]" :key="n" native-type="button" @click="quick(n)">近 {{ n }} 天</el-button>
    </div>
    <slot />
    <el-button type="primary" native-type="submit">查询</el-button>
    <el-button native-type="button" @click="reset">重置</el-button>
    <p v-if="error" role="alert" class="field-error">{{ error }}</p>
  </form>
</template>
<script setup>
import { reactive, ref } from 'vue'
import { defaultRange, rangeError } from './topic-model'
const props = defineProps({ initial: { type: Object, required: true }, maxDays: { type: Number, default: 90 } })
const emit = defineEmits(['apply', 'reset'])
const form = ref(null)
const draft = reactive({ ...props.initial }), error = ref('')
function apply() {
  error.value = rangeError(draft, props.maxDays)
  if (!error.value) emit('apply', { ...draft })
}
function quick(days) {
  Object.assign(draft, defaultRange(new Date(), days))
  if (form.value.reportValidity()) apply()
}
function reset() {
  Object.assign(draft, defaultRange())
  emit('reset')
  apply()
}
</script>
