<template>
  <el-dialog :model-value="true" title="转接聊天" width="min(440px, 94vw)" append-to-body
    :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy" @close="$emit('close')">
    <div v-if="loading" role="status">正在获取值班客服…</div>
    <template v-else-if="options">
      <div v-if="options.shortcuts.length" class="shortcuts" aria-label="班次快捷转接">
        <el-button v-for="cs in options.shortcuts" :key="cs.id" plain :disabled="busy || stale || !cs.online"
          @click="submit(cs.id)">{{ cs.onShift ? '本班' : '交接班' }} · {{ cs.name }}
          {{ cs.start.slice(0,5) }}–{{ cs.end.slice(0,5) }} · {{ cs.online ? '转接' : '已下班' }}</el-button>
      </div>
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="在线客服">
          <el-select v-model="selected" filterable placeholder="选择接手客服" :disabled="busy || stale" no-data-text="暂无可接手的在线客服">
            <el-option v-for="cs in options.online" :key="cs.id" :value="cs.id" :label="cs.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="交接备注（仅工作人员可见）">
          <el-input v-model="note" type="textarea" :rows="2" maxlength="500" show-word-limit :disabled="busy || stale" />
        </el-form-item>
      </el-form>
    </template>
    <p v-if="error" role="alert">{{ error }}</p>
    <template #footer>
      <el-button :disabled="busy" @click="$emit('close')">取消</el-button>
      <el-button v-if="!options || stale" :disabled="loading" @click="load">重新加载</el-button>
      <el-button v-else type="primary" :loading="busy" :disabled="!selected" @click="submit(selected)">确认转接</el-button>
    </template>
  </el-dialog>
</template>
<script setup>
import { onMounted, ref } from 'vue'
import { transferOptions, transferChat } from '@/api/chat-handoff'
const props = defineProps({ sessionId: { type: [Number,String], required: true } })
const emit = defineEmits(['close','transferred'])
const options=ref(null), selected=ref(null), note=ref(''), error=ref(''), loading=ref(false), busy=ref(false), stale=ref(false)
async function load() {
  loading.value=true; error.value=''; selected.value=null; options.value=null
  try { options.value=(await transferOptions(props.sessionId)).data; stale.value=false }
  catch (e) { error.value=e.message || '无法获取转接选项' }
  finally { loading.value=false }
}
async function submit(targetCsId) {
  if (busy.value || stale.value || !options.value) return
  busy.value=true; error.value=''
  try {
    await transferChat(props.sessionId,{ targetCsId,version:options.value.version,note:note.value.trim() })
    emit('transferred',props.sessionId)
  } catch (e) {
    // A transport failure can mean the first request already committed. Never replay it.
    stale.value=true; error.value=e.response?.data?.msg || e.message || '未确认转接结果，请重新加载'
  } finally { busy.value=false }
}
onMounted(load)
</script>
<style scoped>
.shortcuts { display:grid; gap:8px; margin-bottom:16px }
.shortcuts .el-button { margin:0; min-height:44px; height:auto; white-space:normal }
[role=alert] { color:var(--el-color-danger); overflow-wrap:anywhere }
</style>
