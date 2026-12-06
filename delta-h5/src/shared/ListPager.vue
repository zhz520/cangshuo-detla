<script setup lang="ts">
import { ref, watch } from 'vue'

const props = withDefaults(defineProps<{
  page: number
  totalPages: number
  total?: number
  disabled?: boolean
}>(), {
  total: 0,
  disabled: false,
})

const emit = defineEmits<{
  (e: 'change', page: number): void
}>()

const draft = ref(String(props.page))
watch(() => props.page, value => {
  draft.value = String(value)
})

function go(target: number) {
  if (props.disabled) return
  const max = Math.max(1, Math.floor(props.totalPages || 1))
  const clamped = Math.min(max, Math.max(1, Math.floor(target)))
  draft.value = String(clamped)
  if (clamped !== props.page) {
    emit('change', clamped)
  }
}

function submitJump() {
  const parsed = Number.parseInt(draft.value.trim(), 10)
  if (!Number.isFinite(parsed)) {
    draft.value = String(props.page)
    return
  }
  go(parsed)
}
</script>

<template>
  <nav v-if="totalPages > 1 || page > 1" class="list-pager" aria-label="分页导航">
    <div class="pager-controls">
      <button type="button" class="button pager-btn" :disabled="disabled || page <= 1" @click="go(page - 1)">上一页</button>
      <span class="pager-status" aria-live="polite">
        <strong>{{ page }} / {{ Math.max(1, totalPages) }}</strong>
        <small v-if="total > 0">共 {{ total }} 条</small>
      </span>
      <button type="button" class="button pager-btn" :disabled="disabled || page >= totalPages" @click="go(page + 1)">下一页</button>
    </div>
    <form class="pager-jump" @submit.prevent="submitJump">
      <label class="pager-jump-label">
        <span>跳至</span>
        <input
          v-model="draft"
          type="number"
          inputmode="numeric"
          :min="1"
          :max="Math.max(1, totalPages)"
          :disabled="disabled"
          aria-label="跳转页码"
          class="pager-input"
        >
        <span>页</span>
      </label>
      <button type="submit" class="button pager-go" :disabled="disabled">跳转</button>
    </form>
  </nav>
</template>

<style scoped>
.list-pager {
  display: grid;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--ui-radius-md);
  background: var(--surface);
  border: 1px solid var(--line);
}
.pager-controls {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.pager-btn {
  min-height: 36px;
  padding: 0 12px;
  font-size: .8125rem;
  border-radius: var(--ui-radius-pill);
  white-space: nowrap;
}
.pager-status {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  font-size: .8125rem;
  font-variant-numeric: tabular-nums;
}
.pager-status small {
  color: var(--muted);
  font-size: .75rem;
}
.pager-jump {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  flex-wrap: wrap;
}
.pager-jump-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: .8125rem;
  color: var(--muted);
}
.pager-input {
  width: 60px;
  min-height: 32px;
  padding: 2px 6px;
  text-align: center;
  border-radius: var(--ui-radius-sm, 6px);
  font-size: .8125rem;
  font-variant-numeric: tabular-nums;
}
.pager-go {
  min-height: 32px;
  padding: 0 12px;
  font-size: .8125rem;
  border-radius: var(--ui-radius-pill);
}
</style>
