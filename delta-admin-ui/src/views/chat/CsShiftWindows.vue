<template>
  <el-form label-position="top" class="shift-form" @submit.prevent>
    <el-form-item label="客服">
      <el-select v-model="id" filterable placeholder="选择客服" :disabled="busy || loading" @change="select">
        <el-option v-for="s in staff" :key="s.id" :value="s.id" :label="s.nickname || s.username" />
      </el-select>
    </el-form-item>
    <div class="times">
      <label>上班时间<input v-model="start" type="time" :disabled="!id || busy || loading" /></label>
      <label>下班时间<input v-model="end" type="time" :disabled="!id || busy || loading" /></label>
    </div>
    <p v-if="start && end && end < start">次日 {{ end }} 下班</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <el-button v-if="!loaded" :loading="loading" @click="load">重新加载班次</el-button>
    <template v-else>
      <el-button type="primary" :loading="busy" :disabled="!id || !start || !end || start===end" @click="save(false)">保存班次</el-button>
      <el-button :disabled="busy || !saved" @click="save(true)">清除班次</el-button>
    </template>
  </el-form>
</template>
<script setup>
import { ref, computed, onMounted } from 'vue'
import { saveShiftWindow,shiftWindows } from '@/api/chat-handoff'
import { ElMessage } from '@/utils/confirmation-service'
defineProps({staff:{type:Array,required:true}})
const rows=ref([]), id=ref(null), start=ref(''), end=ref(''), busy=ref(false), loading=ref(false), loaded=ref(false), error=ref('')
const saved=computed(()=>rows.value.find(row=>String(row.staffId)===String(id.value)))
function select() { start.value=saved.value?.startTime?.slice(0,5)||''; end.value=saved.value?.endTime?.slice(0,5)||'' }
async function load() {
  loading.value=true; loaded.value=false; error.value=''
  try { rows.value=(await shiftWindows()).data; select(); loaded.value=true }
  catch (e) { error.value=e.message || '班次读取失败' }
  finally { loading.value=false }
}
async function save(clear) {
  if (busy.value || !loaded.value) return
  busy.value=true; error.value=''
  try {
    await saveShiftWindow(id.value, clear ? {start:null,end:null} : {start:start.value,end:end.value})
    await load(); if (loaded.value) ElMessage.success(clear?'班次已清除':'班次已保存')
  } catch (e) { error.value=e.message || '班次保存失败' }
  finally { busy.value=false }
}
onMounted(load)
</script>
<style scoped>
.shift-form { max-width:420px }
.times { display:flex; flex-wrap:wrap; gap:16px; margin-bottom:16px }
label { display:grid; gap:6px }
input { min-height:44px; font:inherit; color:var(--el-text-color-primary); background:var(--el-fill-color-blank); border:1px solid var(--el-border-color); border-radius:4px; padding:0 8px }
</style>
