import { onScopeDispose, ref, shallowRef } from 'vue'
import { createLatestTask } from '@/utils/latest-task'
import { readError } from './topic-model'

export function useTopicRead(load) {
  const data = shallowRef(null), loading = ref(false), error = ref('')
  const task = createLatestTask(load, {
    start() { loading.value = true; error.value = ''; data.value = null },
    success(result) { data.value = result },
    failure(e) { error.value = readError(e) },
    finish() { loading.value = false }
  })
  onScopeDispose(task.dispose)
  return { data, loading, error, run: task.run }
}
